package docmind.modules.knowledgebase.service;

import docmind.modules.knowledgebase.model.KnowledgeBaseEntity;
import docmind.modules.knowledgebase.model.KnowledgeBaseListItemDTO;
import docmind.modules.knowledgebase.model.KnowledgeBaseStatsDTO;
import docmind.modules.knowledgebase.model.VectorStatus;
import docmind.modules.knowledgebase.repository.KnowledgeBaseFullTextSearchRepository;
import docmind.modules.knowledgebase.repository.KnowledgeBaseRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Service;

import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Business tools exposed to the LLM for agentic knowledge-base operations.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class KnowledgeBaseAgentTools {

  private static final int DEFAULT_LIMIT = 5;
  private static final int MAX_LIMIT = 10;
  private static final int EXCERPT_LENGTH = 240;
  private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

  private final KnowledgeBaseListService listService;
  private final KnowledgeBaseRepository knowledgeBaseRepository;
  private final KnowledgeBaseFullTextSearchRepository fullTextSearchRepository;

  @Tool(
      name = "docmind_list_knowledge_bases",
      description = "List knowledge bases by optional keyword and vectorization status. Use this when the user asks what documents or knowledge bases are available."
  )
  public String listKnowledgeBases(
      @ToolParam(description = "Optional keyword matched against knowledge-base name or original filename.", required = false)
      String keyword,
      @ToolParam(description = "Optional vector status: PENDING, PROCESSING, COMPLETED, FAILED.", required = false)
      String vectorStatus,
      @ToolParam(description = "Maximum number of items to return. Default 5, maximum 10.", required = false)
      Integer limit
  ) {
    log.info("Agent tool invoked: docmind_list_knowledge_bases keyword={}, vectorStatus={}, limit={}",
        trimForLog(keyword), vectorStatus, limit);
    int safeLimit = normalizeLimit(limit);
    List<KnowledgeBaseListItemDTO> items = resolveKnowledgeBases(keyword, vectorStatus).stream()
        .limit(safeLimit)
        .toList();

    if (items.isEmpty()) {
      return "No matching knowledge bases were found.";
    }

    return items.stream()
        .map(item -> "- id=%d, name=%s, category=%s, file=%s, status=%s, chunks=%s, uploadedAt=%s"
            .formatted(
                item.id(),
                nullToDash(item.name()),
                nullToDash(item.category()),
                nullToDash(item.originalFilename()),
                item.vectorStatus(),
                item.chunkCount(),
                item.uploadedAt() != null ? item.uploadedAt().format(DATE_TIME_FORMATTER) : "-"))
        .collect(Collectors.joining("\n"));
  }

  @Tool(
      name = "docmind_get_knowledge_base_detail",
      description = "Get metadata for one knowledge base by id, including file metadata, category, vectorization status and usage counters."
  )
  public String getKnowledgeBaseDetail(
      @ToolParam(description = "Knowledge-base id.", required = true)
      Long knowledgeBaseId
  ) {
    log.info("Agent tool invoked: docmind_get_knowledge_base_detail knowledgeBaseId={}", knowledgeBaseId);
    if (knowledgeBaseId == null) {
      return "Knowledge-base id is required.";
    }

    return knowledgeBaseRepository.findById(knowledgeBaseId)
        .map(this::formatDetail)
        .orElse("Knowledge base not found: id=" + knowledgeBaseId);
  }

  @Tool(
      name = "docmind_get_category_statistics",
      description = "Get category-level statistics for all knowledge bases. Use this when the user asks for classification, grouping or document category counts."
  )
  public String getCategoryStatistics() {
    log.info("Agent tool invoked: docmind_get_category_statistics");
    KnowledgeBaseStatsDTO stats = listService.getStatistics();
    String byCategory = knowledgeBaseRepository.findAll().stream()
        .collect(Collectors.groupingBy(
            kb -> kb.getCategory() == null || kb.getCategory().isBlank() ? "Uncategorized" : kb.getCategory(),
            Collectors.counting()))
        .entrySet()
        .stream()
        .sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
        .map(entry -> "- %s: %d".formatted(entry.getKey(), entry.getValue()))
        .collect(Collectors.joining("\n"));

    if (byCategory.isBlank()) {
      byCategory = "- No categories.";
    }

    return """
        Overall:
        - total=%d
        - completed=%d
        - processing=%d
        - totalQuestions=%d
        - totalAccess=%d

        By category:
        %s
        """.formatted(
        stats.totalCount(),
        stats.completedCount(),
        stats.processingCount(),
        stats.totalQuestionCount(),
        stats.totalAccessCount(),
        byCategory).trim();
  }

  @Tool(
      name = "docmind_exact_search",
      description = "Run exact keyword-oriented full-text search inside selected knowledge bases. Use this for proper nouns, IDs, terms, titles and precise phrase lookup."
  )
  public String exactSearch(
      @ToolParam(description = "Exact keyword or phrase to search.", required = true)
      String keyword,
      @ToolParam(description = "Optional comma-separated knowledge-base ids, for example: 1,2,3. Empty means all knowledge bases.", required = false)
      String knowledgeBaseIds,
      @ToolParam(description = "Maximum number of snippets to return. Default 5, maximum 10.", required = false)
      Integer limit
  ) {
    log.info("Agent tool invoked: docmind_exact_search keyword={}, knowledgeBaseIds={}, limit={}",
        trimForLog(keyword), trimForLog(knowledgeBaseIds), limit);
    if (keyword == null || keyword.isBlank()) {
      return "Search keyword is required.";
    }

    int safeLimit = normalizeLimit(limit);
    List<Document> hits = fullTextSearchRepository.search(keyword.trim(), parseIds(knowledgeBaseIds), safeLimit);
    if (hits.isEmpty()) {
      return "No exact-search hits were found for: " + keyword.trim();
    }

    return hits.stream()
        .map(this::formatSearchHit)
        .collect(Collectors.joining("\n\n"));
  }

  private List<KnowledgeBaseListItemDTO> resolveKnowledgeBases(String keyword, String vectorStatus) {
    VectorStatus status = parseStatus(vectorStatus);
    if (keyword != null && !keyword.isBlank()) {
      return listService.search(keyword.trim()).stream()
          .filter(item -> status == null || item.vectorStatus() == status)
          .toList();
    }
    return listService.listKnowledgeBases(status, null);
  }

  private VectorStatus parseStatus(String vectorStatus) {
    if (vectorStatus == null || vectorStatus.isBlank()) {
      return null;
    }
    try {
      return VectorStatus.valueOf(vectorStatus.trim().toUpperCase());
    } catch (IllegalArgumentException ignored) {
      return null;
    }
  }

  private List<Long> parseIds(String rawIds) {
    if (rawIds == null || rawIds.isBlank()) {
      return List.of();
    }
    return Arrays.stream(rawIds.split(","))
        .map(String::trim)
        .filter(token -> !token.isBlank())
        .map(this::parseLongOrNull)
        .filter(Objects::nonNull)
        .toList();
  }

  private Long parseLongOrNull(String token) {
    try {
      return Long.parseLong(token);
    } catch (NumberFormatException ignored) {
      return null;
    }
  }

  private int normalizeLimit(Integer limit) {
    if (limit == null || limit <= 0) {
      return DEFAULT_LIMIT;
    }
    return Math.min(limit, MAX_LIMIT);
  }

  private String formatDetail(KnowledgeBaseEntity kb) {
    return """
        id=%d
        name=%s
        category=%s
        originalFilename=%s
        contentType=%s
        fileSize=%s
        vectorStatus=%s
        vectorError=%s
        chunkCount=%s
        accessCount=%s
        questionCount=%s
        uploadedAt=%s
        lastAccessedAt=%s
        """.formatted(
        kb.getId(),
        nullToDash(kb.getName()),
        nullToDash(kb.getCategory()),
        nullToDash(kb.getOriginalFilename()),
        nullToDash(kb.getContentType()),
        kb.getFileSize(),
        kb.getVectorStatus(),
        nullToDash(kb.getVectorError()),
        kb.getChunkCount(),
        kb.getAccessCount(),
        kb.getQuestionCount(),
        kb.getUploadedAt() != null ? kb.getUploadedAt().format(DATE_TIME_FORMATTER) : "-",
        kb.getLastAccessedAt() != null ? kb.getLastAccessedAt().format(DATE_TIME_FORMATTER) : "-").trim();
  }

  private String formatSearchHit(Document document) {
    Map<String, Object> metadata = document.getMetadata();
    return """
        - kbId=%s, source=%s, score=%s
          excerpt: %s
        """.formatted(
        metadata.getOrDefault("kb_id", metadata.getOrDefault("kb_id_long", "-")),
        metadata.getOrDefault("source", metadata.getOrDefault("original_filename", "-")),
        metadata.getOrDefault("text_score", "-"),
        excerpt(document.getText())).trim();
  }

  private String excerpt(String text) {
    if (text == null || text.isBlank()) {
      return "";
    }
    String normalized = text.replaceAll("\\s+", " ").trim();
    if (normalized.length() <= EXCERPT_LENGTH) {
      return normalized;
    }
    return normalized.substring(0, EXCERPT_LENGTH) + "...";
  }

  private String nullToDash(String value) {
    return value == null || value.isBlank() ? "-" : value;
  }

  private String trimForLog(String value) {
    if (value == null) {
      return null;
    }
    String normalized = value.replaceAll("\\s+", " ").trim();
    if (normalized.length() <= 80) {
      return normalized;
    }
    return normalized.substring(0, 80) + "...";
  }
}
