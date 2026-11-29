package com.leenex.exam.knowledge.documents;

import com.leenex.exam.knowledge.jobs.Job;
import com.leenex.exam.knowledge.materials.Material;
import com.leenex.exam.platform.security.CurrentUser;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reviewing what reading found, and approving materials (contract tag Admin document review). Every change goes to
 * the current file version; approving needs the current file read and nothing left unreviewed.
 */
@RestController
@RequestMapping("/api/admin/ai/materials/{materialId}")
public class AdminStructureController {

    public record SectionInput(
            @NotBlank @Size(max = 300) String title,
            @Min(1) @Max(3) int level,
            UUID parentId,
            @Min(1) Integer pageFrom,
            @Min(1) Integer pageTo,
            @NotNull DocumentSection.Review reviewStatus) {

        StructureService.SectionInput toService() {
            return new StructureService.SectionInput(title, level, parentId, pageFrom, pageTo, reviewStatus);
        }
    }

    public record NewSection(@Valid @NotNull SectionInput section, UUID afterSectionId) {
    }

    public record MergeInput(@NotNull UUID targetId, @NotNull @Size(min = 1, max = 100) List<UUID> sourceIds) {
    }

    public record RejectInput(@NotBlank @Size(min = 3, max = 1000) String note) {
    }

    private final StructureService structure;

    public AdminStructureController(StructureService structure) {
        this.structure = structure;
    }

    /** The structure of the current file version, or of {@code versionNo}. */
    @GetMapping("/structure")
    public StructureService.Structure get(@PathVariable UUID materialId,
            @RequestParam(required = false) Integer versionNo) {
        return structure.structure(materialId, versionNo);
    }

    /** One page of text as read, for checking a heading or the OCR. */
    @GetMapping("/versions/{versionNo}/pages/{pageNo}")
    public DocumentStore.PageText page(@PathVariable UUID materialId, @PathVariable int versionNo,
            @PathVariable int pageNo) {
        return structure.page(materialId, versionNo, pageNo);
    }

    @PutMapping("/sections/{sectionId}")
    public StructureService.Structure update(@PathVariable UUID materialId, @PathVariable UUID sectionId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @Valid @RequestBody SectionInput input) {
        return structure.update(CurrentUser.id(), materialId, sectionId, ifMatchVersion(ifMatch), input.toService());
    }

    @PostMapping("/sections")
    @ResponseStatus(HttpStatus.CREATED)
    public StructureService.Structure add(@PathVariable UUID materialId, @Valid @RequestBody NewSection input) {
        return structure.add(CurrentUser.id(), materialId, input.section().toService(), input.afterSectionId());
    }

    @PostMapping("/sections/merge")
    public StructureService.Structure merge(@PathVariable UUID materialId, @Valid @RequestBody MergeInput input) {
        return structure.merge(CurrentUser.id(), materialId, input.targetId(), input.sourceIds());
    }

    @PostMapping("/sections/approve-proposed")
    public StructureService.Structure approveProposed(@PathVariable UUID materialId) {
        return structure.approveAllProposed(CurrentUser.id(), materialId);
    }

    /** Reads the current file again; the structure found replaces the old one and the review starts over. */
    @PostMapping("/reprocess")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Job reprocess(@PathVariable UUID materialId) {
        return structure.reprocess(CurrentUser.id(), materialId);
    }

    /** Approves the material for question generation. 409 with {@code blockers} when it isn't ready. */
    @PostMapping("/approve")
    public Material approve(@PathVariable UUID materialId) {
        return structure.approve(CurrentUser.id(), materialId);
    }

    @PostMapping("/reject")
    public Material reject(@PathVariable UUID materialId, @Valid @RequestBody RejectInput input) {
        return structure.reject(CurrentUser.id(), materialId, input.note());
    }

    private static int ifMatchVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "If-Match header with the record version is required.");
        }
        String v = ifMatch.trim();
        if (v.startsWith("W/")) {
            v = v.substring(2);
        }
        try {
            return Integer.parseInt(v.replace("\"", ""));
        } catch (NumberFormatException e) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "If-Match must be the record version.");
        }
    }
}
