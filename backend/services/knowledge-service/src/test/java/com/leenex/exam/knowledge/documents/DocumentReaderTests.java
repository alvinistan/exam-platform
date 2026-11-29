package com.leenex.exam.knowledge.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.leenex.exam.knowledge.jobs.PermanentJobFailure;
import com.leenex.exam.knowledge.materials.FileType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Reading PDF, Word, PowerPoint and image files into pages and a proposed structure (no database needed). */
class DocumentReaderTests {

    @TempDir
    Path dir;

    private final AtomicInteger progress = new AtomicInteger();

    private final ExtractedDocument.Context context = new ExtractedDocument.Context() {
        @Override
        public void progress(int done, int total) {
            progress.set(done);
        }

        @Override
        public boolean cancelled() {
            return false;
        }
    };

    private DocumentReader reader(boolean ocr, String ocrText) throws IOException {
        String command = ocr ? TestFiles.fakeTesseract(dir, ocrText).toString() : "tesseract";
        DocumentProperties p = new DocumentProperties(3000, 20, 300,
                new DocumentProperties.Ocr(ocr, command, List.of("eng"), 50, Duration.ofSeconds(20), 500));
        return new DocumentReader(p, new TesseractOcr(p));
    }

    private Path file(String name, byte[] bytes) throws IOException {
        Path f = dir.resolve(name);
        Files.write(f, bytes);
        return f;
    }

    private static final List<String> CELL_PAGE = List.of("Cells are the basic units of life in every living organism.",
            "A cell membrane surrounds the cytoplasm of every cell.");

    @Test
    void aPdfsBookmarksBecomeChaptersAndTopicsWithTheirPages() throws Exception {
        byte[] pdf = TestFiles.pdf(List.of(CELL_PAGE, CELL_PAGE, CELL_PAGE, CELL_PAGE), List.of(
                new TestFiles.Mark(1, "Chapter 1 Cell structure", 1),
                new TestFiles.Mark(2, "1.1 Eukaryotic cells", 2),
                new TestFiles.Mark(1, "Chapter 2 Biological molecules", 4)));
        ExtractedDocument doc = reader(false, "").read(file("book.pdf", pdf), FileType.PDF, context);

        assertThat(doc.pages()).hasSize(4);
        assertThat(doc.pages().getFirst().text()).contains("basic units of life");
        assertThat(doc.sections()).containsExactly(
                new ExtractedDocument.Section(1, "Chapter 1 Cell structure", 1, "OUTLINE"),
                new ExtractedDocument.Section(2, "1.1 Eukaryotic cells", 2, "OUTLINE"),
                new ExtractedDocument.Section(1, "Chapter 2 Biological molecules", 4, "OUTLINE"));
        assertThat(doc.warnings()).isEmpty();
        assertThat(progress.get()).isEqualTo(4);
    }

