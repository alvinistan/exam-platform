package com.leenex.exam.knowledge.autopilot;

import com.leenex.exam.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Book autopilot (ADMIN; see {@link AutopilotService}). */
@RestController
@RequestMapping("/api/admin/ai/autopilot")
public class AdminAutopilotController {

    public record SettingsInput(@NotNull @Min(1) @Max(30) Integer perTopic, @NotNull @Min(0) @Max(100) Integer simple,
            @NotNull @Min(0) @Max(100) Integer medium, @NotNull @Min(0) @Max(100) Integer hard,
            @NotNull @Min(0) @Max(100) Integer publicPercent, @Min(0) @Max(5) Integer figures) {

        AutopilotService.Settings settings() {
            return new AutopilotService.Settings(perTopic, simple, medium, hard, publicPercent, figures == null ? 0 : figures);
        }
    }

    public record PreviewInput(@NotNull UUID materialId, @NotNull @Valid SettingsInput settings) {
    }

    public record StartInput(@NotNull UUID materialId, UUID categoryId, @Size(max = 80) String newCategoryName,
            @NotNull @Size(min = 2, max = 160) String examTitle, @NotNull @Valid SettingsInput settings) {
    }

    private final AutopilotService autopilot;

    public AdminAutopilotController(AutopilotService autopilot) {
        this.autopilot = autopilot;
    }

    /** What a run would make and roughly cost; changes nothing. */
    @PostMapping("/preview")
    public AutopilotService.Preview preview(@Valid @RequestBody PreviewInput in) {
        return autopilot.preview(in.materialId(), in.settings().settings());
    }

    /** Creates the exam and its topics in the catalogue (as the signed-in admin), then starts writing in the background. */
    @PostMapping
    public ResponseEntity<AutopilotService.Detail> start(@Valid @RequestBody StartInput in,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        AutopilotService.Detail d = autopilot.start(new AutopilotService.StartInput(in.materialId(), in.categoryId(),
                in.newCategoryName(), in.examTitle(), in.settings().settings()), authorization, CurrentUser.id());
        return ResponseEntity.accepted().location(URI.create("/api/admin/ai/autopilot/" + d.run().id())).body(d);
    }

    @GetMapping
    public List<AutopilotService.Detail> list(@RequestParam(required = false) UUID materialId) {
        return autopilot.list(materialId);
    }

    @GetMapping("/{runId}")
    public AutopilotService.Detail detail(@PathVariable UUID runId) {
        return autopilot.detail(runId);
    }

    /** Stops the run. Questions already sent stay in the banks as drafts. */
    @PostMapping("/{runId}/cancel")
    public AutopilotService.Detail cancel(@PathVariable UUID runId) {
        return autopilot.cancel(runId);
    }
}
