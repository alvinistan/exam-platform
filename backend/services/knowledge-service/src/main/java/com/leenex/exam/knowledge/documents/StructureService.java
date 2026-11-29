package com.leenex.exam.knowledge.documents;

import com.leenex.exam.knowledge.jobs.Job;
import com.leenex.exam.knowledge.materials.Material;
import com.leenex.exam.knowledge.materials.MaterialService;
import com.leenex.exam.knowledge.materials.MaterialStore;
import com.leenex.exam.knowledge.materials.MaterialVersion;
import com.leenex.exam.knowledge.retrieval.Indexing;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reviewing what reading a file found, and approving the material (spec 5.3).
 * <ul>
 *   <li>Only the current version's structure can be changed; older versions are history.</li>
 *   <li>Any change to the structure of an approved material puts it back to PENDING: what was approved changed.</li>
 *   <li>A material can be approved only when its current file has been read, nothing is left PROPOSED, and (when it
 *       has sections) at least one section is approved.</li>
 * </ul>
 */
@Service
public class StructureService {

    public record Structure(UUID materialId, Material.Approval approvalStatus, MaterialVersion version,
            List<DocumentSection> sections, DocumentStore.ReviewCounts counts, List<String> approvalBlockers) {
    }

    public record SectionInput(String title, int level, UUID parentId, Integer pageFrom, Integer pageTo,
            DocumentSection.Review reviewStatus) {
    }

    private final MaterialService materials;
    private final MaterialStore materialStore;
    private final DocumentStore documents;
    private final DocumentProcessing processing;
    private final Indexing indexing;
    private final TransactionTemplate tx;

    public StructureService(MaterialService materials, MaterialStore materialStore, DocumentStore documents,
            DocumentProcessing processing, Indexing indexing, TransactionTemplate tx) {
        this.materials = materials;
        this.materialStore = materialStore;
        this.documents = documents;
        this.processing = processing;
        this.indexing = indexing;
        this.tx = tx;
    }

