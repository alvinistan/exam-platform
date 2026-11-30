package com.leenex.exam.catalog.ai;

import com.leenex.exam.catalog.question.Bank;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * knowledge-service → catalog: AI-written drafts (ADR-020). Service tokens with scope {@code catalog.ai-drafts} only;
 * the gateway never routes {@code /internal/**}. 201 when made, 200 when this draft was already received.
 */
@RestController
@PreAuthorize("hasAuthority('SCOPE_catalog.ai-drafts')")
public class InternalAiDraftController {

    public record SourceInput(@NotBlank @Size(max = 300) String title, @Min(1) int pageFrom, @Min(1) int pageTo) {
    }

    public record DraftInput(
            @NotNull UUID generatedQuestionId,
            @NotNull UUID requestId,
            UUID categoryId,
            @NotNull Bank bank,
            @NotNull UUID topicId,
            @NotNull UUID sentBy,
            @NotBlank @Size(max = 5000) String question,
            @NotNull @Size(min = 4, max = 5) List<@NotBlank @Size(max = 2000) String> options,
            @NotNull @Pattern(regexp = "[A-E]") String correct,
            @NotBlank @Size(max = 3000) String explanation,
            @Size(max = 10) List<@NotNull @Size(max = 500) String> keyPoints,
            @NotNull @Pattern(regexp = "SIMPLE|MEDIUM|HARD") String difficulty,
            @Min(10) @Max(600) Integer estSeconds,
            @NotBlank @Size(max = 200) String topicName,
            @NotBlank @Size(max = 400) String curriculum,
            @NotEmpty @Size(max = 20) List<@Valid @NotNull SourceInput> evidence,
            @NotBlank @Size(max = 200) String writerModel,
            @NotBlank @Size(max = 60) String writerPrompt,
            @Size(max = 200) String checkerModel,
            @Size(max = 60) String checkerPrompt,
            @Pattern(regexp = "PASS|PASS_WITH_WARNINGS|NEEDS_REVIEW|INSUFFICIENT_EVIDENCE") String checkStatus,
            @Size(max = 10) List<@NotNull @Size(max = 300) String> checkReasons,
            @Pattern(regexp = "[A-E]") String checkerAnswer,
            @Size(max = 1000) String checkerQuote,
            boolean quoteFound,
            @NotNull @Pattern(regexp = "WRITER|ADMIN") String answerSource,
            @Size(max = 1000) String answerNote,
            @Valid ImageInput image) {
    }

    /**
     * A labelled picture (letters only) to show with the question (Phase 12): PNG or JPEG, base64, at most 2 MB once
     * decoded; cleaned and stored like an administrator's upload.
     */
    public record ImageInput(@NotBlank @Size(max = 2_900_000) String base64, @NotBlank @Size(max = 300) String alt,
                             UUID annotationId, @Min(1) Integer revision, UUID figureId) {
    }

    private final AiDraftService drafts;

    public InternalAiDraftController(AiDraftService drafts) {
        this.drafts = drafts;
    }

    private static AiDraftService.Image image(ImageInput in) {
        if (in == null) {
            return null;
        }
        byte[] bytes;
        try {
            bytes = java.util.Base64.getDecoder().decode(in.base64());
        } catch (IllegalArgumentException e) {
            throw com.leenex.exam.catalog.support.Requests.invalid("image.base64", "must be base64");
        }
        return new AiDraftService.Image(bytes, in.alt().strip(), in.annotationId(), in.revision(), in.figureId());
    }

    @PostMapping("/internal/ai-drafts")
    public ResponseEntity<AiDraftService.Received> receive(@Valid @RequestBody DraftInput in) {
        AiDraftService.Received r = drafts.receive(new AiDraftService.Draft(in.generatedQuestionId(), in.requestId(),
                in.categoryId(), in.bank(), in.topicId(), in.sentBy(), in.question(), in.options(), in.correct(),
                in.explanation(), in.keyPoints(), in.difficulty(), in.estSeconds(), in.topicName(), in.curriculum(),
                in.evidence().stream().map(e -> new AiProvenanceStore.Source(e.title(), e.pageFrom(), e.pageTo())).toList(),
                in.writerModel(), in.writerPrompt(), in.checkerModel(), in.checkerPrompt(), in.checkStatus(),
                in.checkReasons(), in.checkerAnswer(), in.checkerQuote(), in.quoteFound(), in.answerSource(),
                in.answerNote(), image(in.image())));
        return ResponseEntity.status(r.created() ? HttpStatus.CREATED : HttpStatus.OK).body(r);
    }
}
