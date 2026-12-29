package com.leenex.exam.catalog.review;

import com.leenex.exam.catalog.support.AuditLog;
import com.leenex.exam.catalog.support.Requests;
import com.leenex.exam.platform.security.CurrentUser;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import com.leenex.exam.platform.web.UuidV7;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reviews on the home page. Administrators type them in, and each time confirm that a real person wrote the words and
 * agreed to their use; without that nothing is saved.
 */
@RestController
public class SiteReviewController {

    static final int SHOWN = 6;

    private final JdbcClient jdbc;
    private final AuditLog audit;

    public SiteReviewController(JdbcClient jdbc, AuditLog audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    public record PublicReview(UUID id, String name, String about, String body, Integer rating) {
    }

    public record AdminReview(UUID id, String name, String about, String body, Integer rating, boolean published,
                              OffsetDateTime confirmedAt, OffsetDateTime createdAt, int version) {
    }

    public record Input(@NotBlank(message = "Enter the name to show.") @Size(max = 60) String name,
                        @Size(max = 80) String about,
                        @NotBlank(message = "Enter what they said.") @Size(min = 10, max = 400) String body,
                        @Min(1) @Max(5) Integer rating, @NotNull Boolean published, Boolean confirmed) {
    }

    @GetMapping("/api/reviews")
    public List<PublicReview> shown() {
        return jdbc.sql("SELECT * FROM catalog.site_review WHERE published ORDER BY created_at DESC, id DESC LIMIT :n")
                .param("n", SHOWN).query((rs, row) -> new PublicReview(rs.getObject("id", UUID.class), rs.getString("name"),
                        rs.getString("about"), rs.getString("body"), rs.getObject("rating", Integer.class))).list();
    }

    @GetMapping("/api/admin/catalog/reviews")
    @PreAuthorize("hasRole('ADMIN')")
    public List<AdminReview> all() {
        return jdbc.sql("SELECT * FROM catalog.site_review ORDER BY created_at DESC, id DESC LIMIT 500")
                .query(SiteReviewController::map).list();
    }

    @PostMapping("/api/admin/catalog/reviews")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public ResponseEntity<AdminReview> add(@Valid @RequestBody Input in) {
        confirmed(in);
        UUID id = UuidV7.generate();
        params(jdbc.sql("""
                INSERT INTO catalog.site_review (id, name, about, body, rating, published, confirmed_by)
                VALUES (:id, :name, :about, :body, :rating, :published, :actor)
                """), id, in).update();
        audit.record(CurrentUser.id(), "REVIEW_ADDED", "SITE_REVIEW", id, Map.of("published", in.published()));
        return ResponseEntity.status(HttpStatus.CREATED).body(one(id));
    }

    @PutMapping("/api/admin/catalog/reviews/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public AdminReview update(@PathVariable UUID id, @RequestHeader(value = "If-Match", required = false) String ifMatch,
                              @Valid @RequestBody Input in) {
        confirmed(in);
        int version = Requests.ifMatchVersion(ifMatch);
        one(id);
        int changed = params(jdbc.sql("""
                UPDATE catalog.site_review SET name = :name, about = :about, body = :body, rating = :rating,
                       published = :published, confirmed_by = :actor, confirmed_at = now(), updated_at = now(),
                       version = version + 1
                WHERE id = :id AND version = :version
                """), id, in).param("version", version).update();
        if (changed == 0) {
            throw Requests.staleVersion();
        }
        audit.record(CurrentUser.id(), "REVIEW_UPDATED", "SITE_REVIEW", id, Map.of("published", in.published()));
        return one(id);
    }

    @DeleteMapping("/api/admin/catalog/reviews/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public ResponseEntity<Void> remove(@PathVariable UUID id) {
        if (jdbc.sql("DELETE FROM catalog.site_review WHERE id = :id").param("id", id).update() > 0) {
            audit.record(CurrentUser.id(), "REVIEW_REMOVED", "SITE_REVIEW", id, Map.of());
        }
        return ResponseEntity.noContent().build();
    }

    private static void confirmed(Input in) {
        if (!Boolean.TRUE.equals(in.confirmed())) {
            throw Requests.invalid("confirmed", "Confirm that a real person wrote this and agreed to its use.");
        }
    }

    private static JdbcClient.StatementSpec params(JdbcClient.StatementSpec sql, UUID id, Input in) {
        return sql.param("id", id).param("name", in.name().strip()).param("about", in.about() == null ? "" : in.about().strip())
                .param("body", in.body().strip()).param("rating", in.rating(), java.sql.Types.SMALLINT)
                .param("published", in.published()).param("actor", CurrentUser.id());
    }

    private AdminReview one(UUID id) {
        return jdbc.sql("SELECT * FROM catalog.site_review WHERE id = :id").param("id", id)
                .query(SiteReviewController::map).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Review not found."));
    }

    private static AdminReview map(ResultSet rs, int row) throws SQLException {
        return new AdminReview(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("about"),
                rs.getString("body"), rs.getObject("rating", Integer.class), rs.getBoolean("published"),
                rs.getObject("confirmed_at", OffsetDateTime.class), rs.getObject("created_at", OffsetDateTime.class),
                rs.getInt("version"));
    }
}
