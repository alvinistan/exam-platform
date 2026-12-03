package com.leenex.exam.catalog.delivery;

import com.leenex.exam.catalog.delivery.DeliveryRepository.Content;
import com.leenex.exam.catalog.delivery.InternalDeliveryController.Delivered;
import com.leenex.exam.catalog.delivery.InternalDeliveryController.DeliveredOption;
import com.leenex.exam.catalog.delivery.InternalDeliveryController.Pool;
import com.leenex.exam.catalog.delivery.InternalDeliveryController.PoolTopic;
import com.leenex.exam.catalog.delivery.InternalDeliveryController.VersionsInput;
import com.leenex.exam.catalog.exam.ExamRepository;
import com.leenex.exam.catalog.exam.ExamRow;
import com.leenex.exam.catalog.exam.ModeRepository;
import com.leenex.exam.catalog.exam.ModeSettings;
import com.leenex.exam.catalog.media.MediaService;
import com.leenex.exam.catalog.question.Bank;
import com.leenex.exam.catalog.support.Requests;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import jakarta.validation.Valid;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Question delivery for guest exams (AI extension Phase 10), for assessment-service only. Same shapes as
 * {@link InternalDeliveryController}, but:
 *
 * <ul>
 *   <li>only for published exams an administrator opened to guests (others answer 404);</li>
 *   <li>questions come from the Free Public bank only, read as {@code catalog_trial_reader}, which the database
 *       refuses access to the Main bank (ADR-009, ADR-020).</li>
 * </ul>
 */
@RestController
@PreAuthorize("hasAuthority('SCOPE_catalog.internal')")
public class InternalGuestDeliveryController {

    private final ExamRepository exams;
    private final ModeRepository modes;
    private final DeliveryRepository delivery;
    private final MediaService media;

    public InternalGuestDeliveryController(ExamRepository exams, ModeRepository modes, DeliveryRepository delivery,
                                           MediaService media) {
        this.exams = exams;
        this.modes = modes;
        this.delivery = delivery;
        this.media = media;
    }

    @GetMapping("/internal/guest/exams/{examId}/question-pool")
    @Transactional(readOnly = true)
    public Pool pool(@PathVariable UUID examId, @RequestParam(required = false) List<UUID> topicIds) {
        ExamRow exam = exams.findById(examId).filter(e -> e.published() && e.guestAccess())
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "This exam isn't open to guests."));
        List<PoolTopic> topics = exams.activeTree(examId).stream()
                .map(t -> new PoolTopic(t.topicId(), t.topicTitle(), t.subjectId(), t.subjectTitle())).toList();
        Set<UUID> wanted = new LinkedHashSet<>();
        for (PoolTopic t : topics) {
            if (topicIds == null || topicIds.isEmpty() || topicIds.contains(t.id())) {
                wanted.add(t.id());
            }
        }
        List<ModeSettings> settings = modes.forExam(examId);
        delivery.asTrialReader();
        return new Pool(exam.id(), exam.title(), exam.slug(), exam.status(), settings, topics,
                delivery.pool(wanted, Bank.TRIAL));
    }

    @PostMapping("/internal/guest/question-versions")
    @Transactional(readOnly = true)
    public List<Delivered> versions(@Valid @RequestBody VersionsInput input) {
        List<UUID> ids = List.copyOf(new LinkedHashSet<>(input.versionIds()));
        delivery.asTrialReader();
        List<Content> found = delivery.content(ids, Bank.TRIAL);
        if (found.size() != ids.size()) {
            throw Requests.invalid("versionIds", "every version must exist in the Free Public bank and be published");
        }
        return found.stream().map(c -> new Delivered(c.versionId(), c.questionId(), c.stemHtml(),
                media.signedUrl(c.stemMediaKey()), c.stemMediaAlt(),
                c.options().stream().map(o -> new DeliveredOption(o.label(), o.bodyHtml(), media.signedUrl(o.mediaKey()),
                        o.mediaAlt())).toList(),
                c.explanationHtml(), c.keyPoints(), c.definitions())).toList();
    }
}
