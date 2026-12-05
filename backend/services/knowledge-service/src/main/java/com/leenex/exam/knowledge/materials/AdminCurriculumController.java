package com.leenex.exam.knowledge.materials;

import com.leenex.exam.platform.security.CurrentUser;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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

/** Curricula: board + level + subject, under which materials are filed (contract tag Admin material library). */
@RestController
@RequestMapping("/api/admin/ai/curricula")
public class AdminCurriculumController {

    public record CurriculumInput(
            @NotBlank @Size(min = 2, max = 120) String board,
            @NotBlank @Size(max = 120) String level,
            @NotBlank @Size(min = 2, max = 120) String subject,
            @Size(max = 40) String subjectCode,
            UUID categoryId) {

        MaterialService.CurriculumFields fields() {
            return new MaterialService.CurriculumFields(board, level, subject, subjectCode, categoryId);
        }
    }

    public record ArchiveInput(boolean archived) {
    }

    private final MaterialService materials;

    public AdminCurriculumController(MaterialService materials) {
        this.materials = materials;
    }

    @GetMapping
    public List<Curriculum> list(@RequestParam(defaultValue = "false") boolean includeArchived,
            @RequestParam(required = false) UUID categoryId) {
        return materials.curricula(includeArchived, categoryId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Curriculum create(@Valid @RequestBody CurriculumInput input) {
        return materials.createCurriculum(CurrentUser.id(), input.fields());
    }

    /** Replaces the curriculum's fields; If-Match carries the version you edited. */
    @PutMapping("/{curriculumId}")
    public Curriculum update(@PathVariable UUID curriculumId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @Valid @RequestBody CurriculumInput input) {
        return materials.updateCurriculum(curriculumId, ifMatchVersion(ifMatch), input.fields());
    }

    @PostMapping("/{curriculumId}/archive")
    public Curriculum archive(@PathVariable UUID curriculumId, @RequestBody ArchiveInput input) {
        return materials.setCurriculumArchived(curriculumId, input.archived());
    }

    /** Accepts {@code "3"}, {@code 3} or {@code W/"3"}, as browsers and tools send ETags differently. */
    static int ifMatchVersion(String ifMatch) {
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
