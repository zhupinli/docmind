package docmind.modules.knowledgebase.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Condenses long retrieved contexts through batch summarization and optional second-pass merging.
 */
@Slf4j
@Service
public class KnowledgeBaseLongTextService {

  private final KnowledgeBaseQueryProperties.LongText properties;
  private final SummaryInvoker summaryInvoker;

  public KnowledgeBaseLongTextService(
      ChatClient.Builder chatClientBuilder,
      KnowledgeBaseQueryProperties queryProperties
  ) {
    this(queryProperties.getLongText(), prompt -> chatClientBuilder.build()
        .prompt()
        .user(prompt)
        .call()
        .content());
  }

  KnowledgeBaseLongTextService(
      KnowledgeBaseQueryProperties.LongText properties,
      SummaryInvoker summaryInvoker
  ) {
    this.properties = properties;
    this.summaryInvoker = summaryInvoker;
  }

  public String condenseIfNeeded(String rawContext, String question) {
    if (!shouldCondense(rawContext)) {
      return rawContext;
    }
    return condense(rawContext, question);
  }

  boolean shouldCondense(String context) {
    return properties.isEnabled()
        && context != null
        && context.length() > Math.max(1, properties.getTriggerChars());
  }

  List<String> splitLongText(String text) {
    if (text == null || text.isBlank()) {
      return List.of();
    }

    int chunkChars = Math.max(1000, properties.getChunkChars());
    int overlapChars = Math.max(0, Math.min(properties.getOverlapChars(), chunkChars / 3));
    int maxBatches = Math.max(1, properties.getMaxBatches());
    List<String> chunks = new ArrayList<>();

    int start = 0;
    while (start < text.length() && chunks.size() < maxBatches) {
      int end = Math.min(text.length(), start + chunkChars);
      if (end < text.length()) {
        int paragraphBreak = text.lastIndexOf("\n\n", end);
        if (paragraphBreak > start + chunkChars / 2) {
          end = paragraphBreak;
        }
      }
      String chunk = text.substring(start, end).trim();
      if (!chunk.isBlank()) {
        chunks.add(chunk);
      }
      if (end >= text.length()) {
        break;
      }
      start = Math.max(end - overlapChars, start + 1);
    }
    return chunks;
  }

  private String condense(String rawContext, String question) {
    List<String> chunks = splitLongText(rawContext);
    if (chunks.isEmpty()) {
      return rawContext;
    }

    log.info("Long-text processing started: contextChars={}, chunks={}", rawContext.length(), chunks.size());
    List<String> batchSummaries = new ArrayList<>();
    for (int i = 0; i < chunks.size(); i++) {
      String summary = summarizeChunk(question, chunks.get(i), i + 1, chunks.size());
      if (summary != null && !summary.isBlank()) {
        batchSummaries.add("Batch " + (i + 1) + ":\n" + summary.trim());
      }
    }

    if (batchSummaries.isEmpty()) {
      log.warn("Long-text processing produced no summaries, falling back to clipped context");
      return clip(rawContext, properties.getSummaryMaxChars());
    }

    String merged = String.join("\n\n---\n\n", batchSummaries);
    String finalContext = merged.length() > properties.getSummaryMaxChars()
        ? summarizeMergedContext(question, merged)
        : merged;
    log.info("Long-text processing completed: originalChars={}, summaryChars={}",
        rawContext.length(), finalContext.length());
    return finalContext;
  }

  private String summarizeChunk(String question, String chunk, int batchNumber, int totalBatches) {
    String prompt = """
        You are compressing retrieved knowledge-base evidence for a later final answer.
        Keep only information that helps answer the user question.
        Do not invent facts. Preserve key names, numbers, constraints, conclusions and conflicts.
        If this batch contains no useful information, return: NO_RELEVANT_EVIDENCE.

        User question:
        %s

        Batch %d of %d:
        %s

        Return a concise Chinese evidence summary with bullet points.
        """.formatted(question, batchNumber, totalBatches, chunk);

    try {
      String summary = summaryInvoker.summarize(prompt);
      if (summary == null || summary.isBlank() || "NO_RELEVANT_EVIDENCE".equalsIgnoreCase(summary.trim())) {
        return "";
      }
      return summary.trim();
    } catch (Exception e) {
      log.warn("Long-text batch summarization failed: batch={}, error={}", batchNumber, e.getMessage());
      return clip(chunk, Math.max(1000, properties.getChunkChars() / 3));
    }
  }

  private String summarizeMergedContext(String question, String mergedSummaries) {
    String prompt = """
        You are merging batch-level evidence summaries into one compact context for final RAG answering.
        Remove duplicates, keep facts traceable to the provided summaries, and preserve contradictions if present.
        Do not answer the user yet; only produce the final evidence context.

        User question:
        %s

        Batch summaries:
        %s

        Return Chinese final evidence context, within %d characters.
        """.formatted(question, mergedSummaries, properties.getSummaryMaxChars());

    try {
      String summary = summaryInvoker.summarize(prompt);
      if (summary == null || summary.isBlank()) {
        return clip(mergedSummaries, properties.getSummaryMaxChars());
      }
      return clip(summary.trim(), properties.getSummaryMaxChars());
    } catch (Exception e) {
      log.warn("Long-text second-pass summarization failed: {}", e.getMessage());
      return clip(mergedSummaries, properties.getSummaryMaxChars());
    }
  }

  private String clip(String text, int maxChars) {
    if (text == null || text.length() <= maxChars) {
      return text;
    }
    return text.substring(0, Math.max(0, maxChars)) + "\n\n[Context clipped due to length]";
  }

  @FunctionalInterface
  interface SummaryInvoker {
    String summarize(String prompt);
  }
}
