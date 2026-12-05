package com.leenex.exam.knowledge.packages;

import com.leenex.exam.platform.security.CurrentUser;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.io.IOException;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Admin → Learning → a category → Knowledge packages (ADMIN only, by the /api/admin/** rule; ADR-022). */
@RestController
public class AdminPackageController {

    private static final String CODE = "^[a-z0-9]+(-[a-z0-9]+)*$";

    private final PackageService packages;
    private final ContentAdmin content;

    public AdminPackageController(PackageService packages, ContentAdmin content) {
        this.packages = packages;
        this.content = content;
    }

    public record TreeImportInput(UUID parentNodeId) {
    }

    @GetMapping("/api/admin/ai/packages")
    public List<PackageService.Summary> list(@RequestParam UUID categoryId) {
        return packages.list(categoryId);
    }

    /**
     * Checks and imports a package zip. 201 when imported; 200 when exactly this version was imported before (nothing
     * changes); 400 with the check report when a check fails (nothing is stored).
     */
    @PostMapping(path = "/api/admin/ai/packages", consumes = "multipart/form-data")
    public ResponseEntity<PackageService.Imported> upload(@RequestPart("file") MultipartFile file,
                                                          @RequestParam UUID categoryId, @RequestParam String code,
                                                          @RequestParam String name) throws IOException {
        if (code == null || !code.matches(CODE) || code.length() > 60) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED,
                    "Give the package a short code of lower-case letters, digits and hyphens, for example cambridge-biology-9700.");
        }
        if (name == null || name.isBlank() || name.length() > 200) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Give the package a name of at most 200 characters.");
        }
        if (file.isEmpty()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Choose the package's zip file.");
        }
        if (file.getSize() > PackageService.MAX_UPLOAD) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "A package may be at most 50 MB.");
        }
        PackageService.Imported imported = packages.importPackage(categoryId, code, name, file.getBytes(), CurrentUser.id());
        if (!imported.created()) {
            return ResponseEntity.ok(imported);
        }
        return ResponseEntity.created(URI.create("/api/admin/ai/packages/" + imported.summary().id())).body(imported);
    }

    @GetMapping("/api/admin/ai/packages/{packageId}")
    public PackageService.Detail detail(@PathVariable UUID packageId) {
        return packages.detail(packageId);
    }

    @GetMapping("/api/admin/ai/packages/{packageId}/subtopics/{subtopicId}/knowledge")
    public List<PackageService.UnitView> units(@PathVariable UUID packageId, @PathVariable String subtopicId) {
        return packages.units(packageId, subtopicId);
    }

    @PostMapping("/api/admin/ai/packages/{packageId}/activate")
    public PackageService.Summary activate(@PathVariable UUID packageId) {
        return packages.activate(packageId, CurrentUser.id());
    }

    /**
     * Creates the package's chapters and subtopics in the category's lesson tree (content-service), as the signed-in
     * admin. Safe to repeat: items are matched by their canonical id and only retitled.
     */
    @PostMapping("/api/admin/ai/packages/{packageId}/tree-import")
    public ContentAdmin.TreeImported treeImport(@PathVariable UUID packageId, @RequestBody TreeImportInput in,
                                                @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        PackageService.Summary s = packages.summary(packageId);
        return content.importTree(authorization, s.categoryId(), in.parentNodeId(), packages.treeItems(packageId));
    }

    /** A record of the category's active package; records of other categories are never found here. */
    @GetMapping("/api/admin/ai/categories/{categoryId}/knowledge/{knowledgeId}")
    public PackageService.RecordView record(@PathVariable UUID categoryId, @PathVariable String knowledgeId) {
        return packages.record(categoryId, knowledgeId);
    }
}
