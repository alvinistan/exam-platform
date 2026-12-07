package com.leenex.exam.content.display;

import com.leenex.exam.content.sections.SectionService;
import com.leenex.exam.content.support.AuditLog;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Each chapter's page layout (DESIGN §3.4): Scroll, Accordion or Tabs, one or several sections open, and the section open at
 * first. A chapter inherits the category's default only for what is stored as null ("Use category default") or when
 * it was never configured; one chapter's save never touches another's.
 */
@Service
public class DisplayService {

    public static final String SCROLL = "SCROLL";
    public static final String ACCORDION = "ACCORDION";
    /** One section at a time, chosen from tabs (owner request, 7 Dec 2026). */
    public static final String TABS = "TABS";

    /** What applies on the page. */
    public record Display(String mode, boolean accordionSingleOpen, UUID defaultExpandedSectionId) {
    }

    /** What the chapter stores; null fields follow the category. */
    public record Stored(String mode, Boolean accordionSingleOpen, UUID defaultExpandedSectionId) {
    }

    /**
     * @param stored        null when the chapter was never configured (or was reset)
     * @param configVersion 0 when nothing is stored
     */
    public record ChapterDisplay(UUID nodeId, UUID categoryId, String title, Stored stored, int configVersion,
                                 Display categoryDefault, Display effective) {
    }

    public record DisplayInput(String mode, Boolean accordionSingleOpen, UUID defaultExpandedSectionId,
                               Integer configVersion) {
    }

    private final JdbcClient jdbc;
    private final SectionService sections;
    private final AuditLog audit;

    public DisplayService(JdbcClient jdbc, SectionService sections, AuditLog audit) {
        this.jdbc = jdbc;
        this.sections = sections;
        this.audit = audit;
    }

    public ChapterDisplay get(UUID nodeId) {
        Chapter c = chapter(nodeId);
        Optional<StoredRow> row = stored(nodeId);
        Display categoryDefault = new Display(c.defaultMode(), c.defaultSingleOpen(), null);
        return new ChapterDisplay(nodeId, c.categoryId(), c.title(), row.map(StoredRow::stored).orElse(null),
                row.map(StoredRow::version).orElse(0), categoryDefault, effective(categoryDefault, row));
    }

    /**
     * The layout that applies to a chapter: its stored values, then the category's default, then Scroll. The section
     * open at first is dropped when it is no longer shown in the chapter.
     */
    public Display effectiveFor(UUID chapterId) {
        ChapterDisplay d = get(chapterId);
        UUID open = d.effective().defaultExpandedSectionId();
        boolean stillShown = open != null && sections.forItem(chapterId).sections().stream()
                .anyMatch(s -> s.sectionId().equals(open) && s.shown() && s.studentVisible());
        return new Display(d.effective().mode(), d.effective().accordionSingleOpen(), stillShown ? open : null);
    }

