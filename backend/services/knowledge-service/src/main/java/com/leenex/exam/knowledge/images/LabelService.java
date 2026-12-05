package com.leenex.exam.knowledge.images;

import com.leenex.exam.knowledge.bank.CatalogClient;
import com.leenex.exam.knowledge.bank.SendService;
import com.leenex.exam.knowledge.materials.Material;
import com.leenex.exam.knowledge.materials.MaterialService;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Labelling images and making questions from the labels (AI extension Phase 12). */
@Service
public class LabelService {

    /** Above this, the picture for a question is sent as JPEG (the question bank takes at most 2 MB). */
    static final int PNG_LIMIT = 1_800_000;

    public record RevisionSummary(int revisionNo, int markerCount, int namedCount, String note, UUID createdBy,
                                  Instant createdAt) {
    }

    /**
     * An image's labels: the newest revision's markers ({@code revision} 0 and no markers before the first save),
     * which revision is approved, and the history. {@code version} goes in If-Match when saving (0 before the first
     * save). {@code questionBlocker}: why the newest labels can't make questions yet, or null.
     */
    public record Labels(UUID materialId, String title, int versionNo, int width, int height, UUID annotationId,
                         int version, int revision, List<ImageLabels.Marker> markers, String altText,
                         Integer approvedRevision, UUID approvedBy, Instant approvedAt, String questionBlocker,
                         List<RevisionSummary> revisions) {
    }

    public record Skipped(String letter, String kind, String reason) {
    }

    /** {@code sent}: new in the question bank; {@code already}: sent before (nothing made twice). */
    public record SendResult(int sent, int already, List<Skipped> skipped, String stoppedBecause) {
    }

    private record Picture(Material material, BufferedImage image) {
    }

    private record CurriculumInfo(String label, UUID categoryId) {
    }

    private final LabelStore store;
    private final MaterialService materials;
    private final CatalogClient catalog;
    private final JdbcClient jdbc;

    public LabelService(LabelStore store, MaterialService materials, CatalogClient catalog, JdbcClient jdbc) {
        this.store = store;
        this.materials = materials;
        this.catalog = catalog;
        this.jdbc = jdbc;
    }

    private Material image(UUID materialId) {
        Material m = materials.material(materialId);
        if (m.type() != Material.Type.IMAGE) {
            throw new ApiException(ProblemCode.CONFLICT, "Only images from the image library can be labelled.");
        }
        return m;
    }

    private Picture picture(UUID materialId) {
        Material m = image(materialId);
        try (InputStream in = materials.file(materialId, m.currentVersionNo()).content()) {
            return new Picture(m, LabelPicture.read(in.readAllBytes()));
        } catch (IOException e) {
            throw new ApiException(ProblemCode.NOT_FOUND, "The image file is missing from storage.");
        }
    }

    public Labels labels(UUID materialId) {
        Picture p = picture(materialId);
        Material m = p.material();
        var set = store.find(materialId, m.currentVersionNo());
        if (set.isEmpty()) {
            return new Labels(m.id(), m.title(), m.currentVersionNo(), p.image().getWidth(), p.image().getHeight(), null, 0,
                    0, List.of(), defaultAlt(m), null, null, null, ImageLabels.questionBlocker(List.of()), List.of());
        }
        LabelStore.LabelSet s = set.get();
        List<LabelStore.Revision> history = store.revisions(s.id());
        LabelStore.Revision latest = history.getFirst();
        return new Labels(m.id(), m.title(), m.currentVersionNo(), p.image().getWidth(), p.image().getHeight(), s.id(),
                s.version(), latest.revisionNo(), latest.markers(), latest.altText(), s.approvedRevision(), s.approvedBy(),
                s.approvedAt(), ImageLabels.questionBlocker(latest.markers()),
                history.stream().map(r -> new RevisionSummary(r.revisionNo(), r.markers().size(),
                        (int) r.markers().stream().filter(ImageLabels.Marker::named).count(), r.note(), r.createdBy(),
                        r.createdAt())).toList());
    }

    private static String defaultAlt(Material m) {
        return "Diagram: " + m.title() + ", with parts labelled by letters";
    }

