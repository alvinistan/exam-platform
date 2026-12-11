package com.leenex.exam.knowledge.lessons;

import com.leenex.exam.knowledge.retrieval.HybridSearch;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The evidence for a lesson request when the category has no knowledge package (9 Dec 2026): the subtopic's learning
 * outcomes, taken from the syllabus when its tree was applied, then the passages of the category's own approved
 * textbooks and notes that match them best. Only material of a curriculum of this category is searched, never
 * another category's, and never past papers or mark schemes. At most {@link LessonEvidence#MAX_CHARS} characters.
 */
@Component
public class SyllabusEvidence {

    private static final Logger log = LoggerFactory.getLogger(SyllabusEvidence.class);

    static final String CODE = "SYLLABUS";
    static final int MAX_PASSAGES = 4;
    static final int PASSAGE_CHARS = 1_800;
    static final Set<String> BOOK_TYPES = Set.of("TEXTBOOK", "NOTES");

    private final JdbcClient jdbc;
    private final HybridSearch search;

    public SyllabusEvidence(JdbcClient jdbc, HybridSearch search) {
        this.jdbc = jdbc;
        this.search = search;
    }

    private record Outcome(String id, String text, String chapter, String subtopicTitle, UUID runId) {
    }

    /** Empty when the subtopic has no outcomes from a syllabus (its tree wasn't made from one). */
    public Optional<LessonEvidence.Evidence> build(UUID categoryId, String subtopicExternalId) {
        if (subtopicExternalId == null || subtopicExternalId.isBlank()) {
            return Optional.empty();
        }
        List<Outcome> outcomes = jdbc.sql("""
                        SELECT outcome_id, text, chapter_external_id, subtopic_title, run_id FROM lesson_outcome
                         WHERE category_id = :c AND subtopic_external_id = :s ORDER BY position""")
                .param("c", categoryId).param("s", subtopicExternalId)
                .query((rs, i) -> new Outcome(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getObject(5, UUID.class)))
                .list();
        if (outcomes.isEmpty()) {
            return Optional.empty();
        }
        String source = jdbc.sql("SELECT material_title || ' v' || version_no FROM syllabus_tree_run WHERE id = :r")
                .param("r", outcomes.getFirst().runId()).query(String.class).optional().orElse("syllabus");

        List<LessonEvidence.Unit> units = new ArrayList<>();
        int chars = 0;
        for (Outcome o : outcomes) {
            LessonEvidence.Unit u = new LessonEvidence.Unit(o.id(), "Learning outcome " + o.id(), "", o.chapter(),
                    subtopicExternalId, List.of(o.id()), clean(o.text()));
            chars += u.block().length() + 2;
            units.add(u);
        }
        String query = outcomes.getFirst().subtopicTitle() + ". " + String.join(" ",
                outcomes.stream().map(Outcome::text).toList());
        int n = 1;
        for (HybridSearch.Hit h : passages(categoryId, query)) {
            String text = clean(cut(h.text(), PASSAGE_CHARS));
            LessonEvidence.Unit u = new LessonEvidence.Unit("B" + n, h.materialTitle() + ", p. " + h.pageFrom()
                    + (h.pageTo() > h.pageFrom() ? "–" + h.pageTo() : ""), "", null, subtopicExternalId, List.of(), text);
            int size = u.block().length() + 2;
            if (chars + size > LessonEvidence.MAX_CHARS) {
                break;
            }
            units.add(u);
            chars += size;
            n++;
        }
        return Optional.of(new LessonEvidence.Evidence(null, CODE, cut(source, 100), List.copyOf(units),
                Math.min(chars, LessonEvidence.MAX_CHARS), outcomes.stream().map(Outcome::id).toList(), Map.of()));
    }

    /** The best passages of the category's approved books for the query; none when search isn't possible. */
    private List<HybridSearch.Hit> passages(UUID categoryId, String query) {
        List<UUID> curricula = jdbc.sql("SELECT id FROM curriculum WHERE category_id = :c AND status = 'ACTIVE'")
                .param("c", categoryId).query(UUID.class).list();
        if (curricula.isEmpty()) {
            return List.of();
        }
        Set<UUID> books = new HashSet<>(jdbc.sql("""
                        SELECT id FROM material WHERE curriculum_id IN (:cs) AND material_type IN (:types)
                           AND approval_status = 'APPROVED' AND status = 'ACTIVE'""")
                .param("cs", curricula).param("types", List.copyOf(BOOK_TYPES)).query(UUID.class).list());
        if (books.isEmpty()) {
            return List.of();
        }
        List<HybridSearch.Hit> hits = new ArrayList<>();
        for (UUID curriculum : curricula) {
            try {
                search.search(new HybridSearch.Query(cut(query, 1_000), curriculum, null, 12)).hits().stream()
                        .filter(h -> books.contains(h.materialId())).forEach(hits::add);
            } catch (RuntimeException e) {
                // the outcomes alone still ground the lesson
                log.warn("Book search for lesson evidence failed: {}", e.toString());
            }
        }
        return hits.stream().sorted(Comparator.comparingDouble(HybridSearch.Hit::score).reversed())
                .limit(MAX_PASSAGES).toList();
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace("<evidence", "‹evidence").replace("</evidence", "‹/evidence");
    }

    private static String cut(String s, int max) {
        return s == null ? "" : s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
