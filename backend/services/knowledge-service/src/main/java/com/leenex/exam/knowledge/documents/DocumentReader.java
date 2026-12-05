package com.leenex.exam.knowledge.documents;

import com.leenex.exam.knowledge.jobs.PermanentJobFailure;
import com.leenex.exam.knowledge.materials.FileType;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.io.RandomAccessReadBufferedFile;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.springframework.stereotype.Component;

/**
 * Reads a material file into pages of text and a proposed structure (spec 5.2, steps 5–10).
 *
 * <ul>
 *   <li>PDF: text page by page; OCR only for pages without a text layer. Structure from the bookmarks if there are
 *       at least two, otherwise from headings in the text.</li>
 *   <li>Word: headings from the "Heading 1/2/3" styles; text in parts of about 3,000 characters.</li>
 *   <li>PowerPoint: one page per slide; slide titles become topics.</li>
 *   <li>Images: one page, read by OCR when it's available.</li>
 * </ul>
 * The file's content is data: nothing in it is followed as an instruction.
 */
@Component
public class DocumentReader {

    private final DocumentProperties properties;
    private final TesseractOcr ocr;

    public DocumentReader(DocumentProperties properties, TesseractOcr ocr) {
        this.properties = properties;
        this.ocr = ocr;
    }

    public ExtractedDocument read(Path file, FileType type, ExtractedDocument.Context context) {
        try {
            return switch (type) {
                case PDF -> pdf(file, context);
                case DOCX -> docx(file, context);
                case PPTX -> pptx(file, context);
                case PNG, JPEG, WEBP -> image(file, context);
            };
        } catch (PermanentJobFailure e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new PermanentJobFailure("The file couldn't be read. It may be damaged. (" + e.getClass().getSimpleName() + ")");
        }
    }

    // ---- PDF ----

