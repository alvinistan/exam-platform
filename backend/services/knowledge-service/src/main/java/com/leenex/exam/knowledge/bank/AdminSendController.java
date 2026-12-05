package com.leenex.exam.knowledge.bank;

import com.leenex.exam.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Sending ready AI drafts to the question bank (contract tag Admin question writing). */
@RestController
public class AdminSendController {

    public record SendInput(@Size(max = 50) List<@NotNull UUID> questionIds, @NotNull UUID topicId,
            @NotNull @Pattern(regexp = "MAIN|TRIAL") String bank) {
    }

    private final SendService send;
    private final CatalogClient catalog;

    public AdminSendController(SendService send, CatalogClient catalog) {
        this.send = send;
        this.catalog = catalog;
    }

    /** Whether this server can send to the question bank (its client secret is set). */
    @GetMapping("/api/admin/ai/question-bank/status")
    public Map<String, Boolean> status() {
        return Map.of("configured", catalog.configured());
    }

    /** Sends the chosen drafts (or every ready one when questionIds is absent) as drafts to the topic and bank. */
    @PostMapping("/api/admin/ai/generation/{requestId}/send")
    public SendService.Result send(@PathVariable UUID requestId, @Valid @RequestBody SendInput in) {
        return send.send(requestId, in.questionIds(), in.topicId(), in.bank(), CurrentUser.id());
    }
}
