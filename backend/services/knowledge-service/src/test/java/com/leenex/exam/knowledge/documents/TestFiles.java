package com.leenex.exam.knowledge.documents;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.poi.xslf.usermodel.SlideLayout;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFSlideLayout;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;

/** Builds small real PDF, Word and PowerPoint files for tests, and a stand-in for the tesseract program. */
public final class TestFiles {

    private TestFiles() {
    }

    /** A bookmark: level 1–3, title, page (1-based). */
    public record Mark(int level, String title, int page) {
    }

    /**
     * A PDF with one page per entry of {@code pages} (each a list of lines; an empty list makes a page with no
     * text at all, like a scan) and the given bookmarks. A line {@value #PICTURE} isn't written: it puts a 300×200
     * picture on the page instead, as books have figures.
     */
    public static final String PICTURE = "[picture]";

    public static byte[] pdf(List<List<String>> pages, List<Mark> bookmarks) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (List<String> lines : pages) {
                PDPage page = new PDPage();
                doc.addPage(page);
                if (lines.isEmpty()) {
                    continue;
                }
                try (PDPageContentStream c = new PDPageContentStream(doc, page)) {
                    c.beginText();
                    c.setFont(font, 12);
                    c.setLeading(16);
                    c.newLineAtOffset(60, 740);
                    for (String line : lines) {
                        if (!line.equals(PICTURE)) {
                            c.showText(line);
                            c.newLine();
                        }
                    }
                    c.endText();
                    if (lines.contains(PICTURE)) {
                        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(300, 200,
                                java.awt.image.BufferedImage.TYPE_INT_RGB);
                        java.awt.Graphics2D g = img.createGraphics();
                        g.setColor(new java.awt.Color(40 + doc.getNumberOfPages() * 20, 140, 90));
                        g.fillRect(0, 0, 300, 200);
                        g.dispose();
                        c.drawImage(org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(doc, img),
                                60, 300, 300, 200);
                    }
                }
            }
            if (!bookmarks.isEmpty()) {
                PDDocumentOutline outline = new PDDocumentOutline();
                doc.getDocumentCatalog().setDocumentOutline(outline);
                PDOutlineItem[] last = new PDOutlineItem[4];
                for (Mark m : bookmarks) {
                    PDOutlineItem item = new PDOutlineItem();
                    item.setTitle(m.title());
                    item.setDestination(doc.getPage(m.page() - 1));
                    if (m.level() == 1) {
                        outline.addLast(item);
                    } else {
                        last[m.level() - 1].addLast(item);
                    }
                    last[m.level()] = item;
                }
            }
            return save(doc);
        }
    }

    /** A PDF that needs a password to open. */
    public static byte[] lockedPdf() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner-secret", "user-secret",
                    new AccessPermission());
            policy.setEncryptionKeyLength(128);
            doc.protect(policy);
            return save(doc);
        }
    }

    private static byte[] save(PDDocument doc) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        doc.save(out);
        return out.toByteArray();
    }

    /** A Word file: each entry is "1|Heading", "2|Heading", "3|Heading" or plain body text. */
    public static byte[] docx(List<String> paragraphs) throws IOException {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String p : paragraphs) {
                XWPFParagraph para = doc.createParagraph();
                if (p.matches("[123]\\|.*")) {
                    para.setStyle("Heading" + p.charAt(0));
                    para.createRun().setText(p.substring(2));
                } else {
                    para.createRun().setText(p);
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    /** A PowerPoint file with one slide per title (and a line of body text each). */
    public static byte[] pptx(List<String> titles) throws IOException {
        try (XMLSlideShow show = new XMLSlideShow()) {
            XSLFSlideLayout layout = show.getSlideMasters().getFirst().getLayout(SlideLayout.TITLE_AND_CONTENT);
            for (String title : titles) {
                XSLFSlide slide = show.createSlide(layout);
                XSLFTextShape titleShape = slide.getPlaceholder(0);
                titleShape.setText(title);
                slide.getPlaceholder(1).setText("Notes about " + title);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            show.write(out);
            return out.toByteArray();
        }
    }

    /**
     * A stand-in for the tesseract program: answers {@code --version}, and for an image prints {@code text}. Lets the
     * OCR path be tested without installing Tesseract.
     */
    public static Path fakeTesseract(Path dir, String text) throws IOException {
        Path script = dir.resolve("fake-tesseract.sh");
        Files.writeString(script, """
                #!/bin/sh
                if [ "$1" = "--version" ]; then echo "tesseract 5.0.0 (test stand-in)"; exit 0; fi
                printf '%s\\n' "%s"
                """.formatted("%s", text.replace("\"", "")), StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
        return script;
    }
}