    private ExtractedDocument pdf(Path file, ExtractedDocument.Context context) throws IOException {
        // Large books: PDFBox keeps its working data in a temporary file, not in memory.
        try (PDDocument doc = Loader.loadPDF(new RandomAccessReadBufferedFile(file.toFile()), "", null, null,
                IOUtils.createTempFileOnlyStreamCache())) {
            int total = doc.getNumberOfPages();
            if (total == 0) {
                throw new PermanentJobFailure("The PDF has no pages.");
            }
            if (total > properties.maxPages()) {
                throw new PermanentJobFailure("The PDF has " + total + " pages; the most that can be read is "
                        + properties.maxPages() + ". Split it into parts.");
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            PDFRenderer renderer = null;
            List<ExtractedDocument.Page> pages = new ArrayList<>(total);
            int ocrPages = 0;
            int unread = 0;
            int scansSkipped = 0;
            for (int n = 1; n <= total; n++) {
                if (context.cancelled()) {
                    return null;
                }
                stripper.setStartPage(n);
                stripper.setEndPage(n);
                String text = Text.clean(stripper.getText(doc));
                boolean fromOcr = false;
                if (text.length() < properties.minTextChars()) {
                    if (ocr.available() && ocrPages < ocr.maxPages()) {
                        if (renderer == null) {
                            renderer = new PDFRenderer(doc);
                        }
                        BufferedImage image = renderer.renderImageWithDPI(n - 1, ocr.dpi(), ImageType.GRAY);
                        Optional<String> read = ocr.read(image);
                        if (read.isPresent() && read.get().length() >= properties.minTextChars()) {
                            text = read.get();
                            fromOcr = true;
                            ocrPages++;
                        }
                    } else if (ocr.available()) {
                        scansSkipped++;
                    }
                    if (!fromOcr && text.isEmpty()) {
                        unread++;
                    }
                }
                pages.add(new ExtractedDocument.Page(n, text, fromOcr));
                context.progress(n, total);
            }
            List<ExtractedDocument.Section> sections = outline(doc);
            if (sections.size() < 2) {
                sections = Headings.find(pages);
            }
            List<String> warnings = new ArrayList<>();
            if (unread > 0) {
                warnings.add(unread == total
                        ? "No text was found on any page." + (ocr.available() ? "" : " The file looks scanned and OCR is turned off.")
                        : unread + " of " + total + " pages have no readable text"
                                + (ocr.available() ? "." : " (OCR is turned off, so scanned pages can't be read)."));
            }
            if (scansSkipped > 0) {
                warnings.add(scansSkipped + " scanned pages were not OCR'd: the limit is " + ocr.maxPages() + " per file.");
            }
            if (sections.isEmpty()) {
                warnings.add("No chapters or topics were found. Add them by hand if this material needs them.");
            }
            return new ExtractedDocument(pages, sections, warnings, ocrPages, unread);
        } catch (InvalidPasswordException e) {
            throw new PermanentJobFailure("The PDF is protected by a password. Upload a copy without one.");
        }
    }

    /** The PDF's bookmarks, three levels deep at most, with the page each one points to. */
    private static List<ExtractedDocument.Section> outline(PDDocument doc) {
        List<ExtractedDocument.Section> out = new ArrayList<>();
        PDDocumentOutline root = doc.getDocumentCatalog().getDocumentOutline();
        if (root != null) {
            walk(doc, root, 1, out);
        }
        return out;
    }

    private static void walk(PDDocument doc, PDOutlineNode node, int level, List<ExtractedDocument.Section> out) {
        if (level > 3 || out.size() >= 2000) {
            return;
        }
        for (PDOutlineItem item : node.children()) {
            String title = Text.title(item.getTitle());
            if (title != null) {
                out.add(new ExtractedDocument.Section(level, title, page(doc, item), "OUTLINE"));
            }
            walk(doc, item, level + 1, out);
        }
    }

    private static Integer page(PDDocument doc, PDOutlineItem item) {
        try {
            PDPage page = item.findDestinationPage(doc);
            int index = page == null ? -1 : doc.getPages().indexOf(page);
            return index < 0 ? null : index + 1;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    // ---- Word ----

    private ExtractedDocument docx(Path file, ExtractedDocument.Context context) throws IOException {
        try (InputStream in = Files.newInputStream(file); XWPFDocument doc = new XWPFDocument(in)) {
            List<ExtractedDocument.Section> sections = new ArrayList<>();
            List<ExtractedDocument.Page> pages = new ArrayList<>();
            StringBuilder part = new StringBuilder();
            List<IBodyElement> body = doc.getBodyElements();
            for (int i = 0; i < body.size(); i++) {
                if (context.cancelled()) {
                    return null;
                }
                IBodyElement element = body.get(i);
                String text;
                if (element instanceof XWPFParagraph p) {
                    text = p.getText();
                    int level = headingLevel(doc, p);
                    String title = level > 0 ? Text.title(text) : null;
                    if (title != null) {
                        // A heading starts a new part, so its "page" is where its text begins.
                        if (part.length() > 0) {
                            pages.add(new ExtractedDocument.Page(pages.size() + 1, Text.clean(part.toString()), false));
                            part.setLength(0);
                        }
                        sections.add(new ExtractedDocument.Section(level, title, pages.size() + 1, "HEADING"));
                    }
                } else if (element instanceof XWPFTable t) {
                    text = t.getText();
                } else {
                    continue;
                }
                part.append(text).append('\n');
                if (part.length() >= properties.partChars()) {
                    pages.add(new ExtractedDocument.Page(pages.size() + 1, Text.clean(part.toString()), false));
                    part.setLength(0);
                }
                if (pages.size() > properties.maxPages()) {
                    throw new PermanentJobFailure("The document is too long to read. Split it into parts.");
                }
                context.progress(i + 1, body.size());
            }
            if (part.length() > 0 || pages.isEmpty()) {
                pages.add(new ExtractedDocument.Page(pages.size() + 1, Text.clean(part.toString()), false));
            }
            List<String> warnings = new ArrayList<>();
            warnings.add("Word files have no fixed pages: “pages” here are parts of about "
                    + properties.partChars() + " characters, starting at each heading.");
            if (sections.isEmpty()) {
                warnings.add("No headings were found. Use Word's Heading 1, 2 and 3 styles, or add chapters by hand.");
            }
            int unread = (int) pages.stream().filter(p -> p.text().isEmpty()).count();
            return new ExtractedDocument(pages, sections, warnings, 0, unread);
        }
    }

    /** Heading 1/2/3 (or Title) by style name, or 0. */
    private static int headingLevel(XWPFDocument doc, XWPFParagraph p) {
        String styleId = p.getStyleID();
        if (styleId == null) {
            return 0;
        }
        XWPFStyle style = doc.getStyles() == null ? null : doc.getStyles().getStyle(styleId);
        String name = (style == null || style.getName() == null ? styleId : style.getName()).toLowerCase(java.util.Locale.ROOT)
                .replace(" ", "");
        return switch (name) {
            case "title", "heading1" -> 1;
            case "heading2" -> 2;
            case "heading3" -> 3;
            default -> 0;
        };
    }

    // ---- PowerPoint ----

    private ExtractedDocument pptx(Path file, ExtractedDocument.Context context) throws IOException {
        try (InputStream in = Files.newInputStream(file); XMLSlideShow show = new XMLSlideShow(in)) {
            List<XSLFSlide> slides = show.getSlides();
            if (slides.size() > properties.maxPages()) {
                throw new PermanentJobFailure("The presentation has too many slides to read. Split it into parts.");
            }
            List<ExtractedDocument.Page> pages = new ArrayList<>();
            List<ExtractedDocument.Section> sections = new ArrayList<>();
            String lastTitle = null;
            for (int i = 0; i < slides.size(); i++) {
                if (context.cancelled()) {
                    return null;
                }
                XSLFSlide slide = slides.get(i);
                StringBuilder text = new StringBuilder();
                for (XSLFShape shape : slide.getShapes()) {
                    if (shape instanceof XSLFTextShape t) {
                        text.append(t.getText()).append('\n');
                    }
                }
                pages.add(new ExtractedDocument.Page(i + 1, Text.clean(text.toString()), false));
                String title = Text.title(slide.getTitle());
                // Several slides in a row with the same title are one topic.
                if (title != null && (lastTitle == null || !Text.key(title).equals(Text.key(lastTitle)))) {
                    sections.add(new ExtractedDocument.Section(2, title, i + 1, "SLIDE"));
                }
                if (title != null) {
                    lastTitle = title;
                }
                context.progress(i + 1, slides.size());
            }
            List<String> warnings = new ArrayList<>();
            if (sections.isEmpty()) {
                warnings.add("No slide titles were found. Add topics by hand if this material needs them.");
            }
            int unread = (int) pages.stream().filter(p -> p.text().isEmpty()).count();
            return new ExtractedDocument(pages, sections, warnings, 0, unread);
        }
    }

    // ---- Images ----

    private ExtractedDocument image(Path file, ExtractedDocument.Context context) throws IOException {
        List<String> warnings = new ArrayList<>();
        String text = "";
        boolean fromOcr = false;
        if (ocr.available()) {
            BufferedImage image = ImageIO.read(file.toFile());
            Optional<String> read = image == null ? ocr.read(file) : ocr.read(image);
            if (read.isPresent()) {
                text = read.get();
                fromOcr = !text.isEmpty();
            }
        } else {
            warnings.add("OCR is turned off, so text in the picture wasn't read.");
        }
        context.progress(1, 1);
        return new ExtractedDocument(List.of(new ExtractedDocument.Page(1, text, fromOcr)), List.of(), warnings,
                fromOcr ? 1 : 0, text.isEmpty() ? 1 : 0);
    }
}
