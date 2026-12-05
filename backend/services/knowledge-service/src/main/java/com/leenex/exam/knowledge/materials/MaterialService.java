package com.leenex.exam.knowledge.materials;

import com.leenex.exam.knowledge.documents.DocumentProcessing;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.security.SecureRandom;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * The material library's rules (spec section 4):
 * <ul>
 *   <li>Every material belongs to an active curriculum and must say where it came from and its licence.</li>
 *   <li>Files are recognised by content: PDF, DOCX, PPTX, PNG, JPEG, WebP. An IMAGE material must be an image.</li>
 *   <li>The same file (same SHA-256) can't be uploaded twice anywhere in the library.</li>
 *   <li>A new file is a new version; old versions are kept. A new version resets approval to PENDING.</li>
 *   <li>Archived curricula and materials can't take new materials or versions.</li>
 *   <li>Every new file version is queued to be read (document processing, Phase 4).</li>
 *   <li>When virus scanning is on, a file is kept only after the scanner says it is clean.</li>
 * </ul>
 */
@Service
public class MaterialService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final List<String> ACCEPTED = List.of("PDF", "DOCX", "PPTX", "PNG", "JPEG", "WebP");

    /** What an admin fills in for a curriculum. Code is optional. */
    public record CurriculumFields(String board, String level, String subject, String subjectCode, UUID categoryId) {
    }

    private final MaterialStore store;
    private final DocumentStorage storage;
    private final MaterialProperties properties;
    private final TransactionTemplate tx;
    private final DocumentProcessing processing;
    private final VirusScanner scanner;

    public MaterialService(MaterialStore store, DocumentStorage storage, MaterialProperties properties,
            TransactionTemplate tx, DocumentProcessing processing, VirusScanner scanner) {
        this.store = store;
        this.storage = storage;
        this.properties = properties;
        this.tx = tx;
        this.processing = processing;
        this.scanner = scanner;
    }

    // ---- curricula ----

    public List<Curriculum> curricula(boolean includeArchived, UUID categoryId) {
        return store.curricula(includeArchived, categoryId);
    }

    public Curriculum createCurriculum(UUID by, CurriculumFields f) {
        CurriculumFields c = clean(f);
        UUID id = UUID.randomUUID();
        tx.executeWithoutResult(s -> {
            if (store.curriculumExists(c.board(), c.level(), c.subject(), c.subjectCode(), null)) {
                throw duplicateCurriculum();
            }
            store.insertCurriculum(id, c.board(), c.level(), c.subject(), c.subjectCode(), c.categoryId(), by);
        });
        return store.curriculum(id).orElseThrow();
    }

    public Curriculum updateCurriculum(UUID id, int version, CurriculumFields f) {
        CurriculumFields c = clean(f);
        tx.executeWithoutResult(s -> {
            store.curriculum(id).orElseThrow(MaterialService::curriculumNotFound);
            if (store.curriculumExists(c.board(), c.level(), c.subject(), c.subjectCode(), id)) {
                throw duplicateCurriculum();
            }
            if (!store.updateCurriculum(id, version, c.board(), c.level(), c.subject(), c.subjectCode(), c.categoryId())) {
                throw stale();
            }
        });
        return store.curriculum(id).orElseThrow();
    }

    /** Archiving hides a curriculum from new uploads; its materials stay as they are. */
    public Curriculum setCurriculumArchived(UUID id, boolean archived) {
        store.curriculum(id).orElseThrow(MaterialService::curriculumNotFound);
        store.setCurriculumStatus(id, archived ? Curriculum.Status.ARCHIVED : Curriculum.Status.ACTIVE);
        return store.curriculum(id).orElseThrow();
    }

    // ---- materials ----

    public record MaterialPage(List<Material> items, long total) {
    }

    public MaterialPage materials(MaterialStore.MaterialFilter filter, int page, int size) {
        return new MaterialPage(store.materials(filter, page, size), store.countMaterials(filter));
    }

    public Material material(UUID id) {
        return store.material(id).orElseThrow(MaterialService::materialNotFound);
    }

    /** Creates a material with its first file as version 1. */
    public Material create(UUID by, MaterialStore.MaterialFields fields, MultipartFile file) {
        MaterialStore.MaterialFields f = clean(fields);
        requireActiveCurriculum(f.curriculumId());
        UUID id = UUID.randomUUID();
        try (DocumentStorage.Staged staged = stage(file)) {
            FileType type = detect(staged, f.type());
            rejectDuplicate(staged.sha256(), null);
            String key = newKey(type);
            storage.keep(staged, key);
            try {
                tx.executeWithoutResult(s -> {
                    store.insertMaterial(id, f, by);
                    UUID versionId = store.insertVersion(id, 1, key, filename(file), type, staged.size(),
                            staged.sha256(), by);
                    processing.enqueue(versionId, by);
                });
            } catch (DuplicateKeyException e) {
                storage.remove(key);
                rejectDuplicate(staged.sha256(), id);
                throw new ApiException(ProblemCode.CONFLICT, "This file was just uploaded by someone else.");
            } catch (RuntimeException e) {
                storage.remove(key);
                throw e;
            }
        }
        return material(id);
    }

    /** Uploads a new file for a material (a corrected scan, a new edition). It becomes the current version. */
    public Material addVersion(UUID by, UUID id, MultipartFile file) {
        Material material = material(id);
        if (material.status() == Material.Status.ARCHIVED) {
            throw new ApiException(ProblemCode.CONFLICT, "This material is archived. Restore it before adding a file.");
        }
        try (DocumentStorage.Staged staged = stage(file)) {
            FileType type = detect(staged, material.type());
            rejectDuplicate(staged.sha256(), id);
            String key = newKey(type);
            storage.keep(staged, key);
            try {
                tx.executeWithoutResult(s -> {
                    int next = store.lockNextVersionNo(id);
                    UUID versionId = store.insertVersion(id, next, key, filename(file), type, staged.size(),
                            staged.sha256(), by);
                    processing.enqueue(versionId, by);
                });
            } catch (DuplicateKeyException e) {
                storage.remove(key);
                rejectDuplicate(staged.sha256(), id);
                throw new ApiException(ProblemCode.CONFLICT, "This file was just uploaded by someone else.");
            } catch (RuntimeException e) {
                storage.remove(key);
                throw e;
            }
        }
        return material(id);
    }

    public Material update(UUID id, int version, MaterialStore.MaterialFields fields) {
        MaterialStore.MaterialFields f = clean(fields);
        Material existing = material(id);
        if (!f.curriculumId().equals(existing.curriculumId())) {
            requireActiveCurriculum(f.curriculumId());
        }
        boolean imageFile = existing.current().fileType().image();
        if ((f.type() == Material.Type.IMAGE) != imageFile) {
            throw invalid("type", f.type() == Material.Type.IMAGE
                    ? "The current file isn't an image, so the type can't be Image."
                    : "The current file is an image, so the type must be Image.");
        }
        if (!store.updateMaterial(id, version, f)) {
            throw stale();
        }
        return material(id);
    }

    public Material setArchived(UUID id, boolean archived) {
        material(id);
        store.setMaterialStatus(id, archived ? Material.Status.ARCHIVED : Material.Status.ACTIVE);
        return material(id);
    }

    public record FileDownload(MaterialVersion version, InputStream content) {
    }

    public FileDownload file(UUID id, int versionNo) {
        MaterialVersion v = store.version(id, versionNo)
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "File version not found."));
        InputStream in = storage.open(v.storageKey())
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "The file is missing from storage."));
        return new FileDownload(v, in);
    }

    // ---- rules ----

    private DocumentStorage.Staged stage(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw invalid("file", "Choose a file to upload.");
        }
        long max = properties.maxFileSize().toBytes();
        if (file.getSize() > max) {
            throw tooLarge();
        }
        DocumentStorage.Staged staged;
        try (InputStream in = file.getInputStream()) {
            staged = storage.stage(in, max);
        } catch (DocumentStorage.TooLarge e) {
            throw tooLarge();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        VirusScanner.Result scan = scanner.scan(staged.file());
        if (!(scan instanceof VirusScanner.Result.Clean)) {
            staged.close();
            throw scan instanceof VirusScanner.Result.Infected infected
                    ? invalid("file", "The virus scanner found " + infected.name() + " in this file. It wasn't kept.")
                    : new ApiException(ProblemCode.CONFLICT,
                            "The virus scanner isn't answering, so uploads are paused. Try again later.");
        }
        return staged;
    }

    private FileType detect(DocumentStorage.Staged staged, Material.Type materialType) {
        FileType type = FileType.detect(staged.file())
                .orElseThrow(() -> new ApiException(ProblemCode.UNSUPPORTED_MEDIA_TYPE,
                        "This file type isn't accepted. Upload one of: " + String.join(", ", ACCEPTED) + "."));
        if (materialType == Material.Type.IMAGE && !type.image()) {
            throw invalid("file", "An Image material must be a PNG, JPEG or WebP picture.");
        }
        return type;
    }

    private void rejectDuplicate(String sha256, UUID ownMaterialId) {
        store.withSameFile(sha256).ifPresent(d -> {
            String message = d.materialId().equals(ownMaterialId)
                    ? "This file is already version " + d.versionNo() + " of this material."
                    : "This file is already in the library as “" + d.title() + "”.";
            throw new ApiException(ProblemCode.CONFLICT, message,
                    Map.of("duplicateOf", Map.of("materialId", d.materialId().toString(), "title", d.title(),
                            "versionNo", d.versionNo())));
        });
    }

    private void requireActiveCurriculum(UUID curriculumId) {
        Curriculum c = store.curriculum(curriculumId)
                .orElseThrow(() -> invalid("curriculumId", "Choose a curriculum from the list."));
        if (c.status() == Curriculum.Status.ARCHIVED) {
            throw invalid("curriculumId", "This curriculum is archived. Choose an active one.");
        }
    }

    private ApiException tooLarge() {
        return invalid("file", "The file is larger than " + properties.maxFileSize().toMegabytes() + " MB.");
    }

    private static String newKey(FileType type) {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        return HexFormat.of().formatHex(b) + "." + type.extension();
    }

    /** The uploaded name, for display only: last path part, no control characters, at most 255 characters. */
    static String filename(MultipartFile file) {
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        name = name.replaceAll("\\p{Cntrl}", "").strip();
        if (name.isEmpty()) {
            name = "upload";
        }
        return name.length() > 255 ? name.substring(name.length() - 255) : name;
    }

    private static CurriculumFields clean(CurriculumFields f) {
        return new CurriculumFields(f.board().strip(), f.level().strip(), f.subject().strip(), blankToNull(f.subjectCode()),
                f.categoryId());
    }

    private static MaterialStore.MaterialFields clean(MaterialStore.MaterialFields f) {
        return new MaterialStore.MaterialFields(f.curriculumId(), f.title().strip(), f.type(), blankToNull(f.author()),
                blankToNull(f.publisher()), blankToNull(f.edition()), f.publicationYear(), f.source().strip(),
                f.licence().strip(), blankToNull(f.notes()));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static ApiException invalid(String field, String message) {
        return new ApiException(ProblemCode.VALIDATION_FAILED, "One or more fields are invalid.",
                Map.of("errors", List.of(Map.of("field", field, "message", message))));
    }

    private static ApiException duplicateCurriculum() {
        return new ApiException(ProblemCode.CONFLICT, "This board, level and subject are already in the library.");
    }

    private static ApiException stale() {
        return new ApiException(ProblemCode.CONFLICT, "Someone else changed this since you opened it. Reload and try again.");
    }

    private static ApiException curriculumNotFound() {
        return new ApiException(ProblemCode.NOT_FOUND, "Curriculum not found.");
    }

    private static ApiException materialNotFound() {
        return new ApiException(ProblemCode.NOT_FOUND, "Material not found.");
    }
}
