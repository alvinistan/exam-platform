package com.leenex.exam.knowledge.materials;

import com.leenex.exam.knowledge.jobs.AdminJobController.PageMeta;
import com.leenex.exam.platform.security.CurrentUser;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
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
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * The material library (contract tag Admin material library): upload, list, edit, new file versions, archive and
 * download. Uploads are multipart with two parts: {@code details} (JSON) and {@code file}.
 */
@RestController
@RequestMapping("/api/admin/ai/materials")
public class AdminMaterialController {

    private static final Set<Integer> PAGE_SIZES = Set.of(10, 25, 50, 100);

    public record MaterialInput(
            @NotNull UUID curriculumId,
            @NotBlank @Size(min = 2, max = 200) String title,
            @NotNull Material.Type type,
            @Size(max = 200) String author,
            @Size(max = 200) String publisher,
            @Size(max = 60) String edition,
            @Min(1900) @Max(2100) Integer publicationYear,
            @NotBlank @Size(min = 2, max = 500) String source,
            @NotBlank @Size(min = 2, max = 500) String licence,
            @Size(max = 2000) String notes) {

        MaterialStore.MaterialFields fields() {
            return new MaterialStore.MaterialFields(curriculumId, title, type, author, publisher, edition,
                    publicationYear, source, licence, notes);
        }
    }

    public record ArchiveInput(boolean archived) {
    }

    public record MaterialPage(List<Material> items, PageMeta page) {
    }

    private final MaterialService materials;

    public AdminMaterialController(MaterialService materials) {
        this.materials = materials;
    }

    @GetMapping
    public MaterialPage list(@RequestParam(required = false) UUID curriculumId,
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) List<Material.Type> type,
            @RequestParam(required = false) Material.Status status,
            @RequestParam(required = false) Material.Approval approval,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        if (page < 0 || page > 10_000 || !PAGE_SIZES.contains(size)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "page must be 0 or more; size one of 10, 25, 50, 100.");
        }
        if (q != null && q.length() > 100) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Search text is too long.");
        }
        String search = q == null || q.isBlank() ? null : q;
        MaterialService.MaterialPage result = materials.materials(
                new MaterialStore.MaterialFilter(curriculumId, categoryId, type, status, approval, search), page, size);
        return new MaterialPage(result.items(),
                new PageMeta(page, size, result.total(), (int) ((result.total() + size - 1) / size)));
    }

    @GetMapping("/{materialId}")
    public Material get(@PathVariable UUID materialId) {
        return materials.material(materialId);
    }

    /** Adds a material with its first file. Several files are uploaded one request each. */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Material create(@Valid @RequestPart("details") MaterialInput details,
            @RequestPart("file") MultipartFile file) {
        return materials.create(CurrentUser.id(), details.fields(), file);
    }

    /** Replaces the material's details (not its file); If-Match carries the version you edited. */
    @PutMapping("/{materialId}")
    public Material update(@PathVariable UUID materialId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @Valid @RequestBody MaterialInput details) {
        return materials.update(materialId, AdminCurriculumController.ifMatchVersion(ifMatch), details.fields());
    }

    /** Uploads a new file version, which becomes current. Earlier versions are kept. */
    @PostMapping(path = "/{materialId}/versions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Material addVersion(@PathVariable UUID materialId, @RequestPart("file") MultipartFile file) {
        return materials.addVersion(CurrentUser.id(), materialId, file);
    }

    @PostMapping("/{materialId}/archive")
    public Material archive(@PathVariable UUID materialId, @RequestBody ArchiveInput input) {
        return materials.setArchived(materialId, input.archived());
    }

    /** Downloads one version's file. Always as an attachment, so a browser never runs it as a page. */
    @GetMapping("/{materialId}/versions/{versionNo}/file")
    public ResponseEntity<InputStreamResource> download(@PathVariable UUID materialId, @PathVariable int versionNo) {
        MaterialService.FileDownload d = materials.file(materialId, versionNo);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(d.version().fileType().mediaType()))
                .contentLength(d.version().sizeBytes())
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(d.version().originalFilename(), StandardCharsets.UTF_8).build().toString())
                .body(new InputStreamResource(d.content()));
    }
}