    /** The structure of one version (the current one when {@code versionNo} is null). */
    public Structure structure(UUID materialId, Integer versionNo) {
        Material m = materials.material(materialId);
        MaterialVersion v = versionNo == null ? m.current()
                : m.versions().stream().filter(x -> x.versionNo() == versionNo).findFirst()
                        .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "File version not found."));
        return new Structure(m.id(), m.approvalStatus(), v, documents.sections(v.id()), documents.counts(v.id()),
                blockers(m));
    }

    public DocumentStore.PageText page(UUID materialId, int versionNo, int pageNo) {
        Material m = materials.material(materialId);
        MaterialVersion v = m.versions().stream().filter(x -> x.versionNo() == versionNo).findFirst()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "File version not found."));
        return documents.page(v.id(), pageNo)
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "That page hasn't been read."));
    }

    /** Rename, re-level, move, change pages, approve or reject one section. */
    public Structure update(UUID by, UUID materialId, UUID sectionId, int version, SectionInput in) {
        tx.executeWithoutResult(s -> {
            Material m = editable(materialId);
            DocumentSection section = inCurrent(m, sectionId);
            if (section.reviewStatus() == DocumentSection.Review.MERGED) {
                throw new ApiException(ProblemCode.CONFLICT, "This section was merged into another one.");
            }
            if (in.reviewStatus() == DocumentSection.Review.MERGED) {
                throw invalid("reviewStatus", "Use merge to fold sections together.");
            }
            String title = title(in.title());
            checkPlacement(m, sectionId, in);
            if (!documents.updateSection(sectionId, version, new DocumentStore.SectionChange(title, in.level(),
                    in.parentId(), in.pageFrom(), in.pageTo(), in.reviewStatus()), by)) {
                throw stale();
            }
            materialStore.unapprove(materialId);
        });
        return structure(materialId, null);
    }

    /** Adds a chapter, topic or subtopic the reader missed. It starts APPROVED: an admin wrote it. */
    public Structure add(UUID by, UUID materialId, SectionInput in, UUID afterSectionId) {
        tx.executeWithoutResult(s -> {
            Material m = editable(materialId);
            Integer after = afterSectionId == null ? null : inCurrent(m, afterSectionId).position();
            checkPlacement(m, null, in);
            documents.insertManual(m.current().id(), new DocumentStore.SectionChange(title(in.title()), in.level(),
                    in.parentId(), in.pageFrom(), in.pageTo(), DocumentSection.Review.APPROVED), after, by);
            materialStore.unapprove(materialId);
        });
        return structure(materialId, null);
    }

    /** Folds duplicate sections into one. Their sub-sections move under the target. */
    public Structure merge(UUID by, UUID materialId, UUID targetId, List<UUID> sourceIds) {
        if (sourceIds == null || sourceIds.isEmpty() || sourceIds.size() > 100) {
            throw invalid("sourceIds", "Choose between 1 and 100 sections to merge.");
        }
        tx.executeWithoutResult(s -> {
            Material m = editable(materialId);
            DocumentSection target = inCurrent(m, targetId);
            Map<UUID, DocumentSection> all = byId(documents.sections(m.current().id()));
            if (target.reviewStatus() == DocumentSection.Review.MERGED) {
                throw new ApiException(ProblemCode.CONFLICT, "The section to merge into was itself merged.");
            }
            for (UUID sourceId : new HashSet<>(sourceIds)) {
                DocumentSection source = inCurrent(m, sourceId);
                if (sourceId.equals(targetId)) {
                    throw invalid("sourceIds", "A section can't be merged into itself.");
                }
                if (source.reviewStatus() == DocumentSection.Review.MERGED) {
                    throw new ApiException(ProblemCode.CONFLICT, "“" + source.title() + "” was already merged.");
                }
                if (ancestors(all, targetId).contains(sourceId)) {
                    throw invalid("sourceIds", "“" + source.title() + "” contains the section you are merging into.");
                }
                documents.merge(sourceId, targetId, by);
                all = byId(documents.sections(m.current().id()));
            }
            materialStore.unapprove(materialId);
        });
        return structure(materialId, null);
    }

    public Structure approveAllProposed(UUID by, UUID materialId) {
        tx.executeWithoutResult(s -> {
            Material m = editable(materialId);
            if (documents.approveAllProposed(m.current().id(), by) > 0) {
                materialStore.unapprove(materialId);
            }
        });
        return structure(materialId, null);
    }

    /** Reads the current file again (e.g. after OCR was turned on). Replaces the structure found and any review. */
    public Job reprocess(UUID by, UUID materialId) {
        return tx.execute(s -> {
            materialStore.lock(materialId);
            Material m = materials.material(materialId);
            if (m.status() == Material.Status.ARCHIVED) {
                throw new ApiException(ProblemCode.CONFLICT, "This material is archived. Restore it first.");
            }
            MaterialVersion.Processing p = m.current().processingStatus();
            if (p == MaterialVersion.Processing.QUEUED || p == MaterialVersion.Processing.PROCESSING) {
                throw new ApiException(ProblemCode.CONFLICT, "This file is already being read.");
            }
            materialStore.unapprove(materialId);
            return processing.enqueue(m.current().id(), by);
        });
    }

    public Material approve(UUID by, UUID materialId) {
        tx.executeWithoutResult(s -> {
            materialStore.lock(materialId);
            Material m = materials.material(materialId);
            List<String> blockers = blockers(m);
            if (!blockers.isEmpty()) {
                throw new ApiException(ProblemCode.CONFLICT, "This material can't be approved yet.",
                        Map.of("blockers", blockers));
            }
            materialStore.setApproval(materialId, Material.Approval.APPROVED, by, null);
            // Approved material becomes searchable: split it into chunks (and make embeddings, if set up).
            indexing.enqueue(m.current().id(), "approved:" + UUID.randomUUID(), by);
        });
        return materials.material(materialId);
    }

    public Material reject(UUID by, UUID materialId, String note) {
        String reason = note == null ? "" : note.strip();
        if (reason.length() < 3 || reason.length() > 1000) {
            throw invalid("note", "Say why, in 3 to 1,000 characters, so the next admin knows.");
        }
        tx.executeWithoutResult(s -> {
            materialStore.lock(materialId);
            materials.material(materialId);
            materialStore.setApproval(materialId, Material.Approval.REJECTED, by, reason);
        });
        return materials.material(materialId);
    }

    /** What stops approval, in plain words; empty when it can be approved. */
    List<String> blockers(Material m) {
        List<String> out = new ArrayList<>();
        if (m.status() == Material.Status.ARCHIVED) {
            out.add("The material is archived.");
            return out;
        }
        switch (m.current().processingStatus()) {
            case COMPLETED -> {
                DocumentStore.ReviewCounts c = documents.counts(m.current().id());
                if (c.proposed() > 0) {
                    out.add(c.proposed() == 1 ? "1 section still needs review." : c.proposed() + " sections still need review.");
                }
                if (c.total() > 0 && c.approved() == 0) {
                    out.add("Approve at least one chapter or topic, or add one.");
                }
            }
            case FAILED -> out.add("Reading the file failed. Fix the file or read it again.");
            default -> out.add("The file hasn't been read yet.");
        }
        return out;
    }

    // ---- checks ----

    private Material editable(UUID materialId) {
        materialStore.lock(materialId);
        Material m = materials.material(materialId);
        if (m.status() == Material.Status.ARCHIVED) {
            throw new ApiException(ProblemCode.CONFLICT, "This material is archived. Restore it first.");
        }
        if (m.current().processingStatus() != MaterialVersion.Processing.COMPLETED) {
            throw new ApiException(ProblemCode.CONFLICT, "The current file hasn't been read yet.");
        }
        return m;
    }

    private DocumentSection inCurrent(Material m, UUID sectionId) {
        DocumentSection s = documents.section(sectionId)
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Section not found."));
        if (!s.versionId().equals(m.current().id())) {
            throw s.versionId() != null && m.versions().stream().anyMatch(v -> v.id().equals(s.versionId()))
                    ? new ApiException(ProblemCode.CONFLICT, "Only the current file's structure can be changed.")
                    : new ApiException(ProblemCode.NOT_FOUND, "Section not found.");
        }
        return s;
    }

    /** Level 1–3; the parent is in the same version, a higher level, and not the section itself or below it. */
    private void checkPlacement(Material m, UUID sectionId, SectionInput in) {
        if (in.level() < 1 || in.level() > 3) {
            throw invalid("level", "Choose chapter (1), topic (2) or subtopic (3).");
        }
        if (in.reviewStatus() == null) {
            throw invalid("reviewStatus", "Choose PROPOSED, APPROVED or REJECTED.");
        }
        Integer pages = m.current().pageCount();
        if (in.pageFrom() != null && (in.pageFrom() < 1 || (pages != null && in.pageFrom() > pages))) {
            throw invalid("pageFrom", "Use a page between 1 and " + pages + ".");
        }
        if (in.pageTo() != null && (in.pageTo() < 1 || (pages != null && in.pageTo() > pages))) {
            throw invalid("pageTo", "Use a page between 1 and " + pages + ".");
        }
        if (in.pageFrom() != null && in.pageTo() != null && in.pageTo() < in.pageFrom()) {
            throw invalid("pageTo", "The last page can't be before the first.");
        }
        if (in.parentId() == null) {
            return;
        }
        DocumentSection parent = inCurrent(m, in.parentId());
        if (parent.reviewStatus() == DocumentSection.Review.MERGED) {
            throw invalid("parentId", "That section was merged into another one.");
        }
        if (parent.level() >= in.level()) {
            throw invalid("parentId", "A section must sit under a higher level (a topic under a chapter).");
        }
        if (sectionId != null && (in.parentId().equals(sectionId)
                || ancestors(byId(documents.sections(m.current().id())), in.parentId()).contains(sectionId))) {
            throw invalid("parentId", "A section can't sit under itself or one of its own sub-sections.");
        }
    }

    private static Set<UUID> ancestors(Map<UUID, DocumentSection> all, UUID id) {
        Set<UUID> out = new HashSet<>();
        DocumentSection cur = all.get(id);
        while (cur != null && cur.parentId() != null && out.add(cur.parentId())) {
            cur = all.get(cur.parentId());
        }
        return out;
    }

    private static Map<UUID, DocumentSection> byId(List<DocumentSection> sections) {
        Map<UUID, DocumentSection> map = new HashMap<>();
        sections.forEach(s -> map.put(s.id(), s));
        return map;
    }

    private static String title(String raw) {
        String t = Text.title(raw);
        if (t == null) {
            throw invalid("title", "Enter a title.");
        }
        return t;
    }

    private static ApiException invalid(String field, String message) {
        return new ApiException(ProblemCode.VALIDATION_FAILED, "One or more fields are invalid.",
                Map.of("errors", List.of(Map.of("field", field, "message", message))));
    }

    private static ApiException stale() {
        return new ApiException(ProblemCode.CONFLICT, "Someone else changed this since you opened it. Reload and try again.");
    }
}
