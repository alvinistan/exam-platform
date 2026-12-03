import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';
import { ApiError, isProblem } from '@/lib/api/problem';
import { getAccessToken, refreshAccessToken } from '@/lib/auth/session';
import type { PageMeta } from '@/features/exams/api';

/** contracts/openapi/knowledge-service.yaml → Curriculum */
export interface Curriculum {
  id: string;
  board: string;
  level: string;
  subject: string;
  subjectCode: string | null;
  subjectLabel: string;
  /** The catalogue's exam category it belongs to, e.g. Cambridge. */
  categoryId: string | null;
  status: 'ACTIVE' | 'ARCHIVED';
  materialCount: number;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export type MaterialType =
  | 'TEXTBOOK'
  | 'NOTES'
  | 'SYLLABUS'
  | 'PAST_PAPER'
  | 'MODEL_PAPER'
  | 'MARK_SCHEME'
  | 'ANSWER_SCRIPT'
  | 'QUESTION_BANK'
  | 'IMAGE'
  | 'OTHER';

export const MATERIAL_TYPES: { value: MaterialType; label: string }[] = [
  { value: 'TEXTBOOK', label: 'Textbook' },
  { value: 'NOTES', label: 'Notes' },
  { value: 'SYLLABUS', label: 'Syllabus' },
  { value: 'PAST_PAPER', label: 'Past paper' },
  { value: 'MODEL_PAPER', label: 'Model paper' },
  { value: 'MARK_SCHEME', label: 'Mark scheme' },
  { value: 'ANSWER_SCRIPT', label: 'Answer script' },
  { value: 'QUESTION_BANK', label: 'Question bank' },
  { value: 'IMAGE', label: 'Image or diagram' },
  { value: 'OTHER', label: 'Other' },
];

export const typeLabel = (t: MaterialType) => MATERIAL_TYPES.find((x) => x.value === t)?.label ?? t;

export type FileType = 'PDF' | 'DOCX' | 'PPTX' | 'PNG' | 'JPEG' | 'WEBP';
export type Processing = 'UPLOADED' | 'QUEUED' | 'PROCESSING' | 'COMPLETED' | 'FAILED';
export type Approval = 'PENDING' | 'APPROVED' | 'REJECTED';

export interface MaterialVersion {
  id: string;
  versionNo: number;
  originalFilename: string;
  fileType: FileType;
  sizeBytes: number;
  sha256: string;
  processingStatus: Processing;
  processingError: string | null;
  uploadedBy: string | null;
  uploadedAt: string;
  /** Filled in once the file has been read. */
  pageCount: number | null;
  textPageCount: number | null;
  ocrPageCount: number | null;
  unreadPageCount: number | null;
  warnings: string[];
  processingRuns: number;
  processedAt: string | null;
}

export interface Material {
  id: string;
  curriculumId: string;
  title: string;
  type: MaterialType;
  author: string | null;
  publisher: string | null;
  edition: string | null;
  publicationYear: number | null;
  source: string;
  licence: string;
  notes: string | null;
  status: 'ACTIVE' | 'ARCHIVED';
  approvalStatus: Approval;
  currentVersionNo: number;
  current: MaterialVersion;
  /** Every version, newest first (empty in list results). */
  versions: MaterialVersion[];
  version: number;
  createdBy: string | null;
  createdAt: string;
  updatedAt: string;
  approvedBy: string | null;
  approvedAt: string | null;
  reviewNote: string | null;
}

export type SectionReview = 'PROPOSED' | 'APPROVED' | 'REJECTED' | 'MERGED';

/** contracts/openapi/knowledge-service.yaml → DocumentSection. Level 1 chapter, 2 topic, 3 subtopic. */
export interface DocumentSection {
  id: string;
  versionId: string;
  parentId: string | null;
  position: number;
  level: 1 | 2 | 3;
  title: string;
  originalTitle: string | null;
  pageFrom: number | null;
  pageTo: number | null;
  origin: 'OUTLINE' | 'HEADING' | 'SLIDE' | 'MANUAL';
  reviewStatus: SectionReview;
  mergedInto: string | null;
  reviewedBy: string | null;
  reviewedAt: string | null;
  version: number;
  /** Reading left it out because it isn't teaching text; cleared when an admin changes it. */
  skipReason?: 'FRONT_BACK_MATTER' | 'CHAPTER_EXTRAS' | null;
}

export interface Structure {
  materialId: string;
  approvalStatus: Approval;
  version: MaterialVersion;
  sections: DocumentSection[];
  counts: { proposed: number; approved: number; rejected: number; merged: number };
  /** Why the material can't be approved yet; empty when it can. */
  approvalBlockers: string[];
}

export interface SectionInput {
  title: string;
  level: 1 | 2 | 3;
  parentId: string | null;
  pageFrom: number | null;
  pageTo: number | null;
  reviewStatus: Exclude<SectionReview, 'MERGED'>;
}

export interface PageText {
  pageNo: number;
  text: string;
  charCount: number;
  ocr: boolean;
}

export const LEVELS: Record<1 | 2 | 3, string> = { 1: 'Chapter', 2: 'Topic', 3: 'Subtopic' };

export interface MaterialDetails {
  curriculumId: string;
  title: string;
  type: MaterialType;
  author: string | null;
  publisher: string | null;
  edition: string | null;
  publicationYear: number | null;
  source: string;
  licence: string;
  notes: string | null;
}

export interface CurriculumInput {
  board: string;
  level: string;
  subject: string;
  subjectCode: string | null;
  categoryId: string | null;
}

export interface MaterialFilters {
  curriculumId?: string | undefined;
  categoryId?: string | undefined;
  type?: MaterialType | undefined;
  /** Several types at once (used instead of {@link type}). */
  types?: readonly MaterialType[] | undefined;
  status?: 'ACTIVE' | 'ARCHIVED' | undefined;
  q?: string | undefined;
  page: number;
  size: number;
}

/** File types the library accepts (checked again by content on the server). */
export const ACCEPT = '.pdf,.docx,.pptx,.png,.jpg,.jpeg,.webp';

export const libraryKeys = {
  all: ['admin', 'library'] as const,
  curricula: (includeArchived: boolean, categoryId?: string) =>
    [...libraryKeys.all, 'curricula', includeArchived, categoryId ?? 'all'] as const,
  materials: (f: MaterialFilters) => [...libraryKeys.all, 'materials', f] as const,
  material: (id: string) => [...libraryKeys.all, 'material', id] as const,
  structure: (id: string, versionNo?: number) => [...libraryKeys.all, 'structure', id, versionNo ?? 'current'] as const,
  page: (id: string, versionNo: number, pageNo: number) => [...libraryKeys.all, 'page', id, versionNo, pageNo] as const,
};

const ifMatch = (version: number) => ({ 'If-Match': `"${version}"` });

export function useCurricula(includeArchived = false, categoryId?: string) {
  return useQuery({
    queryKey: libraryKeys.curricula(includeArchived, categoryId),
    queryFn: ({ signal }) =>
      apiFetch<Curriculum[]>('/admin/ai/curricula', { signal, query: { includeArchived, categoryId } }),
  });
}

export function useMaterials(f: MaterialFilters) {
  return useQuery({
    queryKey: libraryKeys.materials(f),
    queryFn: ({ signal }) =>
      apiFetch<{ items: Material[]; page: PageMeta }>('/admin/ai/materials', {
        signal,
        query: {
          curriculumId: f.curriculumId,
          categoryId: f.categoryId,
          type: f.types ?? f.type,
          status: f.status,
          q: f.q,
          page: f.page,
          size: f.size,
        },
      }),
    placeholderData: keepPreviousData,
  });
}

export function useMaterial(id: string | undefined) {
  return useQuery({
    queryKey: libraryKeys.material(id ?? ''),
    queryFn: ({ signal }) => apiFetch<Material>(`/admin/ai/materials/${id ?? ''}`, { signal }),
    enabled: !!id,
  });
}

/** While a file is waiting or being read, the structure is fetched again every few seconds. */
export function useStructure(materialId: string | undefined, versionNo?: number) {
  return useQuery({
    queryKey: libraryKeys.structure(materialId ?? '', versionNo),
    queryFn: ({ signal }) =>
      apiFetch<Structure>(`/admin/ai/materials/${materialId ?? ''}/structure`, { signal, query: { versionNo } }),
    enabled: !!materialId,
    refetchInterval: (q) => {
      const s = q.state.data?.version.processingStatus;
      return s === 'QUEUED' || s === 'PROCESSING' ? 3000 : false;
    },
  });
}

export function usePageText(materialId: string, versionNo: number, pageNo: number | null) {
  return useQuery({
    queryKey: libraryKeys.page(materialId, versionNo, pageNo ?? 0),
    queryFn: ({ signal }) =>
      apiFetch<PageText>(`/admin/ai/materials/${materialId}/versions/${versionNo}/pages/${pageNo ?? 0}`, { signal }),
    enabled: pageNo !== null,
  });
}

const base = (materialId: string) => `/admin/ai/materials/${materialId}`;

export const updateSection = (materialId: string, s: DocumentSection, input: SectionInput) =>
  apiFetch<Structure>(`${base(materialId)}/sections/${s.id}`, { method: 'PUT', json: input, headers: ifMatch(s.version) });

export const addSection = (materialId: string, section: SectionInput, afterSectionId: string | null) =>
  apiFetch<Structure>(`${base(materialId)}/sections`, { method: 'POST', json: { section, afterSectionId } });

export const mergeSections = (materialId: string, targetId: string, sourceIds: string[]) =>
  apiFetch<Structure>(`${base(materialId)}/sections/merge`, { method: 'POST', json: { targetId, sourceIds } });

export const approveProposed = (materialId: string) =>
  apiFetch<Structure>(`${base(materialId)}/sections/approve-proposed`, { method: 'POST' });

export const readAgain = (materialId: string) => apiFetch<unknown>(`${base(materialId)}/reprocess`, { method: 'POST' });

export const approveMaterial = (materialId: string) => apiFetch<Material>(`${base(materialId)}/approve`, { method: 'POST' });

export const rejectMaterial = (materialId: string, note: string) =>
  apiFetch<Material>(`${base(materialId)}/reject`, { method: 'POST', json: { note } });

/** The input that keeps a section as it is, with some fields changed. */
export const sectionInput = (s: DocumentSection, change: Partial<SectionInput> = {}): SectionInput => ({
  title: s.title,
  level: s.level,
  parentId: s.parentId,
  pageFrom: s.pageFrom,
  pageTo: s.pageTo,
  reviewStatus: s.reviewStatus === 'MERGED' ? 'PROPOSED' : s.reviewStatus,
  ...change,
});

export const createCurriculum = (input: CurriculumInput) =>
  apiFetch<Curriculum>('/admin/ai/curricula', { method: 'POST', json: input });

export const updateCurriculum = (id: string, version: number, input: CurriculumInput) =>
  apiFetch<Curriculum>(`/admin/ai/curricula/${id}`, { method: 'PUT', json: input, headers: ifMatch(version) });

export const setCurriculumArchived = (id: string, archived: boolean) =>
  apiFetch<Curriculum>(`/admin/ai/curricula/${id}/archive`, { method: 'POST', json: { archived } });

/** One file, one material. The details go as a JSON part next to the file. */
export function uploadMaterial(details: MaterialDetails, file: File) {
  const form = new FormData();
  form.append('details', new Blob([JSON.stringify(details)], { type: 'application/json' }));
  form.append('file', file);
  return apiFetch<Material>('/admin/ai/materials', { method: 'POST', form });
}

export function uploadVersion(id: string, file: File) {
  const form = new FormData();
  form.append('file', file);
  return apiFetch<Material>(`/admin/ai/materials/${id}/versions`, { method: 'POST', form });
}

export const updateMaterial = (id: string, version: number, details: MaterialDetails) =>
  apiFetch<Material>(`/admin/ai/materials/${id}`, { method: 'PUT', json: details, headers: ifMatch(version) });

export const setMaterialArchived = (id: string, archived: boolean) =>
  apiFetch<Material>(`/admin/ai/materials/${id}/archive`, { method: 'POST', json: { archived } });

/**
 * Downloads a version's file. The file needs the access token, so a plain link can't fetch it: we fetch it, then
 * hand the browser a temporary object URL to save.
 */
export async function downloadVersion(materialId: string, v: MaterialVersion): Promise<void> {
  const objectUrl = URL.createObjectURL(await fetchVersionFile(materialId, v.versionNo));
  const a = document.createElement('a');
  a.href = objectUrl;
  a.download = v.originalFilename;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(objectUrl), 10_000);
}