    @Test
    void withoutBookmarksHeadingsAreFoundInTheTextOnce() throws Exception {
        byte[] pdf = TestFiles.pdf(List.of(
                List.of("Contents", "Chapter 1 Cell structure ........ 3", "1.1 Eukaryotic cells ...... 4"),
                List.of("Chapter 1 Cell structure", "1.1 Eukaryotic cells", "Cells are the basic units of life."),
                List.of("Chapter 1 Cell structure", "1.2 Prokaryotic cells",
                        "1.3 Mitochondria release energy from glucose during respiration."),
                List.of("Chapter 2 Biological molecules", "2.1 Carbohydrates", "2.1.1 Monosaccharides",
                        "Glucose is a hexose sugar found in many foods.")), List.of());
        ExtractedDocument doc = reader(false, "").read(file("notes.pdf", pdf), FileType.PDF, context);

        assertThat(doc.sections()).extracting(ExtractedDocument.Section::level, ExtractedDocument.Section::title,
                        ExtractedDocument.Section::pageFrom)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(1, "Chapter 1 Cell structure", 2),
                        org.assertj.core.groups.Tuple.tuple(2, "1.1 Eukaryotic cells", 2),
                        org.assertj.core.groups.Tuple.tuple(2, "1.2 Prokaryotic cells", 3),
                        org.assertj.core.groups.Tuple.tuple(1, "Chapter 2 Biological molecules", 4),
                        org.assertj.core.groups.Tuple.tuple(2, "2.1 Carbohydrates", 4),
                        org.assertj.core.groups.Tuple.tuple(3, "2.1.1 Monosaccharides", 4));
    }

    @Test
    void aScannedPageIsReadByOcrOnlyWhenItHasNoText() throws Exception {
        byte[] pdf = TestFiles.pdf(List.of(CELL_PAGE, List.of()), List.of());
        ExtractedDocument doc = reader(true, "Text from the scanned page about chloroplasts")
                .read(file("scan.pdf", pdf), FileType.PDF, context);

        assertThat(doc.pages().get(0).ocr()).isFalse();
        assertThat(doc.pages().get(1).ocr()).isTrue();
        assertThat(doc.pages().get(1).text()).isEqualTo("Text from the scanned page about chloroplasts");
        assertThat(doc.ocrPages()).isEqualTo(1);
        assertThat(doc.unreadPages()).isZero();
    }

    @Test
    void withOcrOffAScannedPageIsReportedUnread() throws Exception {
        byte[] pdf = TestFiles.pdf(List.of(CELL_PAGE, List.of()), List.of());
        ExtractedDocument doc = reader(false, "").read(file("scan.pdf", pdf), FileType.PDF, context);

        assertThat(doc.unreadPages()).isEqualTo(1);
        assertThat(doc.warnings()).anyMatch(w -> w.contains("1 of 2 pages have no readable text")
                && w.contains("OCR is turned off"));
        assertThat(doc.warnings()).anyMatch(w -> w.startsWith("No chapters or topics were found"));
    }

    @Test
    void passwordProtectedAndDamagedPdfsFailWithAPlainReason() throws Exception {
        DocumentReader reader = reader(false, "");
        assertThatThrownBy(() -> reader.read(file("locked.pdf", TestFiles.lockedPdf()), FileType.PDF, context))
                .isInstanceOf(PermanentJobFailure.class)
                .hasMessageContaining("protected by a password");
        assertThatThrownBy(() -> reader.read(file("bad.pdf", "%PDF-1.4 not really".getBytes()), FileType.PDF, context))
                .isInstanceOf(PermanentJobFailure.class)
                .hasMessageContaining("couldn't be read");
    }

    @Test
    void readingStopsWhenCancelled() throws Exception {
        byte[] pdf = TestFiles.pdf(List.of(CELL_PAGE, CELL_PAGE), List.of());
        ExtractedDocument doc = reader(false, "").read(file("book.pdf", pdf), FileType.PDF,
                new ExtractedDocument.Context() {
                    @Override
                    public void progress(int done, int total) {
                    }

                    @Override
                    public boolean cancelled() {
                        return true;
                    }
                });
        assertThat(doc).isNull();
    }

    @Test
    void wordHeadingStylesBecomeTheStructure() throws Exception {
        byte[] docx = TestFiles.docx(List.of("1|Cell structure", "Cells are the basic units of life.",
                "2|Eukaryotic cells", "They have a nucleus.", "3|The nucleus", "It holds the DNA.",
                "1|Biological molecules", "Water is a polar molecule."));
        ExtractedDocument doc = reader(false, "").read(file("notes.docx", docx), FileType.DOCX, context);

        assertThat(doc.sections()).extracting(ExtractedDocument.Section::level, ExtractedDocument.Section::title)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(1, "Cell structure"),
                        org.assertj.core.groups.Tuple.tuple(2, "Eukaryotic cells"),
                        org.assertj.core.groups.Tuple.tuple(3, "The nucleus"),
                        org.assertj.core.groups.Tuple.tuple(1, "Biological molecules"));
        assertThat(String.join("\n", doc.pages().stream().map(ExtractedDocument.Page::text).toList()))
                .contains("They have a nucleus.", "Water is a polar molecule.");
        assertThat(doc.sections()).allMatch(s -> s.pageFrom() != null && s.pageFrom() <= doc.pages().size());
        assertThat(doc.warnings()).anyMatch(w -> w.startsWith("Word files have no fixed pages"));
    }

    @Test
    void slideTitlesBecomeTopicsAndRepeatedTitlesCountOnce() throws Exception {
        byte[] pptx = TestFiles.pptx(List.of("Osmosis", "Osmosis", "Diffusion", "Active transport"));
        ExtractedDocument doc = reader(false, "").read(file("slides.pptx", pptx), FileType.PPTX, context);

        assertThat(doc.pages()).hasSize(4);
        assertThat(doc.pages().get(2).text()).contains("Notes about Diffusion");
        assertThat(doc.sections()).extracting(ExtractedDocument.Section::title, ExtractedDocument.Section::pageFrom)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("Osmosis", 1),
                        org.assertj.core.groups.Tuple.tuple("Diffusion", 3),
                        org.assertj.core.groups.Tuple.tuple("Active transport", 4));
        assertThat(doc.sections()).allMatch(s -> s.level() == 2 && s.origin().equals("SLIDE"));
    }

    @Test
    void controlCharactersNeverReachTheDatabase() {
        assertThat(Text.clean("Cell\u0000 wall\u0007\r\n\n\n\nmembrane  \t here")).isEqualTo("Cell wall\n\nmembrane here");
        assertThat(Text.title("  1.2\n\tEukaryotic   cells ")).isEqualTo("1.2 Eukaryotic cells");
    }
}
