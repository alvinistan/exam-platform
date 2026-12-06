package com.leenex.exam.knowledge.prompts;

import com.leenex.exam.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Admin → Learning → prompts (Learning Phase 6, ADR-022 §4). ADMIN only, by /api/admin/**. Calls that check the lesson
 * tree or the sections ask content-service with the admin's own token.
 */
@RestController
public class AdminPromptController {

    private final PromptService prompts;
    private final PromptImport imports;

    public AdminPromptController(PromptService prompts, PromptImport imports) {
        this.prompts = prompts;
        this.imports = imports;
    }

    public record VersionInput(@Size(max = 50000) String systemInstruction, @Size(max = 50000) String userTemplate,
                               String outputFormat, JsonNode outputSchema, UUID modelId, BigDecimal temperature,
                               Integer maxOutputTokens, Integer maxOutputChars, String knowledgeScope,
                               String qualificationFilter, @Size(max = 1000) String note) {

        PromptService.VersionInput toService() {
            return new PromptService.VersionInput(systemInstruction, userTemplate, outputFormat, outputSchema, modelId,
                    temperature, maxOutputTokens, maxOutputChars, knowledgeScope, qualificationFilter, note);
        }
    }

    public record CreateInput(@NotBlank String sectionKey, @NotBlank String key, @NotBlank @Size(max = 120) String name,
                              @Size(max = 1000) String description, @NotBlank String scopeLevel, UUID categoryId,
                              @Size(max = 60) String scopeRef, Boolean enabled, @NotNull @Valid VersionInput version) {
    }

    public record UpdateInput(@NotBlank @Size(max = 120) String name, @Size(max = 1000) String description,
                              Boolean enabled, @NotNull Integer version) {
    }

    public record RollbackInput(@NotNull UUID versionId) {
    }

    public record CopyInput(@NotBlank String scopeLevel, UUID categoryId, @Size(max = 60) String scopeRef) {
    }

    public record BriefInput(@NotBlank @Size(max = 20000) String text) {
    }

    public record PreviewInput(UUID versionId, UUID categoryId, @NotNull UUID nodeId, String qualification) {
    }

    /** The {{variables}} prompts may use. */
    @GetMapping("/api/admin/ai/prompt-variables")
    public List<PromptVariables.Variable> variables() {
        return PromptVariables.ALL;
    }

    /** A category's prompts and the global ones (archived ones with {@code archived=true}). */
    @GetMapping("/api/admin/ai/prompts")
    public List<PromptService.Summary> list(@RequestParam UUID categoryId, @RequestParam(required = false) String sectionKey,
                                            @RequestParam(defaultValue = "false") boolean archived) {
        return prompts.list(categoryId, sectionKey, archived);
    }

    @PostMapping("/api/admin/ai/prompts")
    @ResponseStatus(HttpStatus.CREATED)
    public PromptService.Detail create(@Valid @RequestBody CreateInput in,
                                       @RequestHeader("Authorization") String authorization) {
        return prompts.create(new PromptService.PromptInput(in.sectionKey(), in.key(), in.name(), in.description(),
                in.scopeLevel(), in.categoryId(), in.scopeRef(), in.enabled(), in.version().toService()),
                authorization, CurrentUser.id());
    }

    /** Which prompt of each key applies for a section, optionally for one tree item and a qualification. */
    @GetMapping("/api/admin/ai/prompts/resolve")
    public PromptService.Resolution resolve(@RequestParam UUID categoryId, @RequestParam String sectionKey,
                                            @RequestParam(required = false) UUID nodeId,
                                            @RequestParam(required = false) String qualification,
                                            @RequestHeader("Authorization") String authorization) {
        return prompts.resolve(categoryId, sectionKey, nodeId, qualification, authorization);
    }

    @GetMapping("/api/admin/ai/prompts/{promptId}")
    public PromptService.Detail detail(@PathVariable UUID promptId) {
        return prompts.detail(promptId);
    }