/** A version's file, fetched with the access token (for downloads and image previews). */
export function fetchVersionFile(materialId: string, versionNo: number): Promise<Blob> {
  return fetchAdminBlob(`/api/admin/ai/materials/${materialId}/versions/${versionNo}/file`);
}

/** A file from an admin endpoint, fetched with the access token (a plain img src or link can't send it). */
export async function fetchAdminBlob(url: string): Promise<Blob> {
  const get = (token: string | null) =>
    fetch(url, { credentials: 'same-origin', headers: token ? { Authorization: `Bearer ${token}` } : {} });
  let response = await get(getAccessToken());
  if (response.status === 401) response = await get(await refreshAccessToken());
  if (!response.ok) {
    const body: unknown = await response.json().catch(() => null);
    throw isProblem(body)
      ? new ApiError(response.status, body.code, body.detail ?? body.title, body)
      : new ApiError(response.status, 'UNKNOWN', 'The file couldn’t be downloaded.');
  }
  return response.blob();
}

export function curriculumName(c: Pick<Curriculum, 'board' | 'level' | 'subjectLabel'> | undefined): string {
  return c ? `${c.board} · ${c.level} · ${c.subjectLabel}` : 'Unknown curriculum';
}

export function formatBytes(n: number): string {
  if (n < 1024) return `${n} B`;
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(0)} KB`;
  return `${(n / (1024 * 1024)).toFixed(n < 10 * 1024 * 1024 ? 1 : 0)} MB`;
}

/** "Biology Coursebook 3rd ed.pdf" → "Biology Coursebook 3rd ed". */
export function titleFromFilename(name: string): string {
  const base = name
    .replace(/\.[a-z0-9]{2,5}$/i, '')
    .replace(/[_]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  return base.length >= 2 ? base.slice(0, 200) : 'Untitled material';
}
