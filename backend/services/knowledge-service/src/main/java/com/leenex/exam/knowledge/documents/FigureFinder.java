package com.leenex.exam.knowledge.documents;

import com.leenex.exam.knowledge.materials.DocumentStorage;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Finds a PDF book's figures: on each page with exactly one caption ("Figure 4.7 …" or "FIGURE 4.7 …" at the start of
 * a line), the largest picture on that page is the figure. Pages with several captions are left out, because which
 * picture belongs to which caption can't be told reliably. Pictures are stored as PNG (JPEG for a photo too big as PNG),
 * at most {@link #MAX_SIDE} pixels on their longest side and under 2 MB. No AI is used. Runs once per file version.
 */
@Component
public class FigureFinder {

    private static final Logger log = LoggerFactory.getLogger(FigureFinder.class);
    static final int MAX_SIDE = 1400;
    /** Below the question bank's 2 MB picture limit. */
    static final int MAX_BYTES = 1_900_000;
    static final int MIN_WIDTH = 250;
    static final int MIN_HEIGHT = 150;
    static final int MAX_SENTENCES = 3;
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+(?=[A-Z(])");
    static final Pattern CAPTION = Pattern.compile("(?m)^\\s*(?:FIGURE|Figure|Fig\\.)\\s+(\\d{1,3}(?:\\.\\d{1,3}){0,2}[a-z]?)[.:]?\\s+(\\S.*)$");

    public record Caption(String label, String text) {
    }

    private final JdbcClient jdbc;
    private final DocumentStorage storage;

    public FigureFinder(JdbcClient jdbc, DocumentStorage storage) {
        this.jdbc = jdbc;
        this.storage = storage;
    }

    /** Finds and stores the figures of a PDF version, unless that was done already. Returns how many it has. */
    public int find(UUID versionId, BooleanSupplier cancelled) throws IOException {
        record Version(String storageKey, String fileType, boolean done) {
        }
        Version v = jdbc.sql("SELECT storage_key, file_type, figures_found_at IS NOT NULL AS done FROM material_version WHERE id = :v")
                .param("v", versionId)
                .query((rs, i) -> new Version(rs.getString("storage_key"), rs.getString("file_type"), rs.getBoolean("done")))
                .single();
        if (v.done() || !"PDF".equals(v.fileType())) {
            markDone(versionId);
            return count(versionId);
        }
        Map<Integer, String> pages = new java.util.HashMap<>();
        jdbc.sql("SELECT page_no, text FROM document_page WHERE version_id = :v AND text ~ '(FIGURE|Figure|Fig\\.) [0-9]'")
                .param("v", versionId).query((rs, i) -> pages.put(rs.getInt("page_no"), rs.getString("text"))).list();
        Path copy = Files.createTempFile("figures-", ".pdf");
        int found = 0;
        try {
            try (InputStream in = storage.open(v.storageKey()).orElseThrow(() -> new IOException("The file is missing."))) {
                Files.copy(in, copy, StandardCopyOption.REPLACE_EXISTING);
            }
            try (PDDocument pdf = Loader.loadPDF(copy.toFile())) {
                for (Map.Entry<Integer, String> page : pages.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
                    if (cancelled.getAsBoolean()) {
                        return found;
                    }
                    List<Caption> captions = captions(page.getValue());
                    if (captions.size() != 1 || page.getKey() > pdf.getNumberOfPages()) {
                        continue;
                    }
                    try {
                        BufferedImage image = largestImage(pdf.getPage(page.getKey() - 1));
                        if (image != null && save(versionId, page.getKey(), captions.getFirst(), image)) {
                            found++;
                        }
                    } catch (IOException | RuntimeException e) {
                        log.info("Figure on page {} of version {} skipped: {}", page.getKey(), versionId, e.toString());
                    }
                }
            }
        } finally {
            Files.deleteIfExists(copy);
        }
        markDone(versionId);
        return count(versionId);
    }

    /** Captions on a page, in order: the label and the caption, up to a blank line or the next caption (see trimmed). */
    public static List<Caption> captions(String pageText) {
        List<Caption> out = new ArrayList<>();
        String page = pageText == null ? "" : pageText;
        List<int[]> starts = new ArrayList<>(); // where each caption's label and text begin
        Matcher m = CAPTION.matcher(page);
        while (m.find()) {
            starts.add(new int[] {m.start(), m.start(1), m.end(1), m.start(2)});
        }
        for (int i = 0; i < starts.size(); i++) {
            int[] at = starts.get(i);
            String label = page.substring(at[1], at[2]);
            int blank = page.indexOf("\n\n", at[3]);
            int end = Math.min(blank < 0 ? page.length() : blank, i + 1 < starts.size() ? starts.get(i + 1)[0] : page.length());
            String text = trimmed(page.substring(at[3], end).replaceAll("\\s+", " ").strip());
            if (text.length() >= 10 && out.stream().noneMatch(c -> c.label().equals(label))) {
                out.add(new Caption(label, text));
            }
        }
        return out;
    }

    /**
     * The caption alone: up to a "(credit: …)" note, else at most {@link #MAX_SENTENCES} sentences and 600 characters,
     * because page text often runs straight on from a caption into the body text.
     */
    static String trimmed(String text) {
        int credit = text.toLowerCase(java.util.Locale.ROOT).indexOf("(credit");
        if (credit > 0) {
            text = text.substring(0, credit).strip();
        }
        Matcher end = SENTENCE_END.matcher(text);
        int sentences = 0;
        while (end.find()) {
            if (++sentences == MAX_SENTENCES) {
                text = text.substring(0, end.start()).strip();
                break;
            }
        }
        if (text.length() > 600) {
            int cut = text.lastIndexOf(' ', 600);
            text = text.substring(0, cut < 300 ? 600 : cut).strip();
        }
        return text;
    }

    private static BufferedImage largestImage(PDPage page) throws IOException {
        PDResources resources = page.getResources();
        if (resources == null) {
            return null;
        }
        PDImageXObject best = null;
        for (COSName name : resources.getXObjectNames()) {
            PDXObject x = resources.getXObject(name);
            if (x instanceof PDImageXObject img && img.getWidth() >= MIN_WIDTH && img.getHeight() >= MIN_HEIGHT
                    && (best == null || (long) img.getWidth() * img.getHeight() > (long) best.getWidth() * best.getHeight())) {
                best = img;
            }
        }
        return best == null ? null : best.getImage();
    }

    private boolean save(UUID versionId, int pageNo, Caption caption, BufferedImage source) throws IOException {
        BufferedImage image = scaled(source, MAX_SIDE);
        Encoded file = encode(image);
        while (file.bytes().length > MAX_BYTES && Math.max(image.getWidth(), image.getHeight()) > 400) {
            image = scaled(image, (int) (Math.max(image.getWidth(), image.getHeight()) * 0.75));
            file = encode(image);
        }
        if (file.bytes().length > MAX_BYTES) {
            return false;
        }
        String key = HexFormat.of().formatHex(randomBytes()) + file.extension();
        try (DocumentStorage.Staged staged = storage.stage(new ByteArrayInputStream(file.bytes()), Long.MAX_VALUE)) {
            storage.keep(staged, key);
        }
        int rows = jdbc.sql("""
                        INSERT INTO document_figure (id, version_id, page_no, label, caption, storage_key, content_type, width, height)
                        VALUES (:id, :v, :page, :label, :caption, :key, :type, :w, :h)
                        ON CONFLICT (version_id, label) DO NOTHING""")
                .param("id", UUID.randomUUID()).param("v", versionId).param("page", pageNo).param("label", caption.label())
                .param("caption", caption.text()).param("key", key).param("type", file.contentType()).param("w", image.getWidth()).param("h", image.getHeight())
                .update();
        if (rows == 0) {
            storage.remove(key);
        }
        return rows == 1;
    }

    record Encoded(byte[] bytes, String contentType, String extension) {
    }

    /** PNG for drawings; a photo too big as PNG becomes a JPEG (quality 0.85). */
    static Encoded encode(BufferedImage image) throws IOException {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", png)) {
            throw new IOException("PNG writer missing");
        }
        if (png.size() <= MAX_BYTES) {
            return new Encoded(png.toByteArray(), "image/png", ".png");
        }
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream jpg = new ByteArrayOutputStream();
        try (ImageOutputStream out = ImageIO.createImageOutputStream(jpg)) {
            ImageWriteParam p = writer.getDefaultWriteParam();
            p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            p.setCompressionQuality(0.85f);
            writer.setOutput(out);
            writer.write(null, new IIOImage(image, null, null), p);
        } finally {
            writer.dispose();
        }
        return new Encoded(jpg.toByteArray(), "image/jpeg", ".jpg");
    }

    private static BufferedImage scaled(BufferedImage source, int maxSide) {
        int w = source.getWidth();
        int h = source.getHeight();
        double factor = Math.min(1.0, (double) maxSide / Math.max(w, h));
        int nw = Math.max(1, (int) Math.round(w * factor));
        int nh = Math.max(1, (int) Math.round(h * factor));
        BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, nw, nh);
        g.drawImage(source, 0, 0, nw, nh, null);
        g.dispose();
        return out;
    }

    private void markDone(UUID versionId) {
        jdbc.sql("UPDATE material_version SET figures_found_at = coalesce(figures_found_at, now()) WHERE id = :v")
                .param("v", versionId).update();
    }

    private int count(UUID versionId) {
        return jdbc.sql("SELECT count(*) FROM document_figure WHERE version_id = :v").param("v", versionId)
                .query(Integer.class).single();
    }

    private static byte[] randomBytes() {
        byte[] b = new byte[16];
        ThreadLocalRandom.current().nextBytes(b);
        return b;
    }
}
