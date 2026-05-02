package docmind.modules.knowledgebase.repository;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * PostgreSQL full-text retrieval over Spring AI's vector_store table.
 */
@Slf4j
@Repository
@RequiredArgsConstructor
public class KnowledgeBaseFullTextSearchRepository {

  private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

  private final JdbcTemplate jdbcTemplate;
  private final ObjectMapper objectMapper;

  public List<Document> search(String query, List<Long> knowledgeBaseIds, int topK) {
    if (query == null || query.isBlank() || topK <= 0) {
      return List.of();
    }

    List<Object> args = new ArrayList<>();
    String kbFilter = buildKnowledgeBaseFilter(knowledgeBaseIds, args);
    String likeQuery = "%" + query.trim() + "%";

    args.add(query.trim());
    args.add(query.trim());
    args.add(likeQuery);
    args.add(topK);

    String sql = """
        SELECT id::text AS id,
               content,
               metadata::text AS metadata,
               (
                 ts_rank_cd(
                   to_tsvector('simple', coalesce(content, '')),
                   websearch_to_tsquery('simple', ?)
                 )
                 + CASE WHEN content ILIKE ? THEN 1.0 ELSE 0.0 END
               ) AS text_score
        FROM vector_store
        WHERE (%s)
          AND (
            to_tsvector('simple', coalesce(content, '')) @@ websearch_to_tsquery('simple', ?)
            OR content ILIKE ?
          )
        ORDER BY text_score DESC, id ASC
        LIMIT ?
        """.formatted(kbFilter);

    try {
      return jdbcTemplate.query(sql, this::mapRow, args.toArray());
    } catch (Exception e) {
      log.warn("Full-text retrieval failed, returning no text hits: query={}, error={}",
          query, e.getMessage());
      return List.of();
    }
  }

  private String buildKnowledgeBaseFilter(List<Long> knowledgeBaseIds, List<Object> args) {
    if (knowledgeBaseIds == null || knowledgeBaseIds.isEmpty()) {
      return "true";
    }

    StringJoiner stringIds = new StringJoiner(", ");
    StringJoiner longIds = new StringJoiner(", ");
    for (Long id : knowledgeBaseIds) {
      if (id == null) {
        continue;
      }
      stringIds.add("?");
      args.add(id.toString());
    }
    for (Long id : knowledgeBaseIds) {
      if (id == null) {
        continue;
      }
      longIds.add("?");
      args.add(id);
    }

    if (stringIds.length() == 0) {
      return "true";
    }

    return """
        metadata->>'kb_id' IN (%s)
        OR (
          metadata->>'kb_id_long' IS NOT NULL
          AND (metadata->>'kb_id_long')::bigint IN (%s)
        )
        """.formatted(stringIds, longIds);
  }

  private Document mapRow(ResultSet rs, int rowNum) throws SQLException {
    String id = rs.getString("id");
    String content = rs.getString("content");
    String metadataJson = rs.getString("metadata");
    double textScore = rs.getDouble("text_score");

    Map<String, Object> metadata = parseMetadata(metadataJson);
    metadata.put("retrieval_source", "full_text");
    metadata.put("text_score", textScore);

    return new Document(id, content, metadata);
  }

  private Map<String, Object> parseMetadata(String metadataJson) {
    if (metadataJson == null || metadataJson.isBlank()) {
      return new HashMap<>();
    }
    try {
      return new HashMap<>(objectMapper.readValue(metadataJson, MAP_TYPE));
    } catch (Exception e) {
      log.debug("Failed to parse vector metadata JSON: {}", e.getMessage());
      return new HashMap<>();
    }
  }
}
