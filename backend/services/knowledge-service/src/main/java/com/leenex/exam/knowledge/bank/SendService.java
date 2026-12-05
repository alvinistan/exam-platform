package com.leenex.exam.knowledge.bank;

import com.leenex.exam.knowledge.generation.GenerationService;
import com.leenex.exam.knowledge.generation.GenerationStore;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Sends AI drafts that are ready (see {@link GenerationStore.Question#sendBlocker()}) to the question bank, as drafts
 * in the topic and bank the administrator chose. catalog-service keeps where each came from, and a person must
 * review it there before it can be published. Each draft is sent once; a draft sent before is never sent again.
 */
@Service
public class SendService {

    public record Skipped(UUID questionId, int position, String reason) {
    }

    public record Result(int sent, List<Skipped> skipped, String stoppedBecause, GenerationService.Detail detail) {
    }

    /** What catalog-service's /internal/ai-drafts expects. */
    public record Draft(UUID generatedQuestionId, UUID requestId, UUID categoryId, String bank, UUID topicId, UUID sentBy,
                 String question, List<String> options, String correct, String explanation, List<String> keyPoints,
                 String difficulty, Integer estSeconds, String topicName, String curriculum, List<Source> evidence,
                 String writerModel, String writerPrompt, String checkerModel, String checkerPrompt, String checkStatus,
                 List<String> checkReasons, String checkerAnswer, String checkerQuote, boolean quoteFound,
                 String answerSource, String answerNote, Image image) {

        Draft(UUID generatedQuestionId, UUID requestId, UUID categoryId, String bank, UUID topicId, UUID sentBy,
              String question, List<String> options, String correct, String explanation, List<String> keyPoints,
              String difficulty, Integer estSeconds, String topicName, String curriculum, List<Source> evidence,
              String writerModel, String writerPrompt, String checkerModel, String checkerPrompt, String checkStatus,
              List<String> checkReasons, String checkerAnswer, String checkerQuote, boolean quoteFound,
              String answerSource, String answerNote) {
            this(generatedQuestionId, requestId, categoryId, bank, topicId, sentBy, question, options, correct, explanation,
                    keyPoints, difficulty, estSeconds, topicName, curriculum, evidence, writerModel, writerPrompt,
                    checkerModel, checkerPrompt, checkStatus, checkReasons, checkerAnswer, checkerQuote, quoteFound,
                    answerSource, answerNote, null);
        }
    }

    /**
     * A picture sent with a question, base64 PNG or JPEG: a labelled diagram (Phase 12; {@code annotationId} and
     * {@code revision}, letters only) or a book's figure (book autopilot; {@code figureId}).
     */
    public record Image(String base64, String alt, UUID annotationId, Integer revision, UUID figureId) {

        public Image(String base64, String alt, UUID annotationId, int revision) {
            this(base64, alt, annotationId, Integer.valueOf(revision), null);
        }
    }

    public record Source(String title, int pageFrom, int pageTo) {
    }

    private record CurriculumInfo(String label, UUID categoryId) {
    }

    /** The book figure of a picture question, as the question's picture; null for other questions. */
    private Image figure(GenerationStore.Question q, GenerationStore.Request r) {
        if (q.figureId() == null) {
            return null;
        }
        record Figure(String key, String label, String book) {
        }
        Figure f = jdbc.sql("""
                        SELECT f.storage_key, f.label, m.title FROM document_figure f
                          JOIN material_version v ON v.id = f.version_id JOIN material m ON m.id = v.material_id
                         WHERE f.id = :id""")
                .param("id", q.figureId())
                .query((rs, i) -> new Figure(rs.getString("storage_key"), rs.getString("label"), rs.getString("title")))
                .optional().orElseThrow(() -> new ApiException(ProblemCode.CONFLICT, "The figure of this question is gone."));
        try (java.io.InputStream in = storage.open(f.key())
                .orElseThrow(() -> new ApiException(ProblemCode.CONFLICT, "The figure's picture is missing."))) {
            // the description names the figure, never its caption: the caption is the answer
            String alt = ("Figure " + f.label() + " from " + f.book());
            return new Image(java.util.Base64.getEncoder().encodeToString(in.readAllBytes()),
                    alt.length() > 300 ? alt.substring(0, 300) : alt, null, null, q.figureId());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private final GenerationStore store;
    private final GenerationService generation;
    private final CatalogClient catalog;
    private final JdbcClient jdbc;

    private final com.leenex.exam.knowledge.materials.DocumentStorage storage;

    public SendService(GenerationStore store, GenerationService generation, CatalogClient catalog, JdbcClient jdbc,
            com.leenex.exam.knowledge.materials.DocumentStorage storage) {
        this.storage = storage;
        this.store = store;
        this.generation = generation;
        this.catalog = catalog;
        this.jdbc = jdbc;
    }

    /**
     * @param questionIds the drafts to send; null for every ready draft of the request
     * @param bank MAIN or TRIAL (the Free Public bank)
     */
    public Result send(UUID requestId, List<UUID> questionIds, UUID topicId, String bank, UUID by) {
        if (!catalog.configured()) {
            throw new ApiException(ProblemCode.CONFLICT,
                    "Sending to the question bank isn't set up on this server (KNOWLEDGE_SERVICE_CLIENT_SECRET).");
        }
        GenerationStore.Request r = store.request(requestId)
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Request not found."));
        if (r.status() == GenerationStore.Status.QUEUED || r.status() == GenerationStore.Status.RUNNING) {
            throw new ApiException(ProblemCode.CONFLICT, "Wait until the writing has finished.");
        }
        CurriculumInfo cur = jdbc.sql("""
                        SELECT board || ' · ' || level || ' · ' || subject || coalesce(' (' || subject_code || ')', '') AS label,
                               category_id FROM curriculum WHERE id = :id""")
                .param("id", r.curriculumId())
                .query((rs, i) -> new CurriculumInfo(rs.getString("label"), rs.getObject("category_id", UUID.class)))
                .single();
        List<GenerationStore.Question> all = store.questions(requestId);
        List<GenerationStore.Question> chosen = questionIds == null ? all
                : all.stream().filter(q -> questionIds.contains(q.id())).toList();
        if (questionIds != null && chosen.size() != questionIds.size()) {
            throw new ApiException(ProblemCode.NOT_FOUND, "A chosen question isn't in this request.");
        }
        List<Skipped> skipped = new ArrayList<>();
        int sent = 0;
        String stopped = null;
        for (GenerationStore.Question q : chosen) {
            String blocker = q.sendBlocker();
            if (blocker != null) {
                if (questionIds != null || !"SENT".equals(q.status()) && !"REJECTED".equals(q.status())) {
                    skipped.add(new Skipped(q.id(), q.position(), blocker));
                }
                continue;
            }
            GenerationStore.Check c = q.check();
            Draft d = new Draft(q.id(), requestId, cur.categoryId(), bank, topicId, by, q.question(), q.options(),
                    q.correct(), q.explanation(), q.keyPoints(), q.difficulty(), null, r.topic(), cur.label(),
                    q.evidence().stream().map(e -> new Source(e.title(), e.pageFrom(), e.pageTo())).toList(),
                    r.modelName() == null ? "unknown" : r.modelName(), r.promptVersion() == null ? "unknown" : r.promptVersion(),
                    c.modelName(), c.promptVersion(), c.status(), c.reasons().stream().limit(10).toList(), c.checkerAnswer(),
                    c.quote(), c.quoteFound(), q.answerSource(), q.answerNote(), figure(q, r));
            CatalogClient.Received got;
            try {
                got = catalog.send(d);
            } catch (CatalogClient.Refused e) {
                if (sent == 0) {
                    throw new ApiException(ProblemCode.VALIDATION_FAILED, e.getMessage());
                }
                stopped = e.getMessage();
                break;
            } catch (CatalogClient.Unavailable e) {
                if (sent == 0) {
                    throw new ApiException(ProblemCode.SERVICE_UNAVAILABLE, e.getMessage());
                }
                stopped = e.getMessage();
                break;
            }
            // catalog keeps one question per draft, so a retry after a lost answer is safe
            store.sent(q.id(), got.questionId(), got.bank(), by);
            sent++;
        }
        return new Result(sent, skipped, stopped, generation.detail(requestId));
    }
}
