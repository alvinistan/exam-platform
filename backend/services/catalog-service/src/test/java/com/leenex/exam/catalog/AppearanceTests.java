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
        assertThat((String) read(r, "$.primaryColor")).isEqualTo("#176b61");
        assertThat((String) read(r, "$.buttonShape")).isEqualTo("ROUNDED");
        assertThat((Object) read(r, "$.logoUrl")).isNull();
        assertThat(r.getHeader("ETag")).isEqualTo("\"1\"");
        assertThat(r.getHeader("Cache-Control")).contains("no-cache");
    }

    @Test
    void anAdministratorsChangeReachesEveryVisitorAndIsRecorded() throws Exception {
        int before = auditCount("APPEARANCE_UPDATED", 1);
        String logo = uploadLogo();
        Map<String, Object> body = input("#0B3EFB");
        body.put("logoKey", logo);
        body.put("showName", false);
        expect(adminPut(ADMIN_PATH, 1, body), 200);

        MockHttpServletResponse seen = expect(publicGet("/api/appearance"), 200);
        assertThat((String) read(seen, "$.primaryColor")).isEqualTo("#0b3efb");
        assertThat((String) read(seen, "$.chapterLayout")).isEqualTo("CARDS");
        assertThat((String) read(seen, "$.homeLayout")).isEqualTo("CENTERED");
        assertThat((Boolean) read(seen, "$.showName")).isFalse();
        assertThat((Integer) read(seen, "$.version")).isEqualTo(2);
        expect(call(get((String) read(seen, "$.logoUrl")), null, null), 200);
        assertThat(auditCount("APPEARANCE_UPDATED", 1)).isEqualTo(before + 1);
    }

    @Test
    void studentsAndVisitorsCannotChangeIt() throws Exception {
        expect(call(put(ADMIN_PATH).header("If-Match", "\"1\""), STUDENT, input("#0b3efb")), 403);
        expect(call(put(ADMIN_PATH).header("If-Match", "\"1\""), null, input("#0b3efb")), 401);
        assertThat((String) read(publicGet("/api/appearance"), "$.primaryColor")).isEqualTo("#176b61");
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
        Map<String, Object> hidden = input("#0b3efb");
        hidden.put("showName", false);
        assertThat((String) read(expect(adminPut(ADMIN_PATH, 1, hidden), 400), "$.errors[0].field")).isEqualTo("showName");
        Map<String, Object> unknown = input("#0b3efb");
        unknown.put("logoKey", "0123456789abcdef0123456789abcdef.png");
        assertThat((String) read(expect(adminPut(ADMIN_PATH, 1, unknown), 400), "$.errors[0].field")).isEqualTo("logoKey");
    }

    @Test
    void aSecondWindowCannotOverwriteAChangeItHasNotSeen() throws Exception {
        expect(adminPut(ADMIN_PATH, 1, input("#0b3efb")), 200);
        expect(adminPut(ADMIN_PATH, 1, input("#1e3a8a")), 409);
        assertThat((String) read(publicGet("/api/appearance"), "$.primaryColor")).isEqualTo("#0b3efb");
    }
}
