package com.leenex.exam.knowledge.syllabus;

import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The pages of an approved syllabus of a category, as text for the model and for checking what it returns. Only a
 * SYLLABUS of a curriculum of the same category, approved and active, with its current version read.
 */
@Component
public class SyllabusText {

    /** About 30,000 tokens: a whole A Level syllabus's subject content fits; anything longer needs a page range. */
    public static final int MAX_CHARS = 120_000;

    public record Syllabus(UUID materialId, String title, int versionNo, UUID versionId, int pages) {
    }

    public record Text(Syllabus syllabus, int pageFrom, int pageTo, String text) {
    }

    private final JdbcClient jdbc;

    public SyllabusText(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The category's syllabi, approved ones only, newest first. */
    public List<Syllabus> forCategory(UUID categoryId) {
        return jdbc.sql(SELECT + " " + """
                         WHERE c.category_id = :c AND m.material_type = 'SYLLABUS' AND m.status = 'ACTIVE'
                           AND m.approval_status = 'APPROVED'
                         ORDER BY m.created_at DESC""")
                .param("c", categoryId).query(SyllabusText::row).list();
    }

    public Syllabus syllabus(UUID categoryId, UUID materialId) {
        return forCategory(categoryId).stream().filter(s -> s.materialId().equals(materialId)).findFirst()
                .orElseThrow(() -> new ApiException(ProblemCode.VALIDATION_FAILED, "Choose an approved syllabus of this"
                        + " category from the Material Library."));
    }

    /** The text of the pages chosen (all when none are), each page marked; refused when there is none or too much. */
    public Text text(UUID categoryId, UUID materialId, Integer pageFrom, Integer pageTo) {
        Syllabus s = syllabus(categoryId, materialId);
        if (s.pages() == 0) {
            throw new ApiException(ProblemCode.CONFLICT, "“" + s.title() + "” has no text yet. Wait until the library"
                    + " has finished reading it.");
        }
        int from = pageFrom == null ? 1 : pageFrom;
        int to = pageTo == null ? s.pages() : Math.min(pageTo, s.pages());
        if (from < 1 || from > to) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Choose pages between 1 and " + s.pages() + ".");
        }
        StringBuilder out = new StringBuilder();
        jdbc.sql("SELECT page_no, text FROM document_page WHERE version_id = :v AND page_no BETWEEN :f AND :t"
                        + " ORDER BY page_no")
                .param("v", s.versionId()).param("f", from).param("t", to)
                .query((rs, i) -> {
                    out.append("[Page ").append(rs.getInt(1)).append("]\n")
                            .append(rs.getString(2).replace("</syllabus", "‹/syllabus")).append("\n\n");
                    return true;
                }).list();
        if (out.length() > MAX_CHARS) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Pages " + from + "–" + to + " hold "
                    + String.format(Locale.ROOT, "%,d", out.length()) + " characters; at most "
                    + String.format(Locale.ROOT, "%,d", MAX_CHARS) + " can be read at once. Choose the pages of the"
                    + " subject content only.");
        }
        return new Text(s, from, to, out.toString().strip());
    }

    /** Lower-case letters and digits only, so words split by the PDF's spaces, hyphens or line breaks still match. */
    public static String squash(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (char ch : s.toLowerCase(Locale.ROOT).toCharArray()) {
            if (Character.isLetterOrDigit(ch)) {
                b.append(ch);
            }
        }
        return b.toString();
    }

    private static final String SELECT = """
            SELECT m.id, m.title, m.current_version_no, v.id AS version_id,
                   (SELECT count(*) FROM document_page p WHERE p.version_id = v.id) AS pages
              FROM material m
              JOIN curriculum c ON c.id = m.curriculum_id
              JOIN material_version v ON v.material_id = m.id AND v.version_no = m.current_version_no""";

    private static Syllabus row(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new Syllabus(rs.getObject("id", UUID.class), rs.getString("title"), rs.getInt("current_version_no"),
                rs.getObject("version_id", UUID.class), rs.getInt("pages"));
    }
}
