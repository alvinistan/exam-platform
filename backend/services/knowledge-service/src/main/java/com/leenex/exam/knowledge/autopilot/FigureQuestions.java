package com.leenex.exam.knowledge.autopilot;

import com.leenex.exam.knowledge.generation.Checks;
import com.leenex.exam.knowledge.generation.GenerationStore;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Picture questions from a book's own figures, without AI: "Which description matches Figure 4.7?" with the figure
 * shown, the first sentence of its caption as the answer, and the first sentences of other figures' captions from the
 * same chapter as the other options. The answer is the book's; the second model still checks it against the page, and a
 * person reviews it with the picture. The figure's label is in the question, so two figures never repeat a question.
 */
@Component
public class FigureQuestions {

    static final int OPTIONS = 4;
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+(?=[A-Z(])");
    private static final Pattern LEADING_LABEL = Pattern.compile("^\\(?[a-z]\\)\\s*", Pattern.CASE_INSENSITIVE);

    public record Figure(UUID id, int pageNo, String label, String caption) {
    }

    private record Chunk(UUID id, UUID materialId, String title, int pageFrom, int pageTo) {
    }

    private final JdbcClient jdbc;
    private final GenerationStore store;
    private final TransactionTemplate tx;

    public FigureQuestions(JdbcClient jdbc, GenerationStore store, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.store = store;
        this.tx = tx;
    }

    /**
     * Makes up to {@code count} picture questions for one autopilot topic, from figures on its section's pages, in a
     * finished writing request of mode FIGURES. Null when the topic has no usable figure.
     */
    public UUID make(AutopilotStore.Run run, AutopilotStore.Topic topic, int count, UUID by) {
        record Pages(int from, int to, UUID parentId) {
        }
        Pages pages = jdbc.sql("SELECT page_from, coalesce(page_to, page_from) AS page_to, parent_id FROM document_section WHERE id = :s")
                .param("s", topic.sectionId())
                .query((rs, i) -> new Pages(rs.getInt("page_from"), rs.getInt("page_to"), rs.getObject("parent_id", UUID.class)))
                .optional().orElse(null);
        if (pages == null || topic.nodeId() == null) {
            return null;
        }
        List<Figure> here = figures(run.versionId(), pages.from(), pages.to());
        if (here.isEmpty()) {
            return null;
        }
        // other options: figures of the same chapter first, then the rest of the book
        Pages chapter = pages.parentId() == null ? pages : jdbc.sql(
                        "SELECT page_from, coalesce(page_to, page_from) AS page_to, parent_id FROM document_section WHERE id = :s")
                .param("s", pages.parentId())
                .query((rs, i) -> new Pages(rs.getInt("page_from"), rs.getInt("page_to"), null)).optional().orElse(pages);
        List<Figure> pool = new ArrayList<>(figures(run.versionId(), chapter.from(), chapter.to()));
        for (Figure f : figures(run.versionId(), 1, Integer.MAX_VALUE)) {
            if (pool.size() >= 40) {
                break;
            }
            if (pool.stream().noneMatch(p -> p.id().equals(f.id()))) {
                pool.add(f);
            }
        }
        List<GenerationStore.NewQuestion> questions = new ArrayList<>();
        for (Figure f : here) {
            if (questions.size() >= count) {
                break;
            }
            Chunk chunk = chunk(run.versionId(), f);
            if (chunk == null) {
                continue; // the page isn't indexed (left out when reading), so nothing could check the answer
            }
            GenerationStore.NewQuestion q = question(f, pool, run.materialId(), chunk);
            if (q != null) {
                questions.add(q);
            }
        }
        if (questions.isEmpty()) {
            return null;
        }
        String subject = jdbc.sql("SELECT subject FROM curriculum WHERE id = :c").param("c", run.curriculumId())
                .query(String.class).single();
        return tx.execute(t -> {
            UUID id = store.create(new GenerationStore.NewRequest(run.curriculumId(), topic.nodeId(),
                    GenerationStore.Mode.FIGURES, null, questions.size(), "MEDIUM", subject, topic.moduleTitle(),
                    topic.topicTitle(), null, new GenerationStore.Target(run.examId(), run.examTitle(), topic.topicId(),
                            topic.topicTitle(), "OTHER")), by);
            int dropped = 0;
            for (GenerationStore.NewQuestion q : questions) {
                if (!store.add(id, run.curriculumId(), q)) {
                    dropped++;
                }
            }
            store.finish(id, GenerationStore.Status.COMPLETED, dropped,
                    List.of("Made from the book's figures and captions, without AI."), null);
            return id;
        });
    }

    /** The question for one figure, or null when there aren't enough different captions to choose from. */
    static GenerationStore.NewQuestion question(Figure f, List<Figure> pool, UUID materialId, Chunk chunk) {
        String answer = firstSentence(f.caption());
        if (answer == null) {
            return null;
        }
        List<String> others = new ArrayList<>();
        pool.stream().filter(p -> !p.id().equals(f.id()))
                .sorted(Comparator.comparingInt(p -> Math.abs(p.pageNo() - f.pageNo())))
                .map(p -> firstSentence(p.caption()))
                .filter(s -> s != null && !similar(s, answer) && others.stream().noneMatch(o -> similar(o, s)))
                .limit(OPTIONS - 1)
                .forEach(others::add);
        if (others.size() < OPTIONS - 1) {
            return null;
        }
        int at = Math.floorMod(f.id().hashCode(), OPTIONS);
        List<String> options = new ArrayList<>(others);
        options.add(at, answer);
        String question = "Look at Figure " + f.label() + " from the book. Which description matches it?";
        List<GenerationStore.Evidence> evidence = List.of(new GenerationStore.Evidence("E1", chunk.id(), materialId,
                chunk.title(), chunk.pageFrom(), chunk.pageTo()));
        return new GenerationStore.NewQuestion(question, options, String.valueOf((char) ('A' + at)),
                "The book's caption for Figure " + f.label() + " says: “" + f.caption() + "”", List.of(answer), "MEDIUM",
                evidence, List.of(), Checks.hash(question), f.id());
    }

    /** The caption's first sentence, without a leading "(a)"; null when too short or too long to be an option. */
    static String firstSentence(String caption) {
        String s = SENTENCE_END.split(caption.strip(), 2)[0].strip();
        s = LEADING_LABEL.matcher(s).replaceFirst("").strip();
        if (s.length() > 220) {
            int cut = s.lastIndexOf(' ', 215);
            s = s.substring(0, cut < 100 ? 215 : cut).strip() + "…";
        }
        return s.length() < 12 ? null : s;
    }

    private static boolean similar(String a, String b) {
        return a.toLowerCase(Locale.ROOT).equals(b.toLowerCase(Locale.ROOT));
    }

    private List<Figure> figures(UUID versionId, int from, int to) {
        return jdbc.sql("""
                        SELECT id, page_no, label, caption FROM document_figure
                         WHERE version_id = :v AND page_no BETWEEN :from AND :to ORDER BY page_no, label""")
                .param("v", versionId).param("from", from).param("to", to)
                .query((rs, i) -> new Figure(rs.getObject("id", UUID.class), rs.getInt("page_no"), rs.getString("label"),
                        rs.getString("caption")))
                .list();
    }

    /** The indexed piece of the figure's page, as the evidence the checker reads. */
    private Chunk chunk(UUID versionId, Figure f) {
        String start = f.caption().length() > 40 ? f.caption().substring(0, 40) : f.caption();
        return jdbc.sql("""
                        SELECT c.id, m.id AS material_id, m.title, c.page_from, c.page_to
                          FROM chunk c JOIN material_version v ON v.id = c.version_id JOIN material m ON m.id = v.material_id
                         WHERE c.version_id = :v AND :p BETWEEN c.page_from AND c.page_to
                         ORDER BY (strpos(regexp_replace(c.text, '\\s+', ' ', 'g'), :start) > 0) DESC, c.position LIMIT 1""")
                .param("v", versionId).param("p", f.pageNo()).param("start", start)
                .query((rs, i) -> new Chunk(rs.getObject("id", UUID.class), rs.getObject("material_id", UUID.class),
                        rs.getString("title"), rs.getInt("page_from"), rs.getInt("page_to")))
                .optional().orElse(null);
    }
}
