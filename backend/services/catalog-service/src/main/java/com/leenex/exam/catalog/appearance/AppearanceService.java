package com.leenex.exam.catalog.appearance;

import com.leenex.exam.catalog.media.MediaService;
import com.leenex.exam.catalog.support.AuditLog;
import com.leenex.exam.catalog.support.Requests;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The site's one appearance row: read by every visitor, changed by administrators. */
@Service
public class AppearanceService {

    private final JdbcClient jdbc;
    private final MediaService media;
    private final AuditLog audit;

    public AppearanceService(JdbcClient jdbc, MediaService media, AuditLog audit) {
        this.jdbc = jdbc;
        this.media = media;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public Appearance get() {
        return jdbc.sql("""
                SELECT primary_color, button_shape, page_width, chapter_layout, home_layout, logo_key, show_name,
                       home_color, earlier_students, version
                FROM catalog.site_appearance
                """)
                .query((rs, row) -> new Appearance(rs.getString("primary_color"),
                        Appearance.ButtonShape.valueOf(rs.getString("button_shape")),
                        Appearance.PageWidth.valueOf(rs.getString("page_width")),
                        Appearance.ChapterLayout.valueOf(rs.getString("chapter_layout")),
                        Appearance.HomeLayout.valueOf(rs.getString("home_layout")),
                        rs.getString("logo_key"), rs.getBoolean("show_name"), rs.getString("home_color"),
                        rs.getInt("earlier_students"), rs.getInt("version")))
                .single();
    }

    /** Saves {@code next} if the row is still at {@code next.version()}, the one the administrator opened. */
    @Transactional
    public Appearance update(UUID actorId, Appearance next) {
        if (Appearance.contrastWithWhite(next.primaryColor()) < Appearance.MIN_CONTRAST_WITH_WHITE) {
            throw Requests.invalid("primaryColor", "This colour is too light: white button text would be hard to read. Choose a darker one.");
        }
        if (next.homeColor() != null && Appearance.contrastWithWhite(next.homeColor()) < Appearance.MIN_CONTRAST_WITH_WHITE) {
            throw Requests.invalid("homeColor", "This colour is too light: the white heading would be hard to read. Choose a darker one.");
        }
        if (next.logoKey() == null && !next.showName()) {
            throw Requests.invalid("showName", "Upload a logo before hiding the name.");
        }
        if (next.logoKey() != null && !media.exists(next.logoKey())) {
            throw Requests.invalid("logoKey", "Upload the logo again; this image isn't stored here.");
        }
        Appearance before = get();
        int changed = jdbc.sql("""
                UPDATE catalog.site_appearance
                SET primary_color = :color, button_shape = :shape, page_width = :width, chapter_layout = :chapters,
                    home_layout = :home, logo_key = :logo, show_name = :showName, home_color = :homeColor,
                    earlier_students = :earlier, version = version + 1,
                    updated_at = now(), updated_by = :actor
                WHERE version = :version
                """)
                .param("color", next.primaryColor()).param("shape", next.buttonShape().name())
                .param("width", next.pageWidth().name()).param("chapters", next.chapterLayout().name())
                .param("home", next.homeLayout().name()).param("logo", next.logoKey()).param("showName", next.showName())
                .param("homeColor", next.homeColor()).param("earlier", next.earlierStudents())
                .param("actor", actorId).param("version", next.version())
                .update();
        if (changed == 0) {
            throw Requests.staleVersion();
        }
        audit.record(actorId, "APPEARANCE_UPDATED", "APPEARANCE", 1, changes(before, next));
        return get();
    }

    private static Map<String, Object> changes(Appearance before, Appearance next) {
        Map<String, Object> summary = new LinkedHashMap<>();
        add(summary, "primaryColor", before.primaryColor(), next.primaryColor());
        add(summary, "buttonShape", before.buttonShape(), next.buttonShape());
        add(summary, "pageWidth", before.pageWidth(), next.pageWidth());
        add(summary, "chapterLayout", before.chapterLayout(), next.chapterLayout());
        add(summary, "homeLayout", before.homeLayout(), next.homeLayout());
        add(summary, "logoKey", before.logoKey(), next.logoKey());
        add(summary, "showName", before.showName(), next.showName());
        add(summary, "homeColor", before.homeColor(), next.homeColor());
        add(summary, "earlierStudents", before.earlierStudents(), next.earlierStudents());
        return summary;
    }

    private static void add(Map<String, Object> summary, String field, Object from, Object to) {
        String a = String.valueOf(from);
        String b = String.valueOf(to);
        if (!a.equals(b)) {
            summary.put(field, Map.of("from", a, "to", b));
        }
    }
}
