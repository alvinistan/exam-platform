package com.leenex.exam.content.media;

import com.leenex.exam.content.support.AuditLog;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Lesson media (DESIGN §3.6, ADR-012 design). Uploads are identified by their bytes, never by name or declared type.
 * Images are decoded with a size limit and re-encoded, so the stored file is a fresh PNG or JPEG with nothing hidden in
 * it. PDFs (downloads) are refused when they carry active content, and are served only as attachments. Files are
 * served through short-lived signed URLs. Each file belongs to one category; rights and review are recorded per file,
 * and publishing (Phase 9) refuses files that are unchecked or of unknown rights.
 */
@Service
public class LessonMediaService {

    private static final Logger log = LoggerFactory.getLogger(LessonMediaService.class);

    public static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;
    public static final int MAX_PDF_BYTES = 10 * 1024 * 1024;
    static final int MAX_SIDE = 4096;
    static final Set<String> RIGHTS = Set.of("OWNED", "LICENSED", "CC_BY", "CC_BY_SA", "CC_BY_NC_SA", "PUBLIC_DOMAIN",
            "UNKNOWN");
    private static final Pattern KNOWLEDGE_ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,59}$");
    /** PDF names that run something when the file is opened; such files are refused. */
    private static final Pattern ACTIVE_PDF = Pattern.compile("/(JavaScript|JS|Launch|EmbeddedFiles?|RichMedia|XFA)\\b");

    public record Media(String key, UUID categoryId, String contentType, int sizeBytes, Integer width, Integer height,
                        String fileName, String altText, String caption, String attribution, String rightsStatus,
                        String licenceNote, List<String> knowledgeIds, String reviewStatus, int usedBy, int version,
                        OffsetDateTime createdAt, String url) {

        /** Publishing (Phase 9) needs every file it uses to be checked and of known rights. */
        public boolean publishable() {
            return "CHECKED".equals(reviewStatus) && !"UNKNOWN".equals(rightsStatus);
        }
    }

    public record Page(List<Media> items, int total) {
    }

    public record MediaInput(String altText, String caption, String attribution, String rightsStatus,
                             String licenceNote, List<String> knowledgeIds, String reviewStatus, Integer version) {
    }

    public record File(String contentType, byte[] bytes, String fileName) {
    }

    private final JdbcClient jdbc;
    private final LessonMediaStorage storage;
    private final AuditLog audit;
    private final Clock clock;
    private final LessonMediaProperties properties;
    private final byte[] signingKey;

    public LessonMediaService(JdbcClient jdbc, LessonMediaStorage storage, AuditLog audit, Clock clock,
                              LessonMediaProperties properties) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.audit = audit;
        this.clock = clock;
        this.properties = properties;
        this.signingKey = signingKey(properties);
    }

    // --- upload -----------------------------------------------------------------------------------------------------

    @Transactional
    public Media upload(UUID categoryId, byte[] bytes, String originalName, UUID actor) {
        boolean learning = jdbc.sql("SELECT EXISTS (SELECT 1 FROM category_learning WHERE category_id = :c)")
                .param("c", categoryId).query(Boolean.class).single();
        if (!learning) {
            throw new ApiException(ProblemCode.NOT_FOUND, "This category doesn't have Learning.");
        }
        if (bytes.length == 0 || bytes.length > MAX_PDF_BYTES) {
            throw invalid("Files can be at most 10 MB (images 5 MB).");
        }
        String format = sniff(bytes).orElseThrow(() -> invalid("Upload a PNG, JPEG or WebP image, or a PDF."));
        String key;
        String contentType;
        byte[] stored;
        Integer width = null;
        Integer height = null;
        String fileName = null;
        if ("pdf".equals(format)) {
            checkPdf(bytes);
            stored = bytes;
            contentType = "application/pdf";
            key = random() + ".pdf";
            fileName = fileName(originalName, "document.pdf");
        } else {
            if (bytes.length > MAX_IMAGE_BYTES) {
                throw invalid("Images can be at most 5 MB.");
            }
            BufferedImage image = decode(bytes, format);
            boolean png = image.getColorModel().hasAlpha() || !"jpeg".equals(format);
            stored = encode(image, png ? "png" : "jpg");
            if (stored.length > MAX_IMAGE_BYTES) {
                throw invalid("This image is too large once cleaned. Use a smaller image or a JPEG.");
            }
            contentType = png ? "image/png" : "image/jpeg";
            key = random() + (png ? ".png" : ".jpg");
            width = image.getWidth();
            height = image.getHeight();
            fileName = fileName(originalName, null);
        }
        storage.put(key, stored);
        // the file goes again if the row doesn't commit
        String written = key;
        afterRollback(() -> storage.delete(written));
        jdbc.sql("""
                INSERT INTO media_asset (key, category_id, content_type, size_bytes, sha256, width, height, file_name,
                                         uploaded_by, updated_by)
                VALUES (:key, :c, :type, :size, :sha, :w, :h, :name, :actor, :actor)""")
                .param("key", key).param("c", categoryId).param("type", contentType).param("size", stored.length)
                .param("sha", sha256(stored)).param("w", width).param("h", height).param("name", fileName)
                .param("actor", actor).update();
        audit.record(actor, "LESSON_MEDIA_UPLOADED", "LESSON_MEDIA", key,
                Map.of("type", contentType, "bytes", stored.length));
        return get(key);
    }

    // --- library ----------------------------------------------------------------------------------------------------

    /** A category's files, newest first. {@code kind} is IMAGE, PDF or null; {@code query} matches names and text. */
    public Page list(UUID categoryId, String kind, String query, int page, int size) {
        int limit = Math.max(1, Math.min(size, 100));
        int offset = Math.max(0, page) * limit;
        StringBuilder where = new StringBuilder(" WHERE m.category_id = :c");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("c", categoryId);
        if ("IMAGE".equals(kind)) {
            where.append(" AND m.content_type <> 'application/pdf'");
        } else if ("PDF".equals(kind)) {
            where.append(" AND m.content_type = 'application/pdf'");
        }
        if (query != null && !query.isBlank()) {
            where.append(" AND (m.file_name ILIKE :q OR m.alt_text ILIKE :q OR m.caption ILIKE :q"
                    + " OR m.attribution ILIKE :q OR :exact = ANY (m.knowledge_ids))");
            params.put("q", "%" + query.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
            params.put("exact", query.strip());
        }
        int total = jdbc.sql("SELECT count(*) FROM media_asset m" + where).params(params).query(Integer.class).single();
        List<Media> items = jdbc.sql(SELECT + where + " ORDER BY m.created_at DESC, m.key LIMIT :limit OFFSET :offset")
                .params(params).param("limit", limit).param("offset", offset).query(this::row).list();
        return new Page(items, total);
    }

    public Media get(String key) {
        return find(key).orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Media not found."));
    }

    public Optional<Media> find(String key) {
        if (key == null || !LessonMediaStorage.KEY.matcher(key).matches()) {
            return Optional.empty();
        }
        return jdbc.sql(SELECT + " WHERE m.key = :key").param("key", key).query(this::row).optional();
    }

    /** The files with these keys that belong to {@code categoryId}, by key. */
    public Map<String, Media> byKeys(UUID categoryId, Collection<String> keys) {
        Map<String, Media> found = new LinkedHashMap<>();
        if (keys.isEmpty()) {
            return found;
        }
        jdbc.sql(SELECT + " WHERE m.category_id = :c AND m.key IN (:keys)")
                .param("c", categoryId).param("keys", List.copyOf(keys)).query(this::row).list()
                .forEach(m -> found.put(m.key(), m));
        return found;
    }

    @Transactional
    public Media update(String key, MediaInput in, UUID actor) {
        Media current = lock(key);
        if (in.version() == null || in.version() != current.version()) {
            throw new ApiException(ProblemCode.CONFLICT, "Someone else changed this file's details. Reload to see them.");
        }
        String rights = in.rightsStatus() == null ? current.rightsStatus() : in.rightsStatus();
        if (!RIGHTS.contains(rights)) {
            throw invalid("Choose who owns this file, or Unknown.");
        }
        String review = in.reviewStatus() == null ? current.reviewStatus() : in.reviewStatus();
        if (!"CHECKED".equals(review) && !"UNCHECKED".equals(review)) {
            throw invalid("A file is checked or not checked.");
        }
        String alt = trimmed(in.altText(), 500, "Alt text");
        boolean image = !"application/pdf".equals(current.contentType());
        if ("CHECKED".equals(review) && image && alt == null) {
            throw invalid("Describe the image in its alt text before marking it checked.");
        }
        List<String> knowledge = new ArrayList<>();
        for (String id : in.knowledgeIds() == null ? List.<String>of() : in.knowledgeIds()) {
            String s = id == null ? "" : id.strip();
            if (!KNOWLEDGE_ID.matcher(s).matches()) {
                throw invalid("Knowledge ids look like C01-S02-K003.");
            }
            if (!knowledge.contains(s)) {
                knowledge.add(s);
            }
        }
        if (knowledge.size() > 50) {
            throw invalid("Link at most 50 knowledge records.");
        }
        // Learning Phase 10: a file students see now keeps known rights and its check, as publishing required
        if (("UNKNOWN".equals(rights) && !"UNKNOWN".equals(current.rightsStatus()))
                || ("UNCHECKED".equals(review) && "CHECKED".equals(current.reviewStatus()))) {
            int published = jdbc.sql("""
                            SELECT count(*) FROM document_version
                             WHERE status = 'PUBLISHED' AND media_keys @> ARRAY[CAST(:key AS text)]""")
                    .param("key", key).query(Integer.class).single();
            if (published > 0) {
                throw new ApiException(ProblemCode.CONFLICT, "A published lesson shows this file, so its rights must "
                        + "stay known and it must stay checked. Unpublish that lesson first, or replace the file in a "
                        + "new version.");
            }
        }
        jdbc.sql("""
                UPDATE media_asset
                   SET alt_text = :alt, caption = :caption, attribution = :attribution, rights_status = :rights,
                       licence_note = :note, knowledge_ids = :knowledge, review_status = :review,
                       updated_by = :actor, updated_at = now(), version = version + 1
                 WHERE key = :key""")
                .param("key", key).param("alt", alt).param("caption", trimmed(in.caption(), 1000, "The caption"))
                .param("attribution", trimmed(in.attribution(), 500, "The attribution")).param("rights", rights)
                .param("note", trimmed(in.licenceNote(), 1000, "The licence note"))
                .param("knowledge", knowledge.toArray(String[]::new)).param("review", review)
                .param("actor", actor).update();
        Map<String, Object> summary = new LinkedHashMap<>();
        if (!rights.equals(current.rightsStatus())) {
            summary.put("rights", current.rightsStatus() + " → " + rights);
        }
        if (!review.equals(current.reviewStatus())) {
            summary.put("review", current.reviewStatus() + " → " + review);
        }
        audit.record(actor, summary.isEmpty() ? "LESSON_MEDIA_UPDATED" : "LESSON_MEDIA_RIGHTS_CHANGED",
                "LESSON_MEDIA", key, summary);
        return get(key);
    }

    /** Deletes a file that no lesson version uses. */
    @Transactional
    public void delete(String key, UUID actor) {
        Media current = lock(key);
        if (current.usedBy() > 0) {
            throw new ApiException(ProblemCode.CONFLICT, "This file is used in " + current.usedBy()
                    + (current.usedBy() == 1 ? " lesson version" : " lesson versions") + "; remove it there first.");
        }
        jdbc.sql("DELETE FROM media_asset WHERE key = :key").param("key", key).update();
        audit.record(actor, "LESSON_MEDIA_DELETED", "LESSON_MEDIA", key, Map.of("type", current.contentType()));
        afterCommit(() -> storage.delete(key));
    }

    /** The category's file keys; the purge removes the files once the rows are gone. */
    public List<String> keysOf(UUID categoryId) {
        return jdbc.sql("SELECT key FROM media_asset WHERE category_id = :c").param("c", categoryId)
                .query(String.class).list();
    }

    /** Removes files after the surrounding transaction commits (used by the category purge). */
    public void deleteFilesAfterCommit(List<String> keys) {
        afterCommit(() -> keys.forEach(k -> {
            try {
                storage.delete(k);
            } catch (RuntimeException e) {
                log.warn("Couldn't delete lesson media file {}: {}", k, e.toString());
            }
        }));
    }

    // --- serving ----------------------------------------------------------------------------------------------------

    /** A URL that works for the configured lifetime, rounded so repeated calls give the same URL. */
    public String signedUrl(String key) {
        long lifetime = properties.urlLifetime().toSeconds();
        long now = clock.instant().getEpochSecond();
        long expires = (now / lifetime + 2) * lifetime;
        return "/api/lessons/media/" + key + "?expires=" + expires + "&sig=" + sign(key, expires);
    }

    /** The file, if the signature is valid and unexpired; empty otherwise (callers answer 404 either way). */
    public Optional<File> open(String key, long expires, String signature) {
        if (expires < clock.instant().getEpochSecond() || signature == null
                || !MessageDigest.isEqual(sign(key, expires).getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII))) {
            return Optional.empty();
        }
        record Row(String type, String name) {
        }
        return jdbc.sql("SELECT content_type, file_name FROM media_asset WHERE key = :key").param("key", key)
                .query((rs, i) -> new Row(rs.getString(1), rs.getString(2))).optional()
                .flatMap(r -> storage.get(key).map(bytes -> new File(r.type(), bytes, r.name())));
    }

    // --- rows -------------------------------------------------------------------------------------------------------

    private static final String SELECT = """
            SELECT m.*, (SELECT count(*) FROM document_version v WHERE v.media_keys @> ARRAY[m.key]) AS used_by
              FROM media_asset m""";

    private Media lock(String key) {
        if (key == null || !LessonMediaStorage.KEY.matcher(key).matches()) {
            throw new ApiException(ProblemCode.NOT_FOUND, "Media not found.");
        }
        jdbc.sql("SELECT key FROM media_asset WHERE key = :key FOR UPDATE").param("key", key).query(String.class)
                .optional().orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Media not found."));
        return get(key);
    }

    private Media row(ResultSet rs, int i) throws SQLException {
        String key = rs.getString("key");
        return new Media(key, rs.getObject("category_id", UUID.class), rs.getString("content_type"),
                rs.getInt("size_bytes"), (Integer) rs.getObject("width"), (Integer) rs.getObject("height"),
                rs.getString("file_name"), rs.getString("alt_text"), rs.getString("caption"),
                rs.getString("attribution"), rs.getString("rights_status"), rs.getString("licence_note"),
                strings(rs.getArray("knowledge_ids")), rs.getString("review_status"), rs.getInt("used_by"),
                rs.getInt("version"), rs.getObject("created_at", OffsetDateTime.class), signedUrl(key));
    }

    public static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : List.of((String[]) array.getArray());
    }

    // --- bytes ------------------------------------------------------------------------------------------------------

    static Optional<String> sniff(byte[] b) {
        if (b.length >= 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return Optional.of("png");
        }
        if (b.length >= 3 && (b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8 && (b[2] & 0xff) == 0xff) {
            return Optional.of("jpeg");
        }
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return Optional.of("webp");
        }
        if (b.length >= 5 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F' && b[4] == '-') {
            return Optional.of("pdf");
        }
        return Optional.empty();
    }

    /**
     * Refuses PDFs that announce scripts, launch actions, embedded files, rich media or XFA forms. Objects inside
     * compressed streams aren't inspected; that is why PDFs are also served only as sandboxed attachments.
     */
    static void checkPdf(byte[] bytes) {
        String latin = new String(bytes, StandardCharsets.ISO_8859_1);
        if (!latin.contains("%%EOF")) {
            throw invalid("This PDF is incomplete.");
        }
        if (ACTIVE_PDF.matcher(latin).find()) {
            throw invalid("This PDF contains scripts, attachments or other active content. Save it again as a plain "
                    + "PDF (for example with Print to PDF) and upload that.");
        }
    }

    private static BufferedImage decode(byte[] bytes, String format) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName(format);
            if (!readers.hasNext()) {
                throw invalid("This image format isn't supported.");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > MAX_SIDE || height > MAX_SIDE) {
                    throw invalid("Images can be at most " + MAX_SIDE + " × " + MAX_SIDE + " pixels.");
                }
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof ApiException api) {
                throw api;
            }
            throw invalid("This file isn't a readable image.");
        }
    }

    private static byte[] encode(BufferedImage image, String format) {
        BufferedImage source = image;
        if ("jpg".equals(format) && image.getType() != BufferedImage.TYPE_INT_RGB) {
            source = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
            source.getGraphics().drawImage(image, 0, 0, null);
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
            ImageWriter writer = ImageIO.getImageWritersByFormatName(format).next();
            try {
                writer.setOutput(ios);
                ImageWriteParam param = writer.getDefaultWriteParam();
                if ("jpg".equals(format)) {
                    param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    param.setCompressionQuality(0.88f);
                }
                writer.write(null, new IIOImage(source, null, null), param);
            } finally {
                writer.dispose();
            }
            ios.flush();
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Couldn't encode image", e);
        }
    }

    /** The upload's own name, for display only: the last path part, printable, at most 200 characters. */
    static String fileName(String original, String fallback) {
        if (original == null) {
            return fallback;
        }
        String name = original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"<>]", "").strip();
        if (name.isEmpty()) {
            return fallback;
        }
        return name.length() > 200 ? name.substring(name.length() - 200) : name;
    }

    // --- helpers ----------------------------------------------------------------------------------------------------

    private static String trimmed(String value, int max, String what) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String s = value.strip();
        if (s.length() > max) {
            throw invalid(what + " can be at most " + max + " characters.");
        }
        return s;
    }

    private String sign(String key, long expires) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingKey, "HmacSHA256"));
            byte[] sig = mac.doFinal(("lesson-media\n" + key + "\n" + expires).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(sig);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] signingKey(LessonMediaProperties properties) {
        String configured = properties.signingKey();
        if (configured != null && !configured.isBlank()) {
            byte[] key = Base64.getDecoder().decode(configured.strip());
            if (key.length < 32) {
                throw new IllegalStateException("content.media.signing-key must be at least 32 bytes (base64).");
            }
            return key;
        }
        log.info("No lesson media signing key configured; using one made at start-up.");
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return key;
    }

    private static String random() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private static void afterRollback(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) {
                        action.run();
                    }
                }
            });
        }
    }

    private static ApiException invalid(String message) {
        return new ApiException(ProblemCode.VALIDATION_FAILED, message);
    }
}
