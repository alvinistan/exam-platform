package com.leenex.exam.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;

/**
 * Files exported by knowledge-service's past-paper review (contracts/fixtures, checked byte for byte by its
 * ImportFileFixtureTests) import through the real question import with no errors, as CSV and as Excel.
 */
class PastPaperExportImportTests extends CatalogTestSupport {

    private static final Path FIXTURES = Path.of("../../../contracts/fixtures");

    @ParameterizedTest
    @ValueSource(strings = {"past-paper-export.csv", "past-paper-export.xlsx"})
    void anExportedFileImportsWithoutErrors(String file) throws Exception {
        UUID subjectId = UUID.fromString(read(expect(adminPost("/api/admin/catalog/subjects",
                Map.of("title", "Science")), 201), "$.id"));
        for (String topic : List.of("Photosynthesis", "Structure of matter", "Current electricity")) {
            expect(adminPost("/api/admin/catalog/topics", Map.of("subjectId", subjectId.toString(), "title", topic)), 201);
        }
        UUID examId = createExam(createCategory(), unique("paper-export"), new ArrayList<>(List.of(subjectId)));
        byte[] bytes = Files.readAllBytes(FIXTURES.resolve(file));
        MockHttpServletResponse report = expect(mvc.perform(multipart("/api/admin/catalog/question-imports")
                .file(new MockMultipartFile("file", file, file.endsWith(".csv") ? "text/csv"
                        : "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes))
                .param("examId", examId.toString())
                .header("Authorization", "Bearer " + ADMIN)).andReturn().getResponse(), 201);
        assertThat((List<?>) read(report, "$.errors")).as(new String(bytes, StandardCharsets.UTF_8)).isEmpty();
        assertThat((Integer) read(report, "$.validRows")).isEqualTo(3);
    }
}
