package docmind.modules.knowledgebase.repository;

import docmind.common.exception.BusinessException;
import docmind.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Repository for vector-store maintenance operations.
 */
@Slf4j
@Repository
@RequiredArgsConstructor
public class VectorRepository {

  private final JdbcTemplate jdbcTemplate;

  @Transactional(rollbackFor = Exception.class)
  public int deleteByKnowledgeBaseId(Long knowledgeBaseId) {
    log.info("Deleting vector data for knowledge base: kbId={}", knowledgeBaseId);

    /*
     * Spring AI PgVectorStore stores metadata in the vector_store.metadata column.
     * Use metadata->>'key' checks to avoid PostgreSQL '?' operator conflicts with JDBC
     * placeholders.
     */
    String sql = """
        DELETE FROM vector_store
        WHERE metadata->>'kb_id' = ?
           OR (metadata->>'kb_id_long' IS NOT NULL AND (metadata->>'kb_id_long')::bigint = ?)
        """;

    try {
      int deletedRows = jdbcTemplate.update(sql, knowledgeBaseId.toString(), knowledgeBaseId);

      if (deletedRows > 0) {
        log.info("Vector data deleted: kbId={}, rows={}", knowledgeBaseId, deletedRows);
      } else {
        log.info("No vector data found for knowledge base: kbId={}", knowledgeBaseId);
      }

      return deletedRows;
    } catch (Exception e) {
      log.error("Failed to delete vector data: kbId={}, error={}",
          knowledgeBaseId, e.getMessage(), e);
      throw new BusinessException(
          ErrorCode.KNOWLEDGE_BASE_DELETE_FAILED,
          "Failed to delete vector data"
      );
    }
  }
}
