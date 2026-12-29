package com.leenex.exam.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;

/** Admin → Appearance: everyone reads it, administrators change it, and it can't be made unreadable. */
class AppearanceTests extends CatalogTestSupport {

    static final String ADMIN_PATH = "/api/admin/catalog/appearance";

    @BeforeEach
    void defaults() {
        jdbc.update("DELETE FROM catalog.site_appearance");
        jdbc.update("INSERT INTO catalog.site_appearance DEFAULT VALUES");
    }

    static Map<String, Object> input(String color) {
        Map<String, Object> body = new HashMap<>(Map.of("primaryColor", color, "buttonShape", "PILL", "pageWidth", "WIDE",
                "chapterLayout", "CARDS", "homeLayout", "CENTERED", "showName", true));
        body.put("logoKey", null);
        return body;
    }

    String uploadLogo() throws Exception {
        return read(expect(mvc.perform(multipart("/api/admin/catalog/media")
                .file(new MockMultipartFile("file", "logo.png", "image/png", MediaTests.image("png", 64, 64)))
                .header("Authorization", "Bearer " + ADMIN)).andReturn().getResponse(), 201), "$.key");
    }

    @Test
    void visitorsReadTheDefaultsWithoutSigningIn() throws Exception {
        MockHttpServletResponse r = expect(publicGet("/api/appearance"), 200);
        assertThat((String) read(r, "$.primaryColor")).isEqualTo("#0b6e4f");
        assertThat((String) read(r, "$.buttonShape")).isEqualTo("ROUNDED");
        assertThat((Object) read(r, "$.logoUrl")).isNull();
        assertThat(r.getHeader("ETag")).isEqualTo("\"1\"");
        assertThat(r.getHeader("Cache-Control")).contains("no-cache");
    }

    @Test
    void anAdministratorsChangeReachesEveryVisitorAndIsRecorded() throws Exception {
        int before = auditCount("APPEARANCE_UPDATED", 1);
        String logo = uploadLogo();
        Map<String, Object> body = input("#1E3A8A");
        body.put("logoKey", logo);
        body.put("showName", false);
        expect(adminPut(ADMIN_PATH, 1, body), 200);

        MockHttpServletResponse seen = expect(publicGet("/api/appearance"), 200);
        assertThat((String) read(seen, "$.primaryColor")).isEqualTo("#1e3a8a");
        assertThat((String) read(seen, "$.chapterLayout")).isEqualTo("CARDS");
        assertThat((String) read(seen, "$.homeLayout")).isEqualTo("CENTERED");
        assertThat((Boolean) read(seen, "$.showName")).isFalse();
        assertThat((Integer) read(seen, "$.version")).isEqualTo(2);
        expect(call(get((String) read(seen, "$.logoUrl")), null, null), 200);
        assertThat(auditCount("APPEARANCE_UPDATED", 1)).isEqualTo(before + 1);
    }

    @Test
    void studentsAndVisitorsCannotChangeIt() throws Exception {
        expect(call(put(ADMIN_PATH).header("If-Match", "\"1\""), STUDENT, input("#1e3a8a")), 403);
        expect(call(put(ADMIN_PATH).header("If-Match", "\"1\""), null, input("#1e3a8a")), 401);
        assertThat((String) read(publicGet("/api/appearance"), "$.primaryColor")).isEqualTo("#0b6e4f");
    }

    @Test
    void coloursThatHideButtonTextAreRefused() throws Exception {
        MockHttpServletResponse light = expect(adminPut(ADMIN_PATH, 1, input("#17d2fc")), 400);
        assertThat((String) read(light, "$.errors[0].field")).isEqualTo("primaryColor");
        expect(adminPut(ADMIN_PATH, 1, input("blue")), 400);
        expect(adminPut(ADMIN_PATH, 1, input("#0b3efb;}")), 400);
    }

    @Test
    void theBrandIsAlwaysShownAndTheLogoMustBeAnUploadedImage() throws Exception {
        Map<String, Object> hidden = input("#1e3a8a");
        hidden.put("showName", false);
        assertThat((String) read(expect(adminPut(ADMIN_PATH, 1, hidden), 400), "$.errors[0].field")).isEqualTo("showName");
        Map<String, Object> unknown = input("#1e3a8a");
        unknown.put("logoKey", "0123456789abcdef0123456789abcdef.png");
        assertThat((String) read(expect(adminPut(ADMIN_PATH, 1, unknown), 400), "$.errors[0].field")).isEqualTo("logoKey");
    }

    @Test
    void aSecondWindowCannotOverwriteAChangeItHasNotSeen() throws Exception {
        expect(adminPut(ADMIN_PATH, 1, input("#1e3a8a")), 200);
        expect(adminPut(ADMIN_PATH, 1, input("#176b61")), 409);
        assertThat((String) read(publicGet("/api/appearance"), "$.primaryColor")).isEqualTo("#1e3a8a");
    }

    @Test
    void theHomePageHasItsOwnColourAndTheEarlierStudents() throws Exception {
        MockHttpServletResponse start = publicGet("/api/appearance");
        assertThat((Object) read(start, "$.homeColor")).isNull();
        assertThat((Integer) read(start, "$.earlierStudents")).isZero();
        Map<String, Object> body = input("#1e3a8a");
        body.put("homeColor", "#6432D9");
        body.put("earlierStudents", 120);
        body.put("homeColorEnd", "#9D174D");
        body.put("homeGradient", "GLOW");
        body.put("homeDarkness", 25);
        body.put("homeTint", 9);
        expect(adminPut(ADMIN_PATH, 1, body), 200);
        MockHttpServletResponse seen = publicGet("/api/appearance");
        assertThat((String) read(seen, "$.homeColor")).isEqualTo("#6432d9");
        assertThat((Integer) read(seen, "$.earlierStudents")).isEqualTo(120);
        assertThat((String) read(seen, "$.homeColorEnd")).isEqualTo("#9d174d");
        assertThat((String) read(seen, "$.homeGradient")).isEqualTo("GLOW");
        assertThat((Integer) read(seen, "$.homeDarkness")).isEqualTo(25);
        assertThat((Integer) read(seen, "$.homeTint")).isEqualTo(9);

        body.put("homeColor", "#ffe9a8");
        assertThat((String) read(expect(adminPut(ADMIN_PATH, 2, body), 400), "$.errors[0].field")).isEqualTo("homeColor");
        body.put("homeColor", null);
        body.put("homeColorEnd", "#ffd1a8");
        assertThat((String) read(expect(adminPut(ADMIN_PATH, 2, body), 400), "$.errors[0].field")).isEqualTo("homeColorEnd");
        body.put("homeColorEnd", null);
        body.put("homeTint", 50);
        expect(adminPut(ADMIN_PATH, 2, body), 400);
        body.put("homeTint", 0);
        body.put("homeGradient", "SPIRAL");
        expect(adminPut(ADMIN_PATH, 2, body), 400);
        body.put("homeGradient", null);
        body.put("earlierStudents", -1);
        expect(adminPut(ADMIN_PATH, 2, body), 400);
    }
}
