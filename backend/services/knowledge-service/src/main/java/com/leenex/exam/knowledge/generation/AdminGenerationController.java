package com.leenex.exam.knowledge.generation;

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
import java.util.UUID;
import org.springframework.http.HttpStatus;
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

/** AI question writing (contract tag Admin question writing). */
@RestController
@RequestMapping("/api/admin/ai/generation")
public class AdminGenerationController {

    public record SeedInput(@Size(max = 5000) String question, @Size(max = 5) List<@Size(max = 2000) String> options,
            @Size(max = 1) String correct, @Size(max = 3000) String explanation) {
    }

    /** The exam topic the questions are for (from Topic needs, Phase 11). All fields, or none. */
    public record TargetInput(@NotNull UUID examId, @NotNull @Size(min = 1, max = 300) String examTitle,
            @NotNull UUID topicId, @NotNull @Size(min = 1, max = 300) String topicTitle,
            @NotNull @Pattern(regexp = "WEAK_TOPIC|LOW_SUPPLY|NO_QUESTIONS|OTHER") String reason) {

        GenerationStore.Target target() {
            return new GenerationStore.Target(examId, examTitle.strip(), topicId, topicTitle.strip(), reason);
        }
    }

    public record RequestInput(
            @NotNull UUID nodeId,
            @NotNull GenerationStore.Mode mode,
            @Valid SeedInput seed,
            @Min(1) @Max(50) int count,
            @NotNull @Pattern(regexp = "SIMPLE|MEDIUM|HARD|MIXED") String difficulty,
            @Size(max = 200) String subject,
            @Size(max = 200) String module,
            @Size(max = 200) String topic,
            @Size(max = 1000) String instructions,
            @Valid TargetInput target) {

        GenerationService.Input input() {
            GenerationStore.Seed s = seed == null ? null
                    : new GenerationStore.Seed(seed.question() == null ? null : seed.question().strip(),
                            seed.options() == null ? null : seed.options().stream().map(o -> o == null ? null : o.strip()).toList(),
                            seed.correct() == null ? null : seed.correct().strip().toUpperCase(java.util.Locale.ROOT),
                            seed.explanation());
            return new GenerationService.Input(nodeId, mode, s, count, difficulty, subject, module, topic, instructions,
                    target == null ? null : target.target());
        }
    }

    public record ReviewInput(@NotNull @Pattern(regexp = "DRAFT|REJECTED") String status, @Size(max = 1000) String note) {
    }

    private final GenerationService generation;
    private final GenerationStore store;

    public AdminGenerationController(GenerationService generation, GenerationStore store) {
        this.generation = generation;
        this.store = store;
    }

    @GetMapping
    public List<GenerationStore.Request> list(@RequestParam(required = false) UUID categoryId,
                                              @RequestParam(required = false) UUID examId) {
        return store.list(categoryId, examId);
    }

    /** What a request would use and cost. Nothing is called or charged. */
    @PostMapping("/preview")
    public GenerationService.Preview preview(@Valid @RequestBody RequestInput in) {
        return generation.preview(in.input());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public GenerationService.Detail start(@Valid @RequestBody RequestInput in) {
        return generation.start(in.input(), CurrentUser.id());
    }

    @GetMapping("/{id}")
    public GenerationService.Detail detail(@PathVariable UUID id) {
        return generation.detail(id);
    }

    @PutMapping("/{id}/questions/{questionId}")
    public GenerationService.Detail review(@PathVariable UUID id, @PathVariable UUID questionId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch, @Valid @RequestBody ReviewInput in) {
        return generation.review(id, questionId, ifMatchVersion(ifMatch), in.status(), in.note(), CurrentUser.id());
    }

    public static int ifMatchVersion(String ifMatch) {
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
