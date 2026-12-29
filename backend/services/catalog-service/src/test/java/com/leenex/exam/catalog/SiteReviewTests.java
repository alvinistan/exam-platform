package com.leenex.exam.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

/** Admin → Student reviews: only confirmed, published ones reach the home page. */
class SiteReviewTests extends CatalogTestSupport {

    static final String ADMIN_PATH = "/api/admin/catalog/reviews";

    @BeforeEach
    void none() {
        jdbc.update("DELETE FROM catalog.site_review");
    }

    static Map<String, Object> review(Map<String, Object> changes) {
        Map<String, Object> m = new HashMap<>(Map.of("name", "Test Person", "about", "Student", "body", "Words from a test.",
                "rating", 5, "published", true, "confirmed", true));
        m.putAll(changes);
        return m;
    }

    @Test
    void visitorsSeeOnlyWhatIsPublished() throws Exception {
        assertThat(expect(publicGet("/api/reviews"), 200).getContentAsString()).isEqualTo("[]");
        MockHttpServletResponse hidden = expect(call(post(ADMIN_PATH), ADMIN, review(Map.of("published", false))), 201);
        assertThat(expect(publicGet("/api/reviews"), 200).getContentAsString()).isEqualTo("[]");
        String id = read(hidden, "$.id");
        expect(adminPut(ADMIN_PATH + "/" + id, 1, review(Map.of())), 200);
        MockHttpServletResponse seen = expect(publicGet("/api/reviews"), 200);
        assertThat((String) read(seen, "$[0].name")).isEqualTo("Test Person");
        assertThat(seen.getContentAsString()).doesNotContain("confirmed");
        expect(adminPut(ADMIN_PATH + "/" + id, 1, review(Map.of())), 409);
        expect(call(delete(ADMIN_PATH + "/" + id), ADMIN, null), 204);
        assertThat(expect(publicGet("/api/reviews"), 200).getContentAsString()).isEqualTo("[]");
    }

    @Test
    void nothingIsSavedWithoutTheConfirmation() throws Exception {
        MockHttpServletResponse r = expect(call(post(ADMIN_PATH), ADMIN, review(Map.of("confirmed", false))), 400);
        assertThat((String) read(r, "$.errors[0].field")).isEqualTo("confirmed");
        expect(call(post(ADMIN_PATH), ADMIN, review(Map.of("rating", 6))), 400);
        expect(call(post(ADMIN_PATH), ADMIN, review(Map.of("body", "short"))), 400);
        expect(call(post(ADMIN_PATH), STUDENT, review(Map.of())), 403);
        expect(call(get(ADMIN_PATH), STUDENT, null), 403);
    }
}
