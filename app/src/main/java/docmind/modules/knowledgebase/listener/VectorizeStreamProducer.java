package docmind.modules.knowledgebase.listener;

import docmind.common.async.AbstractStreamProducer;
import docmind.common.constant.AsyncTaskStreamConstants;
import docmind.infrastructure.redis.RedisService;
import docmind.modules.knowledgebase.model.VectorStatus;
import docmind.modules.knowledgebase.repository.KnowledgeBaseRepository;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Redis Stream producer for knowledge-base parse and vectorization tasks.
 */
@Component
public class VectorizeStreamProducer extends AbstractStreamProducer<VectorizeStreamProducer.VectorizeTaskPayload> {

  private final KnowledgeBaseRepository knowledgeBaseRepository;

  record VectorizeTaskPayload(Long kbId) {}

  public VectorizeStreamProducer(RedisService redisService, KnowledgeBaseRepository knowledgeBaseRepository) {
    super(redisService);
    this.knowledgeBaseRepository = knowledgeBaseRepository;
  }

  public void sendVectorizeTask(Long kbId) {
    sendTask(new VectorizeTaskPayload(kbId));
  }

  @Override
  protected String taskDisplayName() {
    return "knowledge-base parse/vectorization";
  }

  @Override
  protected String streamKey() {
    return AsyncTaskStreamConstants.KB_VECTORIZE_STREAM_KEY;
  }

  @Override
  protected Map<String, String> buildMessage(VectorizeTaskPayload payload) {
    return Map.of(
        AsyncTaskStreamConstants.FIELD_KB_ID, payload.kbId().toString(),
        AsyncTaskStreamConstants.FIELD_RETRY_COUNT, "0"
    );
  }

  @Override
  protected String payloadIdentifier(VectorizeTaskPayload payload) {
    return "kbId=" + payload.kbId();
  }

  @Override
  protected void onSendFailed(VectorizeTaskPayload payload, String error) {
    updateVectorStatus(payload.kbId(), VectorStatus.FAILED, truncateError(error));
  }

  private void updateVectorStatus(Long kbId, VectorStatus status, String error) {
    knowledgeBaseRepository.findById(kbId).ifPresent(kb -> {
      kb.setVectorStatus(status);
      if (error != null) {
        kb.setVectorError(error.length() > 500 ? error.substring(0, 500) : error);
      }
      knowledgeBaseRepository.save(kb);
    });
  }
}
