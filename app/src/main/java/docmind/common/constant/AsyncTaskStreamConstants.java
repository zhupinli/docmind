package docmind.common.constant;

/**
 * Redis Stream constants for asynchronous knowledge-base tasks.
 */
public final class AsyncTaskStreamConstants {

    private AsyncTaskStreamConstants() {
    }

    public static final String FIELD_RETRY_COUNT = "retryCount";

    public static final int MAX_RETRY_COUNT = 3;
    public static final int BATCH_SIZE = 10;
    public static final long POLL_INTERVAL_MS = 1000;
    public static final int STREAM_MAX_LEN = 1000;

    public static final String KB_VECTORIZE_STREAM_KEY = "knowledgebase:vectorize:stream";
    public static final String KB_VECTORIZE_GROUP_NAME = "vectorize-group";
    public static final String KB_VECTORIZE_CONSUMER_PREFIX = "vectorize-consumer-";
    public static final String FIELD_KB_ID = "kbId";
}