    /** Saves real values for this chapter (null = use the category default); {@code configVersion} must be current. */
    @Transactional
    public ChapterDisplay save(UUID nodeId, DisplayInput in, UUID actor) {
        Chapter c = chapter(nodeId);
        lock(c.categoryId());
        int current = stored(nodeId).map(StoredRow::version).orElse(0);
        if (in.configVersion() == null || in.configVersion() != current) {
            throw new ApiException(ProblemCode.CONFLICT, "Someone else changed this chapter's layout. Reload to see"
                    + " their changes.");
        }
        if (in.mode() != null && !SCROLL.equals(in.mode()) && !ACCORDION.equals(in.mode()) && !TABS.equals(in.mode())) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Choose Scroll, Accordion or Tabs.");
        }
        String mode = in.mode() == null ? c.defaultMode() : in.mode();
        if (in.defaultExpandedSectionId() != null) {
            if (!opensOne(mode)) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "A section open at first applies to Accordion"
                        + " and Tabs only.");
            }
            boolean shown = sections.forItem(nodeId).sections().stream()
                    .anyMatch(s -> s.sectionId().equals(in.defaultExpandedSectionId()) && s.shown() && s.studentVisible());
            if (!shown) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "Choose a section students see in this chapter.");
            }
        }
        jdbc.sql("""
                INSERT INTO display_setting (node_id, category_id, mode, accordion_single_open,
                                             default_expanded_section_id, updated_by)
                VALUES (:id, :c, :mode, :single, :open, :actor)
                ON CONFLICT (node_id) DO UPDATE
                   SET mode = EXCLUDED.mode, accordion_single_open = EXCLUDED.accordion_single_open,
                       default_expanded_section_id = EXCLUDED.default_expanded_section_id,
                       config_version = display_setting.config_version + 1, updated_by = EXCLUDED.updated_by,
                       updated_at = now()""")
                .param("id", nodeId).param("c", c.categoryId()).param("mode", in.mode())
                .param("single", in.accordionSingleOpen()).param("open", in.defaultExpandedSectionId())
                .param("actor", actor).update();
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("mode", in.mode() == null ? "CATEGORY_DEFAULT" : in.mode());
        summary.put("accordionSingleOpen", in.accordionSingleOpen() == null ? "CATEGORY_DEFAULT"
                : in.accordionSingleOpen());
        summary.put("configVersion", current + 1);
        audit.record(actor, "LESSON_DISPLAY_SAVED", "LESSON_NODE", nodeId, summary);
        return get(nodeId);
    }

    /** Back to the category's default for everything. */
    @Transactional
    public ChapterDisplay reset(UUID nodeId, UUID actor) {
        Chapter c = chapter(nodeId);
        lock(c.categoryId());
        int removed = jdbc.sql("DELETE FROM display_setting WHERE node_id = :id").param("id", nodeId).update();
        if (removed > 0) {
            audit.record(actor, "LESSON_DISPLAY_RESET", "LESSON_NODE", nodeId, Map.of());
        }
        return get(nodeId);
    }

    // ---- helpers

    private record Chapter(UUID categoryId, String title, String defaultMode, boolean defaultSingleOpen) {
    }

    private record StoredRow(Stored stored, int version) {
    }

    private Chapter chapter(UUID nodeId) {
        record Row(UUID categoryId, String title, boolean chapter, String mode, boolean single) {
        }
        Row r = jdbc.sql("""
                        SELECT n.category_id, n.title, t.holds_display_settings, c.default_display_mode,
                               c.default_accordion_single_open
                          FROM learning_node n JOIN node_type t ON t.id = n.type_id
                          JOIN category_learning c ON c.category_id = n.category_id
                         WHERE n.id = :id""")
                .param("id", nodeId)
                .query((rs, i) -> new Row(rs.getObject("category_id", UUID.class), rs.getString("title"),
                        rs.getBoolean("holds_display_settings"), rs.getString("default_display_mode"),
                        rs.getBoolean("default_accordion_single_open")))
                .optional().orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Item not found."));
        if (!r.chapter()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "The page layout is set on the chapter level.");
        }
        return new Chapter(r.categoryId(), r.title(), r.mode(), r.single());
    }

    private Optional<StoredRow> stored(UUID nodeId) {
        return jdbc.sql("""
                        SELECT mode, accordion_single_open, default_expanded_section_id, config_version
                          FROM display_setting WHERE node_id = :id""")
                .param("id", nodeId)
                .query((rs, i) -> new StoredRow(new Stored(rs.getString("mode"),
                        (Boolean) rs.getObject("accordion_single_open"),
                        rs.getObject("default_expanded_section_id", UUID.class)), rs.getInt("config_version")))
                .optional();
    }

    private static Display effective(Display categoryDefault, Optional<StoredRow> row) {
        if (row.isEmpty()) {
            return categoryDefault;
        }
        Stored s = row.get().stored();
        String mode = s.mode() != null ? s.mode() : categoryDefault.mode();
        boolean single = s.accordionSingleOpen() != null ? s.accordionSingleOpen() : categoryDefault.accordionSingleOpen();
        return new Display(mode == null ? SCROLL : mode, single, opensOne(mode) ? s.defaultExpandedSectionId() : null);
    }

    /** Accordion and Tabs open one section first; Scroll shows them all. */
    private static boolean opensOne(String mode) {
        return ACCORDION.equals(mode) || TABS.equals(mode);
    }

    private void lock(UUID categoryId) {
        jdbc.sql("SELECT category_id FROM category_learning WHERE category_id = :c FOR UPDATE").param("c", categoryId)
                .query(UUID.class).single();
    }
}
