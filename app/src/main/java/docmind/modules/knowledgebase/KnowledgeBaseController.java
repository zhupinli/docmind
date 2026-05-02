package docmind.modules.knowledgebase;

import docmind.common.annotation.RateLimit;
import docmind.common.result.Result;
import docmind.modules.knowledgebase.model.KnowledgeBaseListItemDTO;
import docmind.modules.knowledgebase.model.KnowledgeBaseStatsDTO;
import docmind.modules.knowledgebase.model.QueryRequest;
import docmind.modules.knowledgebase.model.QueryResponse;
import docmind.modules.knowledgebase.model.VectorStatus;
import docmind.modules.knowledgebase.service.KnowledgeBaseDeleteService;
import docmind.modules.knowledgebase.service.KnowledgeBaseListService;
import docmind.modules.knowledgebase.service.KnowledgeBaseQueryService;
import docmind.modules.knowledgebase.service.KnowledgeBaseUploadService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import reactor.core.publisher.Flux;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Knowledge base management API.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@Tag(name = "Knowledge Base", description = "Upload, download, query, categorize, and vectorize documents")
public class KnowledgeBaseController {

  private final KnowledgeBaseUploadService uploadService;
  private final KnowledgeBaseQueryService queryService;
  private final KnowledgeBaseListService listService;
  private final KnowledgeBaseDeleteService deleteService;

  @GetMapping("/api/knowledgebase/list")
  public Result<List<KnowledgeBaseListItemDTO>> getAllKnowledgeBases(
      @RequestParam(value = "sortBy", required = false) String sortBy,
      @RequestParam(value = "vectorStatus", required = false) String vectorStatus
  ) {
    VectorStatus status = null;
    if (vectorStatus != null && !vectorStatus.isBlank()) {
      try {
        status = VectorStatus.valueOf(vectorStatus.toUpperCase());
      } catch (IllegalArgumentException e) {
        return Result.error("Invalid vectorization status: " + vectorStatus);
      }
    }

    return Result.success(listService.listKnowledgeBases(status, sortBy));
  }

  @GetMapping("/api/knowledgebase/{id}")
  public Result<KnowledgeBaseListItemDTO> getKnowledgeBase(@PathVariable Long id) {
    return listService.getKnowledgeBase(id)
        .map(Result::success)
        .orElse(Result.error("Knowledge base not found"));
  }

  @DeleteMapping("/api/knowledgebase/{id}")
  public Result<Void> deleteKnowledgeBase(@PathVariable Long id) {
    deleteService.deleteKnowledgeBase(id);
    return Result.success(null);
  }

  @PostMapping("/api/knowledgebase/query")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 10)
  @RateLimit(dimension = RateLimit.Dimension.IP, count = 10)
  public Result<QueryResponse> queryKnowledgeBase(@Valid @RequestBody QueryRequest request) {
    return Result.success(queryService.queryKnowledgeBase(request));
  }

  @PostMapping(value = "/api/knowledgebase/query/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
  @RateLimit(dimension = RateLimit.Dimension.IP, count = 5)
  public Flux<String> queryKnowledgeBaseStream(@Valid @RequestBody QueryRequest request) {
    log.debug("Knowledge base stream query received: kbIds={}, question={}, thread={}, virtual={}",
        request.knowledgeBaseIds(),
        request.question(),
        Thread.currentThread(),
        Thread.currentThread().isVirtual());
    return queryService.answerQuestionStream(request.knowledgeBaseIds(), request.question());
  }

  @GetMapping("/api/knowledgebase/categories")
  public Result<List<String>> getAllCategories() {
    return Result.success(listService.getAllCategories());
  }

  @GetMapping("/api/knowledgebase/category/{category}")
  public Result<List<KnowledgeBaseListItemDTO>> getByCategory(@PathVariable String category) {
    return Result.success(listService.listByCategory(category));
  }

  @GetMapping("/api/knowledgebase/uncategorized")
  public Result<List<KnowledgeBaseListItemDTO>> getUncategorized() {
    return Result.success(listService.listByCategory(null));
  }

  @PutMapping("/api/knowledgebase/{id}/category")
  public Result<Void> updateCategory(@PathVariable Long id, @RequestBody Map<String, String> body) {
    listService.updateCategory(id, body.get("category"));
    return Result.success(null);
  }

  @PostMapping(value = "/api/knowledgebase/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 3)
  @RateLimit(dimension = RateLimit.Dimension.IP, count = 3)
  public Result<Map<String, Object>> uploadKnowledgeBase(
      @RequestParam("file") MultipartFile file,
      @RequestParam(value = "name", required = false) String name,
      @RequestParam(value = "category", required = false) String category
  ) {
    return Result.success(uploadService.uploadKnowledgeBase(file, name, category));
  }

  @GetMapping("/api/knowledgebase/{id}/download")
  public ResponseEntity<byte[]> downloadKnowledgeBase(@PathVariable Long id) {
    var entity = listService.getEntityForDownload(id);
    byte[] fileContent = listService.downloadFile(id);

    String encodedFilename = URLEncoder.encode(entity.getOriginalFilename(), StandardCharsets.UTF_8)
        .replaceAll("\\+", "%20");

    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_DISPOSITION,
            "attachment; filename=\"" + encodedFilename + "\"; filename*=UTF-8''" + encodedFilename)
        .header(HttpHeaders.CONTENT_TYPE,
            entity.getContentType() != null
                ? entity.getContentType()
                : MediaType.APPLICATION_OCTET_STREAM_VALUE)
        .body(fileContent);
  }

  @GetMapping("/api/knowledgebase/search")
  public Result<List<KnowledgeBaseListItemDTO>> search(@RequestParam("keyword") String keyword) {
    return Result.success(listService.search(keyword));
  }

  @GetMapping("/api/knowledgebase/stats")
  public Result<KnowledgeBaseStatsDTO> getStatistics() {
    return Result.success(listService.getStatistics());
  }

  @PostMapping("/api/knowledgebase/{id}/revectorize")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 2)
  @RateLimit(dimension = RateLimit.Dimension.IP, count = 2)
  public Result<Void> revectorize(@PathVariable Long id) {
    uploadService.revectorize(id);
    return Result.success(null);
  }
}
