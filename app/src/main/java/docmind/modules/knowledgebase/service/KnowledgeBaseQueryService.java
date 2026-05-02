package docmind.modules.knowledgebase.service;

import docmind.common.exception.BusinessException;
import docmind.common.exception.ErrorCode;
import docmind.modules.knowledgebase.model.QueryRequest;
import docmind.modules.knowledgebase.model.QueryResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.document.Document;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * Knowledge-base RAG query service using hybrid retrieval.
 */
@Slf4j
@Service
public class KnowledgeBaseQueryService {

  private static final String NO_RESULT_RESPONSE =
      "Sorry, no relevant information was found in the selected knowledge bases. "
          + "Please try a more specific question or add more context.";
  private static final int STREAM_PROBE_CHARS = 120;
  private static final int MAX_REWRITE_HISTORY_CHAR = 200;

  private final ChatClient chatClient;
  private final KnowledgeBaseHybridSearchService hybridSearchService;
  private final KnowledgeBaseAgentTools agentTools;
  private final KnowledgeBaseLongTextService longTextService;
  private final KnowledgeBaseListService listService;
  private final KnowledgeBaseCountService countService;
  private final PromptTemplate systemPromptTemplate;
  private final PromptTemplate userPromptTemplate;
  private final PromptTemplate rewritePromptTemplate;
  private final boolean rewriteEnabled;
  private final int shortQueryLength;
  private final int topkShort;
  private final int topkMedium;
  private final int topkLong;
  private final double minScoreShort;
  private final double minScoreDefault;

  public KnowledgeBaseQueryService(
      ChatClient.Builder chatClientBuilder,
      KnowledgeBaseHybridSearchService hybridSearchService,
      KnowledgeBaseAgentTools agentTools,
      KnowledgeBaseLongTextService longTextService,
      KnowledgeBaseListService listService,
      KnowledgeBaseCountService countService,
      KnowledgeBaseQueryProperties queryProperties,
      ResourceLoader resourceLoader
  ) throws IOException {
    this.chatClient = chatClientBuilder.build();
    this.hybridSearchService = hybridSearchService;
    this.agentTools = agentTools;
    this.longTextService = longTextService;
    this.listService = listService;
    this.countService = countService;
    this.systemPromptTemplate = new PromptTemplate(
        resourceLoader.getResource(queryProperties.getSystemPromptPath())
            .getContentAsString(StandardCharsets.UTF_8)
    );
    this.userPromptTemplate = new PromptTemplate(
        resourceLoader.getResource(queryProperties.getUserPromptPath())
            .getContentAsString(StandardCharsets.UTF_8)
    );
    this.rewritePromptTemplate = new PromptTemplate(
        resourceLoader.getResource(queryProperties.getRewritePromptPath())
            .getContentAsString(StandardCharsets.UTF_8)
    );
    this.rewriteEnabled = queryProperties.getRewrite().isEnabled();
    this.shortQueryLength = queryProperties.getSearch().getShortQueryLength();
    this.topkShort = queryProperties.getSearch().getTopkShort();
    this.topkMedium = queryProperties.getSearch().getTopkMedium();
    this.topkLong = queryProperties.getSearch().getTopkLong();
    this.minScoreShort = queryProperties.getSearch().getMinScoreShort();
    this.minScoreDefault = queryProperties.getSearch().getMinScoreDefault();
  }

  public String answerQuestion(Long knowledgeBaseId, String question) {
    return answerQuestion(List.of(knowledgeBaseId), question);
  }

