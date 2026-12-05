package com.leenex.exam.knowledge.documents;

import com.leenex.exam.knowledge.materials.DocumentStorage;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** A book's figures found for picture questions (ADMIN). */
@RestController
public class AdminFigureController {

    public record FigureView(UUID id, int pageNo, String label, String caption, int width, int height) {
    }

    private final JdbcClient jdbc;
    private final DocumentStorage storage;

    public AdminFigureController(JdbcClient jdbc, DocumentStorage storage) {
        this.jdbc = jdbc;
        this.storage = storage;
    }

    /** The figures found in the material's current version (empty until a run with picture questions looked). */
    @GetMapping("/api/admin/ai/materials/{materialId}/figures")
    public List<FigureView> figures(@PathVariable UUID materialId) {
        return jdbc.sql("""
                        SELECT f.id, f.page_no, f.label, f.caption, f.width, f.height FROM document_figure f
                          JOIN material_version v ON v.id = f.version_id
                          JOIN material m ON m.id = v.material_id AND v.version_no = m.current_version_no
                         WHERE m.id = :m ORDER BY f.page_no, f.label""")
                .param("m", materialId)
                .query((rs, i) -> new FigureView(rs.getObject("id", UUID.class), rs.getInt("page_no"), rs.getString("label"),
                        rs.getString("caption"), rs.getInt("width"), rs.getInt("height")))
                .list();
    }

    @GetMapping("/api/admin/ai/figures/{figureId}/image")
    public ResponseEntity<byte[]> image(@PathVariable UUID figureId) throws IOException {
        record Stored(String key, String type) {
        }
        Stored s = jdbc.sql("SELECT storage_key, content_type FROM document_figure WHERE id = :id").param("id", figureId)
                .query((rs, i) -> new Stored(rs.getString("storage_key"), rs.getString("content_type"))).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Figure not found."));
        try (InputStream in = storage.open(s.key())
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "The figure's picture is missing."))) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(s.type()))
                    .body(in.readAllBytes());
        }
    }
}
