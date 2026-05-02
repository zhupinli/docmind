package docmind.modules.knowledgebase.service;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.ai.rag")
public class KnowledgeBaseQueryProperties {

    private Rewrite rewrite = new Rewrite();
    private Search search = new Search();
    private History history = new History();
    private Hybrid hybrid = new Hybrid();
    private Rerank rerank = new Rerank();
    private LongText longText = new LongText();
    private String systemPromptPath = "classpath:prompts/knowledgebase-query-system.st";
    private String userPromptPath = "classpath:prompts/knowledgebase-query-user.st";
    private String rewritePromptPath = "classpath:prompts/knowledgebase-query-rewrite.st";

    @Data
    public static class Rewrite {
        private boolean enabled = true;
    }

    @Data
    public static class Search {
        private int shortQueryLength = 4;
        private int topkShort = 20;
        private int topkMedium = 12;
        private int topkLong = 8;
        private double minScoreShort = 0.25;
        private double minScoreDefault = 0.28;
    }

    @Data
    public static class Hybrid {
        private boolean enabled = true;
        private int candidateMultiplier = 2;
        private int rrfK = 60;
    }

    @Data
    public static class Rerank {
        private boolean enabled = false;
        private String baseUrl;
        private String apiKey;
        private String model = "BAAI/bge-reranker-v2-m3";
        private int candidateMultiplier = 2;
    }

    @Data
    public static class History {
        private boolean enabled = true;
        private int maxMessages = 10;
    }

    @Data
    public static class LongText {
        private boolean enabled = true;
        private int triggerChars = 24000;
        private int chunkChars = 8000;
        private int overlapChars = 400;
        private int maxBatches = 12;
        private int summaryMaxChars = 18000;
    }
}