  public String answerQuestion(List<Long> knowledgeBaseIds, String question) {
    log.info("Knowledge-base question received: kbIds={}, question={}", knowledgeBaseIds, question);
    if (knowledgeBaseIds == null || knowledgeBaseIds.isEmpty() || normalizeQuestion(question).isBlank()) {
      return NO_RESULT_RESPONSE;
    }

    countService.updateQuestionCounts(knowledgeBaseIds);
    QueryContext queryContext = buildQueryContext(question, List.of());
    List<Document> relevantDocs = retrieveRelevantDocs(queryContext, knowledgeBaseIds);

    if (!hasEffectiveHit(relevantDocs)) {
      return NO_RESULT_RESPONSE;
    }

    String context = buildContext(relevantDocs, question);
    String systemPrompt = buildSystemPrompt();
    String userPrompt = buildUserPrompt(context, question);

    try {
      String answer = chatClient.prompt()
          .system(systemPrompt)
          .tools(agentTools)
          .user(userPrompt)
          .call()
          .content();
      log.info("Knowledge-base answer completed: kbIds={}", knowledgeBaseIds);
      return normalizeAnswer(answer);
    } catch (Exception e) {
      log.error("Knowledge-base answer failed: {}", e.getMessage(), e);
      throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_QUERY_FAILED,
          "Knowledge-base query failed: " + e.getMessage());
    }
  }

  public QueryResponse queryKnowledgeBase(QueryRequest request) {
    String answer = answerQuestion(request.knowledgeBaseIds(), request.question());
    List<String> kbNames = listService.getKnowledgeBaseNames(request.knowledgeBaseIds());
    Long primaryKbId = request.knowledgeBaseIds().getFirst();
    return new QueryResponse(answer, primaryKbId, String.join(", ", kbNames));
  }

  public Flux<String> answerQuestionStream(List<Long> knowledgeBaseIds, String question) {
    return answerQuestionStream(knowledgeBaseIds, question, List.of());
  }

  public Flux<String> answerQuestionStream(
      List<Long> knowledgeBaseIds,
      String question,
      List<Message> history
  ) {
    log.info("Knowledge-base stream question received: kbIds={}, question={}, historySize={}",
        knowledgeBaseIds, question, history != null ? history.size() : 0);
    if (knowledgeBaseIds == null || knowledgeBaseIds.isEmpty() || normalizeQuestion(question).isBlank()) {
      return Flux.just(NO_RESULT_RESPONSE);
    }

    try {
      countService.updateQuestionCounts(knowledgeBaseIds);
      List<Message> effectiveHistory = sanitizeHistory(history);
      QueryContext queryContext = buildQueryContext(question, effectiveHistory);
      List<Document> relevantDocs = retrieveRelevantDocs(queryContext, knowledgeBaseIds);

      if (!hasEffectiveHit(relevantDocs)) {
        return Flux.just(NO_RESULT_RESPONSE);
      }

      String context = buildContext(relevantDocs, question);
      String systemPrompt = buildSystemPrompt();
      String userPrompt = buildUserPrompt(context, question);

      var promptSpec = chatClient.prompt().system(systemPrompt);
      if (!effectiveHistory.isEmpty()) {
        promptSpec = promptSpec.messages(effectiveHistory);
      }

      Flux<String> responseFlux = promptSpec
          .tools(agentTools)
          .user(userPrompt)
          .stream()
          .content();

      return normalizeStreamOutput(responseFlux)
          .doOnComplete(() -> log.info("Knowledge-base stream answer completed: kbIds={}", knowledgeBaseIds))
          .onErrorResume(e -> {
            log.error("Knowledge-base stream answer failed: kbIds={}, error={}",
                knowledgeBaseIds, e.getMessage(), e);
            return Flux.just("[Error] Knowledge-base query failed. Please try again later.");
          });
    } catch (Exception e) {
      log.error("Knowledge-base stream query failed: {}", e.getMessage(), e);
      return Flux.just("[Error] Knowledge-base query failed: " + e.getMessage());
    }
  }

  private String buildSystemPrompt() {
    return systemPromptTemplate.render();
  }

  private String buildUserPrompt(String context, String question) {
    Map<String, Object> variables = new HashMap<>();
    variables.put("context", context);
    variables.put("question", question);
    return userPromptTemplate.render(variables);
  }

  private String buildContext(List<Document> relevantDocs, String question) {
    String rawContext = relevantDocs.stream()
        .map(Document::getText)
        .collect(Collectors.joining("\n\n---\n\n"));
    return longTextService.condenseIfNeeded(rawContext, question);
  }

  private QueryContext buildQueryContext(String originalQuestion, List<Message> history) {
    String normalizedQuestion = normalizeQuestion(originalQuestion);
    String rewrittenQuestion = rewriteQuestion(normalizedQuestion, history);
    Set<String> candidates = new LinkedHashSet<>();
    candidates.add(rewrittenQuestion);
    candidates.add(normalizedQuestion);
    return new QueryContext(normalizedQuestion, new ArrayList<>(candidates), resolveSearchParams(normalizedQuestion));
  }

  private List<Message> sanitizeHistory(List<Message> history) {
    return history == null || history.isEmpty() ? List.of() : history;
  }

  private String normalizeQuestion(String question) {
    return question == null ? "" : question.trim();
  }

  private List<Document> retrieveRelevantDocs(QueryContext queryContext, List<Long> knowledgeBaseIds) {
    for (String candidateQuery : queryContext.candidateQueries()) {
      if (candidateQuery.isBlank()) {
        continue;
      }
      List<Document> docs = hybridSearchService.hybridSearch(
          candidateQuery,
          knowledgeBaseIds,
          queryContext.searchParams().topK(),
          queryContext.searchParams().minScore()
      );
      log.info("Hybrid retrieval candidate query='{}', hits={}", candidateQuery, docs.size());
      if (hasEffectiveHit(docs)) {
        return docs;
      }
    }
    return List.of();
  }

  private SearchParams resolveSearchParams(String question) {
    int compactLength = question.replaceAll("\s+", "").length();
    if (compactLength <= shortQueryLength) {
      return new SearchParams(topkShort, minScoreShort);
    }
    if (compactLength <= 12) {
      return new SearchParams(topkMedium, minScoreDefault);
    }
    return new SearchParams(topkLong, minScoreDefault);
  }

  private String rewriteQuestion(String question, List<Message> history) {
    if (!rewriteEnabled || question.isBlank()) {
      return question;
    }
    try {
      Map<String, Object> variables = new HashMap<>();
      variables.put("question", question);
      variables.put("history", formatHistoryForRewrite(history));
      String rewritePrompt = rewritePromptTemplate.render(variables);
      String rewritten = chatClient.prompt()
          .user(rewritePrompt)
          .call()
          .content();
      if (rewritten == null || rewritten.isBlank()) {
        return question;
      }
      String normalized = rewritten.trim();
      log.info("Query rewrite: origin='{}', rewritten='{}', historySize={}",
          question, normalized, history.size());
      return normalized;
    } catch (Exception e) {
      log.warn("Query rewrite failed, using original question: {}", e.getMessage());
      return question;
    }
  }

  private String formatHistoryForRewrite(List<Message> history) {
    if (history == null || history.isEmpty()) {
      return "";
    }
    StringBuilder sb = new StringBuilder();
    for (Message msg : history) {
      if (msg instanceof UserMessage) {
        sb.append("User: ").append(msg.getText()).append("\n");
      } else if (msg instanceof AssistantMessage) {
        String text = msg.getText();
        if (text.length() > MAX_REWRITE_HISTORY_CHAR) {
          text = text.substring(0, MAX_REWRITE_HISTORY_CHAR) + "...";
        }
        sb.append("Assistant: ").append(text).append("\n");
      }
    }
    return sb.toString().trim();
  }

  private boolean hasEffectiveHit(List<Document> docs) {
    return docs != null && !docs.isEmpty();
  }

  private String normalizeAnswer(String answer) {
    if (answer == null || answer.isBlank()) {
      return NO_RESULT_RESPONSE;
    }
    String normalized = answer.trim();
    return isNoResultLike(normalized) ? NO_RESULT_RESPONSE : normalized;
  }

  private boolean isNoResultLike(String text) {
    String lower = text.toLowerCase();
    return lower.contains("no relevant information")
        || lower.contains("not found")
        || lower.contains("insufficient information")
        || lower.contains("outside the knowledge base")
        || lower.contains("no answer can be generated from the provided content");
  }

  private Flux<String> normalizeStreamOutput(Flux<String> rawFlux) {
    return Flux.create(sink -> {
      StringBuilder probeBuffer = new StringBuilder();
      AtomicBoolean passthrough = new AtomicBoolean(false);
      AtomicBoolean completed = new AtomicBoolean(false);
      final Disposable[] disposableRef = new Disposable[1];

      disposableRef[0] = rawFlux.subscribe(
          chunk -> {
            if (completed.get() || sink.isCancelled()) {
              return;
            }
            if (passthrough.get()) {
              sink.next(chunk);
              return;
            }

            probeBuffer.append(chunk);
            String probeText = probeBuffer.toString();
            if (isNoResultLike(probeText)) {
              completed.set(true);
              sink.next(NO_RESULT_RESPONSE);
              sink.complete();
              if (disposableRef[0] != null) {
                disposableRef[0].dispose();
              }
              return;
            }

            if (probeBuffer.length() >= STREAM_PROBE_CHARS) {
              passthrough.set(true);
              sink.next(probeText);
              probeBuffer.setLength(0);
            }
          },
          sink::error,
          () -> {
            if (completed.get() || sink.isCancelled()) {
              return;
            }
            if (!passthrough.get()) {
              sink.next(normalizeAnswer(probeBuffer.toString()));
            }
            sink.complete();
          }
      );

      sink.onCancel(() -> {
        if (disposableRef[0] != null) {
          disposableRef[0].dispose();
        }
      });
    });
  }

  private record SearchParams(int topK, double minScore) {
  }

  private record QueryContext(String originalQuestion, List<String> candidateQueries, SearchParams searchParams) {
  }
}