    @PutMapping("/api/admin/ai/prompts/{promptId}")
    public PromptService.Detail update(@PathVariable UUID promptId, @Valid @RequestBody UpdateInput in) {
        return prompts.update(promptId, in.name(), in.description(), in.enabled(), in.version(), CurrentUser.id());
    }

    @DeleteMapping("/api/admin/ai/prompts/{promptId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID promptId) {
        prompts.delete(promptId, CurrentUser.id());
    }

    /** Saves a new version (versions never change) and makes it current. */
    @PostMapping("/api/admin/ai/prompts/{promptId}/versions")
    @ResponseStatus(HttpStatus.CREATED)
    public PromptService.Detail addVersion(@PathVariable UUID promptId, @Valid @RequestBody VersionInput in) {
        return prompts.addVersion(promptId, in.toService(), CurrentUser.id());
    }

    @GetMapping("/api/admin/ai/prompts/{promptId}/versions/{versionId}")
    public PromptService.Version version(@PathVariable UUID promptId, @PathVariable UUID versionId) {
        return prompts.version(promptId, versionId);
    }

    @PostMapping("/api/admin/ai/prompts/{promptId}/rollback")
    public PromptService.Detail rollback(@PathVariable UUID promptId, @Valid @RequestBody RollbackInput in) {
        return prompts.rollback(promptId, in.versionId(), CurrentUser.id());
    }

    @PostMapping("/api/admin/ai/prompts/{promptId}/archive")
    public PromptService.Detail archive(@PathVariable UUID promptId) {
        return prompts.archive(promptId, true, CurrentUser.id());
    }

    @PostMapping("/api/admin/ai/prompts/{promptId}/restore")
    public PromptService.Detail restore(@PathVariable UUID promptId) {
        return prompts.archive(promptId, false, CurrentUser.id());
    }

    /** "Customise": a copy at a narrower scope; the original isn't changed. */
    @PostMapping("/api/admin/ai/prompts/{promptId}/copy")
    @ResponseStatus(HttpStatus.CREATED)
    public PromptService.Detail copy(@PathVariable UUID promptId, @Valid @RequestBody CopyInput in,
                                     @RequestHeader("Authorization") String authorization) {
        return prompts.copy(promptId, in.scopeLevel(), in.categoryId(), in.scopeRef(), authorization, CurrentUser.id());
    }

    @GetMapping("/api/admin/ai/prompts/{promptId}/briefs")
    public List<PromptService.Brief> briefs(@PathVariable UUID promptId) {
        return prompts.briefs(promptId);
    }

    @PutMapping("/api/admin/ai/prompts/{promptId}/briefs/{externalId}")
    public PromptService.Brief saveBrief(@PathVariable UUID promptId, @PathVariable String externalId,
                                         @Valid @RequestBody BriefInput in) {
        return prompts.saveBrief(promptId, externalId, in.text(), CurrentUser.id());
    }

    @DeleteMapping("/api/admin/ai/prompts/{promptId}/briefs/{externalId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteBrief(@PathVariable UUID promptId, @PathVariable String externalId) {
        prompts.deleteBrief(promptId, externalId, CurrentUser.id());
    }

    /** The version rendered for one subtopic with what is known now (the evidence is added at generation). */
    @PostMapping("/api/admin/ai/prompts/{promptId}/preview")
    public PromptService.Preview preview(@PathVariable UUID promptId, @Valid @RequestBody PreviewInput in,
                                         @RequestHeader("Authorization") String authorization) {
        return prompts.preview(promptId, in.versionId(), in.categoryId(), in.nodeId(), in.qualification(),
                authorization);
    }

    /** Turns the package's prompt files into prompts and briefs (P02 ones off). Safe to repeat. */
    @PostMapping("/api/admin/ai/packages/{packageId}/prompts")
    public PromptImport.Report importPrompts(@PathVariable UUID packageId,
                                             @RequestHeader("Authorization") String authorization) {
        return imports.importPrompts(packageId, authorization, CurrentUser.id());
    }
}
