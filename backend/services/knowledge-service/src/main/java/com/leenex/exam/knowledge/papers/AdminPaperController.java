package com.leenex.exam.knowledge.papers;

import com.leenex.exam.platform.security.CurrentUser;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Past-paper extraction (contract tag Admin past papers). */
@RestController
@RequestMapping("/api/admin/ai/papers")
public class AdminPaperController {

    public record StartInput(@NotNull UUID paperMaterialId, UUID markSchemeMaterialId, @NotNull PaperStore.Method method,
            @Size(max = 200) String subject, @Size(max = 200) String module, @Size(max = 200) String sourceLabel) {
    }

    public record QuestionInput(
            @NotNull @Size(max = 5000) String question,
            @NotNull @Size(max = 5) List<@NotNull @Size(max = 2000) String> options,
            @NotNull @Pattern(regexp = "SINGLE|MULTI") String type,
            @Size(max = 20) String correct,
            boolean needsFigure,
            @Size(max = 200) String topic,
            @NotNull @Pattern(regexp = "SIMPLE|MEDIUM|HARD") String difficulty,
            @Min(10) @Max(600) int seconds,
            @NotNull PaperStore.Review status) {

        PaperService.Edit edit() {
            return new PaperService.Edit(question, options, type, correct, needsFigure, topic, difficulty, seconds, status);
        }
    }

    public record NewQuestionInput(@Min(1) @Max(999) int number, @Min(1) int page, @NotNull @Valid QuestionInput question) {
    }

    private final PaperService papers;
    private final PaperStore store;

    public AdminPaperController(PaperService papers, PaperStore store) {
        this.papers = papers;
        this.store = store;
    }

    @GetMapping
    public List<PaperStore.Extraction> list(@RequestParam(required = false) UUID categoryId) {
        return store.list(categoryId);
    }

    /** Starts reading a paper (and its mark scheme). 202 with the extraction; the questions appear when the job ends. */
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public PaperService.Detail start(@Valid @RequestBody StartInput in) {
        return papers.start(in.paperMaterialId(), in.markSchemeMaterialId(), in.method(), in.subject(), in.module(),
                in.sourceLabel(), CurrentUser.id());
    }

    @GetMapping("/{id}")
    public PaperService.Detail detail(@PathVariable UUID id) {
        return papers.detail(id);
    }

    @PutMapping("/{id}/questions/{questionId}")
    public PaperService.Detail update(@PathVariable UUID id, @PathVariable UUID questionId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch, @Valid @RequestBody QuestionInput in) {
        return papers.update(id, questionId, ifMatchVersion(ifMatch), in.edit(), CurrentUser.id());
    }

    @PostMapping("/{id}/questions")
    @ResponseStatus(HttpStatus.CREATED)
    public PaperService.Detail add(@PathVariable UUID id, @Valid @RequestBody NewQuestionInput in) {
        return papers.add(id, in.number(), in.page(), in.question().edit(), CurrentUser.id());
    }

    @PostMapping("/{id}/approve-ready")
    public Map<String, Integer> approveReady(@PathVariable UUID id) {
        return Map.of("approved", papers.approveReady(id, CurrentUser.id()));
    }

    /** The approved questions as an import file. 409 when none are approved yet. */
    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> export(@PathVariable UUID id, @RequestParam(defaultValue = "xlsx") String format) {
        if (!format.equals("xlsx") && !format.equals("csv")) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Use format xlsx or csv.");
        }
        PaperStore.Extraction e = papers.extraction(id);
        List<List<String>> rows = papers.exportRows(id);
        if (rows.isEmpty()) {
            throw new ApiException(ProblemCode.CONFLICT, "Approve at least one question first.");
        }
        boolean csv = format.equals("csv");
        String name = ImportRules.tag(e.sourceLabel());
        String filename = (name == null ? "past-paper" : name.replace(' ', '-')) + "-questions." + format;
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .contentType(csv ? new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8)
                        : MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(csv ? ImportFileWriter.csv(rows) : ImportFileWriter.xlsx(rows));
    }

    static int ifMatchVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "If-Match header with the record version is required.");
        }
        try {
            return Integer.parseInt(ifMatch.trim().replace("W/", "").replace("\"", ""));
        } catch (NumberFormatException e) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "If-Match must be the record version.");
        }
    }
}
