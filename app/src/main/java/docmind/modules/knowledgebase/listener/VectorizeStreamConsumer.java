package docmind.modules.knowledgebase.listener;

import docmind.common.async.AbstractStreamConsumer;
import docmind.common.constant.AsyncTaskStreamConstants;
import docmind.common.exception.BusinessException;
import docmind.common.exception.ErrorCode;
import docmind.infrastructure.redis.RedisService;
import docmind.modules.knowledgebase.model.KnowledgeBaseEntity;
import docmind.modules.knowledgebase.model.VectorStatus;
import docmind.modules.knowledgebase.repository.KnowledgeBaseRepository;
import docmind.modules.knowledgebase.service.KnowledgeBaseParseService;
import docmind.modules.knowledgebase.service.KnowledgeBaseVectorService;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.stream.StreamMessageId;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Redis Stream consumer for asynchronous knowledge-base parsing and vectorization.
 */
@Slf4j
@Component
public class VectorizeStreamConsumer extends AbstractStreamConsumer<VectorizeStreamConsumer.VectorizePayload> {

  private final KnowledgeBaseParseService parseService;
  private final KnowledgeBaseVectorService vectorService;
  private final KnowledgeBaseRepository knowledgeBaseRepository;

  public VectorizeStreamConsumer(
      RedisService redisService,
      KnowledgeBaseParseService parseService,
      KnowledgeBaseVectorService vectorService,
      KnowledgeBaseRepository knowledgeBaseRepository
  ) {
    super(redisService);
    this.parseService = parseService;
    this.vectorService = vectorService;
    this.knowledgeBaseRepository = knowledgeBaseRepository;
  }

  record VectorizePayload(Long kbId) {}

  @Override
  protected String taskDisplayName() {
    return "knowledge-base parse/vectorization";
  }

  @Override
  protected String streamKey() {
    return AsyncTaskStreamConstants.KB_VECTORIZE_STREAM_KEY;
  }

  @Override
  protected String groupName() {
    return AsyncTaskStreamConstants.KB_VECTORIZE_GROUP_NAME;
  }

  @Override
  protected String consumerPrefix() {
    return AsyncTaskStreamConstants.KB_VECTORIZE_CONSUMER_PREFIX;
  }

  @Override
  protected String threadName() {
    return "vectorize-consumer";
  }

  @Override
  protected VectorizePayload parsePayload(StreamMessageId messageId, Map<String, String> data) {
    String kbIdStr = data.get(AsyncTaskStreamConstants.FIELD_KB_ID);
    if (kbIdStr == null || kbIdStr.isBlank()) {
      log.warn("Invalid vectorization message, missing kbId: messageId={}", messageId);
      return null;
    }
    return new VectorizePayload(Long.parseLong(kbIdStr));
  }

  @Override
  protected String payloadIdentifier(VectorizePayload payload) {
    return "kbId=" + payload.kbId();
  }

  @Override
  protected void markProcessing(VectorizePayload payload) {
    updateVectorStatus(payload.kbId(), VectorStatus.PROCESSING, null);
  }

  @Override
  protected void processBusiness(VectorizePayload payload) {
    KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(payload.kbId()).orElse(null);
    if (kb == null) {
      log.info("Knowledge base was deleted before async processing, skipping: kbId={}", payload.kbId());
      return;
    }
    if (kb.getStorageKey() == null || kb.getStorageKey().isBlank()) {
      throw new BusinessException(ErrorCode.STORAGE_DOWNLOAD_FAILED, "Knowledge-base file storage info is missing");
    }

    String content = parseService.downloadAndParseContent(kb.getStorageKey(), kb.getOriginalFilename());
    if (content == null || content.trim().isEmpty()) {
      throw new BusinessException(
          ErrorCode.KNOWLEDGE_BASE_PARSE_FAILED,
          "Unable to extract text from the file. Please verify the file format."
      );
    }

    int chunkCount = vectorService.vectorizeAndStore(payload.kbId(), content);
    updateChunkCount(payload.kbId(), chunkCount);
  }

  @Override
  protected void markCompleted(VectorizePayload payload) {
    updateVectorStatus(payload.kbId(), VectorStatus.COMPLETED, null);
  }

  @Override
  protected void markFailed(VectorizePayload payload, String error) {
    updateVectorStatus(payload.kbId(), VectorStatus.FAILED, error);
  }

  @Override
  protected void retryMessage(VectorizePayload payload, int retryCount) {
    Long kbId = payload.kbId();
    try {
      Map<String, String> message = Map.of(
          AsyncTaskStreamConstants.FIELD_KB_ID, kbId.toString(),
          AsyncTaskStreamConstants.FIELD_RETRY_COUNT, String.valueOf(retryCount)
      );

      redisService().streamAdd(
          AsyncTaskStreamConstants.KB_VECTORIZE_STREAM_KEY,
          message,
          AsyncTaskStreamConstants.STREAM_MAX_LEN
      );
      log.info("Knowledge-base parse/vectorization task requeued: kbId={}, retryCount={}", kbId, retryCount);
    } catch (Exception e) {
      log.error("Failed to requeue knowledge-base task: kbId={}, error={}", kbId, e.getMessage(), e);
      updateVectorStatus(kbId, VectorStatus.FAILED, truncateError("Retry enqueue failed: " + e.getMessage()));
    }
  }

  private void updateVectorStatus(Long kbId, VectorStatus status, String error) {
    try {
      knowledgeBaseRepository.findById(kbId).ifPresent(kb -> {
        kb.setVectorStatus(status);
        kb.setVectorError(error);
        knowledgeBaseRepository.save(kb);
        log.debug("Knowledge-base async status updated: kbId={}, status={}", kbId, status);
      });
    } catch (Exception e) {
      log.error("Failed to update knowledge-base async status: kbId={}, status={}, error={}",
          kbId, status, e.getMessage(), e);
    }
  }

  private void updateChunkCount(Long kbId, int chunkCount) {
    try {
      knowledgeBaseRepository.findById(kbId).ifPresent(kb -> {
        kb.setChunkCount(chunkCount);
        knowledgeBaseRepository.save(kb);
        log.debug("Knowledge-base chunk count updated: kbId={}, chunkCount={}", kbId, chunkCount);
      });
    } catch (Exception e) {
      log.error("Failed to update knowledge-base chunk count: kbId={}, chunkCount={}, error={}",
          kbId, chunkCount, e.getMessage(), e);
    }
  }
}
