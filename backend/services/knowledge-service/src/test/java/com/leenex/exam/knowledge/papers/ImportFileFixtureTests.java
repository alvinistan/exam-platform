package com.leenex.exam.knowledge.papers;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

/**
 * The export writes exactly the files in {@code contracts/fixtures/}, which catalog-service's
 * PastPaperExportImportTests imports through the real question import. Together they prove an exported file imports
 * without errors. Regenerate with {@code -DwriteFixtures=true} after a deliberate change, and commit both files.
 */
class ImportFileFixtureTests {

    static final Path DIR = Path.of("../../../contracts/fixtures");

    static PaperStore.Question q(int n, String question, List<String> options, String type, String correct, String topic,
            boolean figure) {
        return new PaperStore.Question(UUID.randomUUID(), UUID.randomUUID(), n, 1, 1, question, options, type, correct,
                "MARK_SCHEME", "RULES", figure, topic, null, null, "MEDIUM", 90, List.of(), PaperStore.Review.APPROVED,
                null, null, 0);
    }

    static List<List<String>> rows() {
        PaperStore.Extraction e = new PaperStore.Extraction(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "Paper", 1, null, null, null, UUID.randomUUID(), PaperStore.Method.RULES, PaperStore.Status.COMPLETED, null,
                "Science", "Topics", "O/L 2024 Science Paper I", null, List.of(), null, null, Instant.EPOCH, null, 0);
        List<List<String>> rows = new ArrayList<>();
        for (PaperStore.Question q : List.of(
                q(1, "Which gas is released by photosynthesis?", List.of("carbon dioxide", "oxygen", "nitrogen", "methane"),
                        "SINGLE", "B", "Photosynthesis", false),
                q(2, "Which of these are \"noble\" gases, at room temperature?\nChoose two.",
                        List.of("helium", "neon", "oxygen", "nitrogen", "chlorine"), "MULTI", "A,B", "Structure of matter", false),
                q(3, "The diagram shows a circuit. What is the current?", List.of("1 A", "2 A", "3 A", "4 A"), "SINGLE", "C",
                        "Current electricity", true))) {
            assertThat(ImportRules.problems(q)).isEmpty();
            rows.add(ImportRules.row(e, q));
        }
        return rows;
    }

    @Test
    void theExportWritesTheSharedFixtureFiles() throws Exception {
        byte[] csv = ImportFileWriter.csv(rows());
        if (Boolean.getBoolean("writeFixtures")) {
            Files.write(DIR.resolve("past-paper-export.csv"), csv);
            Files.write(DIR.resolve("past-paper-export.xlsx"), ImportFileWriter.xlsx(rows()));
        }
        assertThat(csv).isEqualTo(Files.readAllBytes(DIR.resolve("past-paper-export.csv")));
        try (InputStream in = Files.newInputStream(DIR.resolve("past-paper-export.xlsx"));
                XSSFWorkbook wb = new XSSFWorkbook(in)) {
            List<List<String>> read = new ArrayList<>();
            for (Row r : wb.getSheet("Questions")) {
                List<String> cells = new ArrayList<>();
                for (int i = 0; i < ImportRules.COLUMNS.size(); i++) {
                    cells.add(r.getCell(i) == null ? "" : r.getCell(i).getStringCellValue());
                }
                read.add(cells);
            }
            List<List<String>> expected = new ArrayList<>(List.of(ImportRules.COLUMNS));
            expected.addAll(rows());
            assertThat(read).isEqualTo(expected);
        }
    }
}