    @Transactional
    public Labels save(UUID materialId, int expectedVersion, List<ImageLabels.Marker> markers, String altText, String note,
                       UUID by) {
        Material m = image(materialId);
        List<ImageLabels.Marker> clean = markers.stream()
                .map(x -> new ImageLabels.Marker(x.letter() == null ? null : x.letter().strip(), x.x(), x.y(),
                        x.text() == null || x.text().isBlank() ? null : x.text().strip()))
                .toList();
        List<String> problems = ImageLabels.problems(clean);
        if (!problems.isEmpty()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, problems.getFirst());
        }
        String alt = altText == null || altText.isBlank() ? defaultAlt(m) : altText.strip();
        String altProblem = ImageLabels.altProblem(alt, clean);
        if (altProblem != null) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, altProblem);
        }
        String n = note == null || note.isBlank() ? null : note.strip();
        if (!store.save(materialId, m.currentVersionNo(), expectedVersion, clean, alt, n, by)) {
            throw new ApiException(ProblemCode.CONFLICT, "Someone else saved labels since you opened them. Reload and try again.");
        }
        return labels(materialId);
    }

    @Transactional
    public Labels approve(UUID materialId, int revision, int expectedVersion, UUID by) {
        Material m = image(materialId);
        LabelStore.LabelSet s = store.find(materialId, m.currentVersionNo())
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Save labels first."));
        LabelStore.Revision r = store.revision(s.id(), revision)
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Revision not found."));
        String blocker = ImageLabels.questionBlocker(r.markers());
        if (blocker != null) {
            throw new ApiException(ProblemCode.CONFLICT, blocker);
        }
        if (!store.approve(s.id(), revision, expectedVersion, by)) {
            throw new ApiException(ProblemCode.CONFLICT, "Someone else changed these labels since you opened them. Reload and try again.");
        }
        return labels(materialId);
    }

    private LabelStore.Revision revision(UUID materialId, int revisionNo, Material m) {
        LabelStore.LabelSet s = store.find(materialId, m.currentVersionNo())
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "This image has no labels yet."));
        return store.revision(s.id(), revisionNo)
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Revision not found."));
    }

    /** The picture with letters (and, if asked, names) drawn on, as PNG. */
    public byte[] picture(UUID materialId, int revisionNo, boolean withNames) {
        Picture p = picture(materialId);
        return LabelPicture.draw(p.image(), revision(materialId, revisionNo, p.material()).markers(), withNames);
    }

    public List<ImageLabels.LabelQuestion> questions(UUID materialId, int revisionNo) {
        Material m = image(materialId);
        LabelStore.LabelSet s = store.find(materialId, m.currentVersionNo())
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "This image has no labels yet."));
        LabelStore.Revision r = store.revision(s.id(), revisionNo)
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Revision not found."));
        return ImageLabels.questions(s.id(), revisionNo, r.markers());
    }

    /**
     * Sends the questions of the approved revision to one exam topic in the Main or Free Public bank, as drafts a person
     * reviews before an administrator publishes them. {@code kinds} empty or null: both kinds.
     */
    public SendResult send(UUID materialId, int revisionNo, UUID topicId, String bank, List<ImageLabels.Kind> kinds,
                           UUID by) {
        if (!catalog.configured()) {
            throw new ApiException(ProblemCode.CONFLICT,
                    "Sending to the question bank isn't set up on this server (KNOWLEDGE_SERVICE_CLIENT_SECRET).");
        }
        Picture p = picture(materialId);
        Material m = p.material();
        LabelStore.LabelSet s = store.find(materialId, m.currentVersionNo())
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "This image has no labels yet."));
        if (s.approvedRevision() == null || s.approvedRevision() != revisionNo) {
            throw new ApiException(ProblemCode.CONFLICT, "Only the approved labels can be sent. Approve this revision first.");
        }
        LabelStore.Revision r = store.revision(s.id(), revisionNo).orElseThrow();
        List<ImageLabels.LabelQuestion> all = ImageLabels.questions(s.id(), revisionNo, r.markers());
        List<ImageLabels.LabelQuestion> chosen = kinds == null || kinds.isEmpty() ? all
                : all.stream().filter(q -> kinds.contains(q.kind())).toList();
        CurriculumInfo cur = jdbc.sql("""
                        SELECT board || ' · ' || level || ' · ' || subject || coalesce(' (' || subject_code || ')', '') AS label,
                               category_id FROM curriculum WHERE id = :id""")
                .param("id", m.curriculumId())
                .query((rs, i) -> new CurriculumInfo(rs.getString("label"), rs.getObject("category_id", UUID.class)))
                .single();
        SendService.Image image = new SendService.Image(Base64.getEncoder().encodeToString(
                forQuestion(LabelPicture.draw(p.image(), r.markers(), false))), r.altText(), s.id(), revisionNo);
        int sent = 0;
        int already = 0;
        List<Skipped> skipped = new ArrayList<>();
        String stopped = null;
        for (ImageLabels.LabelQuestion q : chosen) {
            SendService.Draft d = new SendService.Draft(q.id(), s.id(), cur.categoryId(), bank, topicId, by, q.question(),
                    q.options(), q.correct(), q.explanation(), q.keyPoints(), q.difficulty(), null, m.title(), cur.label(),
                    List.of(new SendService.Source(m.title(), 1, 1)), "Labels by an administrator",
                    ImageLabels.PROMPT_VERSION, null, null, null, List.of(), null, null, false, "ADMIN",
                    "The answer is the administrator's label " + q.letter() + " on the approved labels (revision "
                            + revisionNo + ").", image);
            try {
                if (catalog.send(d).created()) {
                    sent++;
                } else {
                    already++;
                }
            } catch (CatalogClient.Refused e) {
                if (sent + already == 0) {
                    throw new ApiException(ProblemCode.VALIDATION_FAILED, e.getMessage());
                }
                skipped.add(new Skipped(q.letter(), q.kind().name(), e.getMessage()));
            } catch (CatalogClient.Unavailable e) {
                if (sent + already == 0) {
                    throw new ApiException(ProblemCode.SERVICE_UNAVAILABLE, e.getMessage());
                }
                stopped = e.getMessage();
                break;
            }
        }
        return new SendResult(sent, already, skipped, stopped);
    }

    /** PNG, or JPEG when the PNG is too big for the question bank. */
    static byte[] forQuestion(byte[] png) {
        if (png.length <= PNG_LIMIT) {
            return png;
        }
        try {
            BufferedImage image = ImageIO.read(new java.io.ByteArrayInputStream(png));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "jpg", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

}
