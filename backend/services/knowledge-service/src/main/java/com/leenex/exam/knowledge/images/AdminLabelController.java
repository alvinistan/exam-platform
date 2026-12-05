package com.leenex.exam.knowledge.images;

import com.leenex.exam.knowledge.generation.AdminGenerationController;
import com.leenex.exam.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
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
import org.springframework.web.bind.annotation.RestController;

/** Labelling images and making questions from the labels (Phase 12). Administrators only (/api/admin/**). */
@RestController
@RequestMapping("/api/admin/ai/images/{materialId}/labels")
public class AdminLabelController {

    public record MarkerInput(@NotNull @Pattern(regexp = "[A-Z]") String letter,
                              @NotNull @DecimalMin("0") @DecimalMax("1") Double x,
                              @NotNull @DecimalMin("0") @DecimalMax("1") Double y,
                              @Size(max = ImageLabels.MAX_TEXT) String text) {
    }

    public record SaveInput(@NotNull @Size(max = 26) List<@Valid @NotNull MarkerInput> markers,
                            @Size(max = 300) String altText, @Size(max = 1000) String note) {
    }

    public record ApproveInput(@Min(1) int revision) {
    }

    public record SendInput(@NotNull UUID topicId, @NotNull @Pattern(regexp = "MAIN|TRIAL") String bank,
                            List<ImageLabels.@NotNull Kind> kinds) {
    }

    private final LabelService labels;

    public AdminLabelController(LabelService labels) {
        this.labels = labels;
    }

    @GetMapping
    public LabelService.Labels get(@PathVariable UUID materialId) {
        return labels.labels(materialId);
    }

    /** Saves a new revision. If-Match carries the version you edited ("0" before the first save). */
    @PutMapping
    public LabelService.Labels save(@PathVariable UUID materialId,
                                    @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                    @Valid @RequestBody SaveInput in) {
        return labels.save(materialId, AdminGenerationController.ifMatchVersion(ifMatch),
                in.markers().stream().map(m -> new ImageLabels.Marker(m.letter(), m.x(), m.y(), m.text())).toList(),
                in.altText(), in.note(), CurrentUser.id());
    }

    @PostMapping("/approve")
    public LabelService.Labels approve(@PathVariable UUID materialId,
                                       @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                       @Valid @RequestBody ApproveInput in) {
        return labels.approve(materialId, in.revision(), AdminGenerationController.ifMatchVersion(ifMatch), CurrentUser.id());
    }

    /** The picture with letters drawn on; {@code names=true} adds the names (for checking, never for questions). */
    @GetMapping(value = "/{revision}/picture.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> picture(@PathVariable UUID materialId, @PathVariable int revision,
                                          @RequestParam(defaultValue = "false") boolean names) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG)
                .body(labels.picture(materialId, revision, names));
    }

    @GetMapping("/{revision}/questions")
    public List<ImageLabels.LabelQuestion> questions(@PathVariable UUID materialId, @PathVariable int revision) {
        return labels.questions(materialId, revision);
    }

    @PostMapping("/{revision}/send")
    public LabelService.SendResult send(@PathVariable UUID materialId, @PathVariable int revision,
                                        @Valid @RequestBody SendInput in) {
        return labels.send(materialId, revision, in.topicId(), in.bank(), in.kinds(), CurrentUser.id());
    }
}
