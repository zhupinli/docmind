package docmind.modules.knowledgebase.service;

import docmind.common.exception.BusinessException;
import docmind.common.exception.ErrorCode;
import docmind.modules.knowledgebase.model.KnowledgeBaseEntity;
import docmind.modules.knowledgebase.model.VectorStatus;
import docmind.modules.knowledgebase.repository.KnowledgeBaseRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/**
 * Persists knowledge-base metadata and async processing state.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeBasePersistenceService {

  private final KnowledgeBaseRepository knowledgeBaseRepository;

  @Transactional(rollbackFor = Exception.class)
  public Map<String, Object> handleDuplicateKnowledgeBase(KnowledgeBaseEntity kb, String fileHash) {
    log.info("Duplicate knowledge base found, returning existing record: kbId={}, hash={}",
        kb.getId(), fileHash);

    kb.incrementAccessCount();
    knowledgeBaseRepository.save(kb);

    return Map.of(
        "knowledgeBase", Map.of(
            "id", kb.getId(),
            "name", kb.getName(),
            "category", kb.getCategory() != null ? kb.getCategory() : "",
            "fileSize", kb.getFileSize(),
            "contentLength", 0,
            "vectorStatus", kb.getVectorStatus().name()
        ),
        "storage", Map.of(
            "fileKey", kb.getStorageKey() != null ? kb.getStorageKey() : "",
            "fileUrl", kb.getStorageUrl() != null ? kb.getStorageUrl() : ""
        ),
        "duplicate", true
    );
  }

  @Transactional(rollbackFor = Exception.class)
  public KnowledgeBaseEntity saveKnowledgeBase(
      MultipartFile file,
      String name,
      String category,
      String storageKey,
      String storageUrl,
      String fileHash
  ) {
    try {
      KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
      kb.setFileHash(fileHash);
      kb.setName(name != null && !name.trim().isEmpty()
          ? name.trim()
          : extractNameFromFilename(file.getOriginalFilename()));
      kb.setCategory(category != null && !category.trim().isEmpty() ? category.trim() : null);
      kb.setOriginalFilename(file.getOriginalFilename());
      kb.setFileSize(file.getSize());
      kb.setContentType(file.getContentType());
      kb.setStorageKey(storageKey);
      kb.setStorageUrl(storageUrl);
      kb.setVectorStatus(VectorStatus.PENDING);
      kb.setVectorError(null);
      kb.setChunkCount(0);

      KnowledgeBaseEntity saved = knowledgeBaseRepository.save(kb);
      log.info("Knowledge base metadata saved: id={}, name={}, category={}, hash={}",
          saved.getId(), saved.getName(), saved.getCategory(), fileHash);
      return saved;
    } catch (Exception e) {
      log.error("Failed to save knowledge base metadata: {}", e.getMessage(), e);
      throw new BusinessException(ErrorCode.INTERNAL_ERROR, "Failed to save knowledge base");
    }
  }

  @Transactional(rollbackFor = Exception.class)
  public void updateVectorStatusToPending(Long kbId) {
    KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(kbId)
        .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Knowledge base not found"));

    kb.setVectorStatus(VectorStatus.PENDING);
    kb.setVectorError(null);
    kb.setChunkCount(0);
    knowledgeBaseRepository.save(kb);

    log.info("Knowledge-base async status reset to PENDING: kbId={}", kbId);
  }

  private String extractNameFromFilename(String filename) {
    if (filename == null || filename.isEmpty()) {
      return "Untitled knowledge base";
    }
    int lastDot = filename.lastIndexOf('.');
    if (lastDot > 0) {
      return filename.substring(0, lastDot);
    }
    return filename;
  }
}
