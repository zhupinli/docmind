package docmind.modules.knowledgebase.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Optional BGE-compatible reranker integration.
 *
 * Expected endpoint: POST {baseUrl}/v1/rerank
 * Request body: { model, query, documents, top_n }
 * Response body: { results: [ { index, relevance_score } ] }
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeBaseRerankService {

  private final KnowledgeBaseQueryProperties queryProperties;
  private final RestClient.Builder restClientBuilder;

  public List<Document> rerank(String query, List<Document> candidates, int topK) {
    KnowledgeBaseQueryProperties.Rerank config = queryProperties.getRerank();
    if (!config.isEnabled() || candidates == null || candidates.isEmpty()) {
      return candidates == null ? List.of() : candidates.stream().limit(topK).toList();
    }
    if (config.getBaseUrl() == null || config.getBaseUrl().isBlank()) {
      log.warn("BGE reranker is enabled but baseUrl is empty. Skip rerank.");
      return candidates.stream().limit(topK).toList();
    }

    try {
      List<String> documents = candidates.stream()
          .map(Document::getText)
          .toList();

      RerankRequest request = new RerankRequest(
          config.getModel(),
          query,
          documents,
          Math.min(Math.max(topK, 1), documents.size())
      );

      RestClient.RequestBodySpec spec = restClientBuilder.build()
          .post()
          .uri(normalizeBaseUrl(config.getBaseUrl()) + "/v1/rerank")
          .contentType(MediaType.APPLICATION_JSON);

      if (config.getApiKey() != null && !config.getApiKey().isBlank()) {
        spec = spec.header("Authorization", "Bearer " + config.getApiKey());
      }

      RerankResponse response = spec.body(request).retrieve().body(RerankResponse.class);
      if (response == null || response.results() == null || response.results().isEmpty()) {
        return candidates.stream().limit(topK).toList();
      }

      List<Document> reranked = response.results().stream()
          .filter(result -> result.index() >= 0 && result.index() < candidates.size())
          .sorted(Comparator.comparingDouble(RerankResult::relevance_score).reversed())
          .limit(topK)
          .map(result -> withRerankMetadata(candidates.get(result.index()), result.relevance_score()))
          .toList();

      log.info("BGE rerank completed: candidates={}, returned={}", candidates.size(), reranked.size());
      return reranked.isEmpty() ? candidates.stream().limit(topK).toList() : reranked;
    } catch (Exception e) {
      log.warn("BGE rerank failed, falling back to RRF order: {}", e.getMessage());
      return candidates.stream().limit(topK).toList();
    }
  }

  private Document withRerankMetadata(Document document, double score) {
    Map<String, Object> metadata = new HashMap<>(document.getMetadata());
    metadata.put("rerank_model", queryProperties.getRerank().getModel());
    metadata.put("rerank_score", score);
    return new Document(document.getId(), document.getText(), metadata);
  }

  private String normalizeBaseUrl(String baseUrl) {
    String trimmed = baseUrl.trim();
    return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
  }

  private record RerankRequest(String model, String query, List<String> documents, int top_n) {
  }

  private record RerankResponse(List<RerankResult> results) {
  }

  private record RerankResult(int index, double relevance_score) {
  }
}
