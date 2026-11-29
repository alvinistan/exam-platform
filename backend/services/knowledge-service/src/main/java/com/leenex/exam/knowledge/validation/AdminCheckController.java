package com.leenex.exam.knowledge.validation;

import com.leenex.exam.knowledge.generation.AdminGenerationController;
import com.leenex.exam.knowledge.generation.GenerationService;
import com.leenex.exam.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Independent answer checks of AI-written drafts (contract tag Admin answer checks). */
@RestController
@RequestMapping("/api/admin/ai/generation/{requestId}")
public class AdminCheckController {

    public record CheckInput(@NotNull CheckService.Scope scope, UUID questionId) {
    }

    public record AnswerInput(@NotNull @Size(max = 1) String correct, @Size(max = 1000) String note) {
    }

    private final CheckService checks;

    public AdminCheckController(CheckService checks) {
        this.checks = checks;
    }

    /** What checking would use and cost. Nothing is called or charged. */
    @PostMapping("/check/preview")
    public CheckService.Preview preview(@PathVariable UUID requestId, @Valid @RequestBody CheckInput in) {
        return checks.preview(requestId, in.scope(), in.questionId());
    }

    @PostMapping("/check")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public GenerationService.Detail start(@PathVariable UUID requestId, @Valid @RequestBody CheckInput in) {
        return checks.start(requestId, in.scope(), in.questionId(), CurrentUser.id());
    }

    @GetMapping("/questions/{questionId}/checks")
    public List<CheckStore.Report> reports(@PathVariable UUID requestId, @PathVariable UUID questionId) {
        return checks.reports(requestId, questionId);
    }

    @PutMapping("/questions/{questionId}/answer")
    public GenerationService.Detail decide(@PathVariable UUID requestId, @PathVariable UUID questionId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch, @Valid @RequestBody AnswerInput in) {
        return checks.decide(requestId, questionId, AdminGenerationController.ifMatchVersion(ifMatch), in.correct(), in.note(),
                CurrentUser.id());
    }
}
