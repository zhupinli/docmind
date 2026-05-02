package docmind.modules.knowledgebase.service;

import docmind.modules.knowledgebase.repository.KnowledgeBaseFullTextSearchRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Hybrid retrieval using pgvector similarity search and PostgreSQL full-text search,
 * fused by Reciprocal Rank Fusion (RRF).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeBaseHybridSearchService {

  private final KnowledgeBaseVectorService vectorService;
  private final KnowledgeBaseFullTextSearchRepository fullTextSearchRepository;
  private final KnowledgeBaseQueryProperties queryProperties;
  private final KnowledgeBaseRerankService rerankService;

  public List<Document> hybridSearch(
      String query,
      List<Long> knowledgeBaseIds,
      int topK,
      double minScore
  ) {
    KnowledgeBaseQueryProperties.Hybrid hybrid = queryProperties.getHybrid();
    if (!hybrid.isEnabled()) {
      return vectorService.similaritySearch(query, knowledgeBaseIds, topK, minScore);
    }

    int candidateLimit = Math.max(topK, topK * Math.max(1, hybrid.getCandidateMultiplier()));
    List<Document> vectorHits = vectorService.similaritySearch(query, knowledgeBaseIds, candidateLimit, minScore);
    List<Document> textHits = fullTextSearchRepository.search(query, knowledgeBaseIds, candidateLimit);

    int rerankInputLimit = Math.max(topK, topK * Math.max(1, queryProperties.getRerank().getCandidateMultiplier()));
    List<Document> fused = fuseByRrf(vectorHits, textHits, rerankInputLimit, hybrid.getRrfK());
    List<Document> reranked = rerankService.rerank(query, fused, topK);
    log.info("Hybrid retrieval completed: query={}, vectorHits={}, textHits={}, fused={}, reranked={}",
        query, vectorHits.size(), textHits.size(), fused.size(), reranked.size());
    return reranked;
  }

  private List<Document> fuseByRrf(
      List<Document> vectorHits,
      List<Document> textHits,
      int topK,
      int rrfK
  ) {
    Map<String, FusionCandidate> candidates = new LinkedHashMap<>();
    addRankedHits(candidates, vectorHits, "vector", rrfK);
    addRankedHits(candidates, textHits, "full_text", rrfK);

    return candidates.values().stream()
        .sorted((left, right) -> Double.compare(right.score(), left.score()))
        .limit(topK)
        .map(FusionCandidate::toDocument)
        .toList();
  }

  private void addRankedHits(
      Map<String, FusionCandidate> candidates,
      List<Document> hits,
      String source,
      int rrfK
  ) {
    if (hits == null || hits.isEmpty()) {
      return;
    }

    for (int i = 0; i < hits.size(); i++) {
      Document document = hits.get(i);
      String key = documentKey(document);
      double contribution = 1.0d / (Math.max(1, rrfK) + i + 1);
      FusionCandidate candidate = candidates.computeIfAbsent(key, ignored -> new FusionCandidate(document));
      candidate.addScore(contribution);
      candidate.addSource(source);
    }
  }

  private String documentKey(Document document) {
    if (document.getId() != null && !document.getId().isBlank()) {
      return document.getId();
    }
    Object kbId = document.getMetadata().get("kb_id");
    return String.valueOf(kbId) + ":" + document.getText().hashCode();
  }

  private static final class FusionCandidate {
    private final Document document;
    private final List<String> sources = new ArrayList<>();
    private double score;

    private FusionCandidate(Document document) {
      this.document = document;
    }

    private void addScore(double score) {
      this.score += score;
    }

    private double score() {
      return score;
    }

    private void addSource(String source) {
      if (!sources.contains(source)) {
        sources.add(source);
      }
    }

    private Document toDocument() {
      Map<String, Object> metadata = new HashMap<>(document.getMetadata());
      metadata.put("retrieval_source", String.join("+", sources));
      metadata.put("rrf_score", score);
      return new Document(document.getId(), document.getText(), metadata);
    }
  }
}
