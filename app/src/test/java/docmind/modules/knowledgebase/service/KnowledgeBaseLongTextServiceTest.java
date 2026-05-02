package docmind.modules.knowledgebase.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("KnowledgeBaseLongTextService")
class KnowledgeBaseLongTextServiceTest {

  @Test
  @DisplayName("does not summarize when context is below trigger threshold")
  void condenseIfNeeded_belowThreshold_returnsOriginalWithoutCallingSummarizer() {
    KnowledgeBaseQueryProperties.LongText properties = baseProperties();
    properties.setTriggerChars(5000);
    AtomicInteger calls = new AtomicInteger();
    KnowledgeBaseLongTextService service = new KnowledgeBaseLongTextService(
        properties,
        prompt -> {
          calls.incrementAndGet();
          return "should not be used";
        }
    );

    String context = "short context";
    String result = service.condenseIfNeeded(context, "question");

    assertEquals(context, result);
    assertEquals(0, calls.get());
    assertFalse(service.shouldCondense(context));
  }

  @Test
  @DisplayName("splits long context into batches and summarizes each batch")
  void condenseIfNeeded_aboveThreshold_summarizesBatches() {
    KnowledgeBaseQueryProperties.LongText properties = baseProperties();
    properties.setTriggerChars(1000);
    properties.setChunkChars(1000);
    properties.setOverlapChars(100);
    properties.setMaxBatches(5);
    properties.setSummaryMaxChars(10000);
    List<String> prompts = new ArrayList<>();

    KnowledgeBaseLongTextService service = new KnowledgeBaseLongTextService(
        properties,
        prompt -> {
          prompts.add(prompt);
          return "summary-" + prompts.size();
        }
    );

    String context = "A".repeat(2500);
    String result = service.condenseIfNeeded(context, "question");

    assertTrue(service.shouldCondense(context));
    assertEquals(3, prompts.size());
    assertTrue(result.contains("Batch 1:\nsummary-1"));
    assertTrue(result.contains("Batch 2:\nsummary-2"));
    assertTrue(result.contains("Batch 3:\nsummary-3"));
    assertNotEquals(context, result);
  }

  @Test
  @DisplayName("falls back to clipped context when batch summarization fails")
  void condenseIfNeeded_summarizerFails_usesClippedFallback() {
    KnowledgeBaseQueryProperties.LongText properties = baseProperties();
    properties.setTriggerChars(1000);
    properties.setChunkChars(2000);
    properties.setOverlapChars(0);
    properties.setMaxBatches(1);
    properties.setSummaryMaxChars(1200);

    KnowledgeBaseLongTextService service = new KnowledgeBaseLongTextService(
        properties,
        prompt -> {
          throw new IllegalStateException("simulated LLM failure");
        }
    );

    String context = "B".repeat(2500);
    String result = service.condenseIfNeeded(context, "question");

    assertTrue(result.contains("Batch 1:"));
    assertTrue(result.contains("[Context clipped due to length]"));
    assertTrue(result.length() < context.length());
  }

  @Test
  @DisplayName("second-pass summary is used when merged batch summaries are too long")
  void condenseIfNeeded_mergedSummariesTooLong_runsSecondPassSummary() {
    KnowledgeBaseQueryProperties.LongText properties = baseProperties();
    properties.setTriggerChars(1000);
    properties.setChunkChars(1000);
    properties.setOverlapChars(0);
    properties.setMaxBatches(2);
    properties.setSummaryMaxChars(80);
    AtomicInteger calls = new AtomicInteger();

    KnowledgeBaseLongTextService service = new KnowledgeBaseLongTextService(
        properties,
        prompt -> {
          int call = calls.incrementAndGet();
          return call <= 2 ? "S".repeat(100) : "final merged summary";
        }
    );

    String result = service.condenseIfNeeded("C".repeat(2100), "question");

    assertEquals(3, calls.get());
    assertEquals("final merged summary", result);
  }

  private KnowledgeBaseQueryProperties.LongText baseProperties() {
    KnowledgeBaseQueryProperties.LongText properties = new KnowledgeBaseQueryProperties.LongText();
    properties.setEnabled(true);
    properties.setTriggerChars(1000);
    properties.setChunkChars(1000);
    properties.setOverlapChars(0);
    properties.setMaxBatches(5);
    properties.setSummaryMaxChars(10000);
    return properties;
  }
}
