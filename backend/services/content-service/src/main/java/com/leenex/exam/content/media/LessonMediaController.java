package com.leenex.exam.content.media;

import com.leenex.exam.platform.security.CurrentUser;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Admin → Learning → media library, and the signed links that serve lesson media (Learning Phase 7). */
@RestController
public class LessonMediaController {

    private final LessonMediaService media;

    public LessonMediaController(LessonMediaService media) {
        this.media = media;
    }

    public record MediaInput(@Size(max = 500) String altText, @Size(max = 1000) String caption,
                             @Size(max = 500) String attribution, String rightsStatus,
                             @Size(max = 1000) String licenceNote, @Size(max = 50) List<String> knowledgeIds,
                             String reviewStatus, Integer version) {
    }

    @PostMapping(path = "/api/admin/lessons/categories/{categoryId}/media", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public LessonMediaService.Media upload(@PathVariable UUID categoryId, @RequestParam("file") MultipartFile file)
            throws IOException {
        if (file.getSize() > LessonMediaService.MAX_PDF_BYTES) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Files can be at most 10 MB (images 5 MB).");
        }
        return media.upload(categoryId, file.getBytes(), file.getOriginalFilename(), CurrentUser.id());
    }

    @GetMapping("/api/admin/lessons/categories/{categoryId}/media")
    public LessonMediaService.Page list(@PathVariable UUID categoryId, @RequestParam(required = false) String kind,
                                        @RequestParam(required = false) String q,
                                        @RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "24") int size) {
        return media.list(categoryId, kind, q, page, size);
    }

    @GetMapping("/api/admin/lessons/media/{key}")
    public LessonMediaService.Media get(@PathVariable String key) {
        return media.get(key);
    }

    @PutMapping("/api/admin/lessons/media/{key}")
    public LessonMediaService.Media update(@PathVariable String key, @Valid @RequestBody MediaInput in) {
        return media.update(key, new LessonMediaService.MediaInput(in.altText(), in.caption(), in.attribution(),
                in.rightsStatus(), in.licenceNote(), in.knowledgeIds(), in.reviewStatus(), in.version()),
                CurrentUser.id());
    }

    @DeleteMapping("/api/admin/lessons/media/{key}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String key) {
        media.delete(key, CurrentUser.id());
    }

    /** Signed media link (no sign-in: the signature is the permission). Any failure is a plain 404. */
    @GetMapping("/api/lessons/media/{key:[a-f0-9]{32}\\.(?:png|jpg|pdf)}")
    public ResponseEntity<byte[]> open(@PathVariable String key, @RequestParam(defaultValue = "0") long expires,
                                       @RequestParam(required = false) String sig) {
        return media.open(key, expires, sig)
                .map(f -> {
                    boolean pdf = "application/pdf".equals(f.contentType());
                    String disposition = pdf
                            ? "attachment; filename=\"download.pdf\"; filename*=UTF-8''"
                              + URLEncoder.encode(f.fileName() == null ? "download.pdf" : f.fileName(),
                                StandardCharsets.UTF_8).replace("+", "%20")
                            : "inline";
                    return ResponseEntity.ok()
                            .contentType(MediaType.parseMediaType(f.contentType()))
                            .cacheControl(CacheControl.maxAge(Duration.ofMinutes(10)).cachePrivate())
                            .header("X-Content-Type-Options", "nosniff")
                            .header("Content-Disposition", disposition)
                            .header("Content-Security-Policy", "default-src 'none'; sandbox")
                            .body(f.bytes());
                })
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "File not found or link expired."));
    }
}
