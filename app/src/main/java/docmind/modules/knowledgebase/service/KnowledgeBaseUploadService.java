package docmind.modules.knowledgebase.service;

import docmind.common.exception.BusinessException;
import docmind.common.exception.ErrorCode;
import docmind.infrastructure.file.FileHashService;
import docmind.infrastructure.file.FileStorageService;
import docmind.infrastructure.file.FileValidationService;
import docmind.modules.knowledgebase.listener.VectorizeStreamProducer;
import docmind.modules.knowledgebase.model.KnowledgeBaseEntity;
import docmind.modules.knowledgebase.model.VectorStatus;
import docmind.modules.knowledgebase.repository.KnowledgeBaseRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;
import java.util.Optional;

/**
 * Handles knowledge-base upload and enqueues asynchronous parsing/vectorization tasks.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeBaseUploadService {

  private static final long MAX_FILE_SIZE = 50 * 1024 * 1024;

  private final KnowledgeBaseParseService parseService;
  private final KnowledgeBasePersistenceService persistenceService;
  private final FileStorageService storageService;
  private final KnowledgeBaseRepository knowledgeBaseRepository;
  private final FileValidationService fileValidationService;
  private final FileHashService fileHashService;
  private final VectorizeStreamProducer vectorizeStreamProducer;

  public Map<String, Object> uploadKnowledgeBase(MultipartFile file, String name, String category) {
    fileValidationService.validateFile(file, MAX_FILE_SIZE, "knowledge base");

    String fileName = file.getOriginalFilename();
    log.info("Received knowledge-base upload: filename={}, size={} bytes, category={}",
        fileName, file.getSize(), category);

    String contentType = parseService.detectContentType(file);
    validateContentType(contentType, fileName);

    String fileHash = fileHashService.calculateHash(file);
    Optional<KnowledgeBaseEntity> existingKb = knowledgeBaseRepository.findByFileHash(fileHash);
    if (existingKb.isPresent()) {
      log.info("Duplicate knowledge base detected: hash={}", fileHash);
      return persistenceService.handleDuplicateKnowledgeBase(existingKb.get(), fileHash);
    }

    String fileKey = storageService.uploadKnowledgeBase(file);
    String fileUrl = storageService.getFileUrl(fileKey);
    log.info("Knowledge-base file stored: fileKey={}", fileKey);

    KnowledgeBaseEntity savedKb = persistenceService.saveKnowledgeBase(
        file, name, category, fileKey, fileUrl, fileHash);

    vectorizeStreamProducer.sendVectorizeTask(savedKb.getId());
    log.info("Knowledge-base upload accepted and async task queued: filename={}, kbId={}",
        fileName, savedKb.getId());

    return Map.of(
        "knowledgeBase", Map.of(
            "id", savedKb.getId(),
            "name", savedKb.getName(),
            "category", savedKb.getCategory() != null ? savedKb.getCategory() : "",
            "fileSize", savedKb.getFileSize(),
            "contentLength", 0,
            "vectorStatus", VectorStatus.PENDING.name()
        ),
        "storage", Map.of(
            "fileKey", fileKey,
            "fileUrl", fileUrl
        ),
        "duplicate", false
    );
  }

  private void validateContentType(String contentType, String fileName) {
    fileValidationService.validateContentType(
        contentType,
        fileName,
        fileValidationService::isKnowledgeBaseMimeType,
        fileValidationService::isMarkdownExtension,
        "Unsupported file type: " + contentType + ". Supported types: PDF, DOCX, DOC, TXT, MD"
    );
  }

  public void revectorize(Long kbId) {
    KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(kbId)
        .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Knowledge base not found"));

    if (kb.getStorageKey() == null || kb.getStorageKey().isBlank()) {
      throw new BusinessException(ErrorCode.STORAGE_DOWNLOAD_FAILED, "Knowledge-base file storage info is missing");
    }

    log.info("Requeue knowledge-base parse/vectorization task: kbId={}, name={}", kbId, kb.getName());
    persistenceService.updateVectorStatusToPending(kbId);
    vectorizeStreamProducer.sendVectorizeTask(kbId);
  }
}
