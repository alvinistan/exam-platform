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
}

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
}

export interface MaterialFilters {
  curriculumId?: string | undefined;
  type?: MaterialType | undefined;
  status?: 'ACTIVE' | 'ARCHIVED' | undefined;
  q?: string | undefined;
  page: number;
  size: number;
}

/** File types the library accepts (checked again by content on the server). */
export const ACCEPT = '.pdf,.docx,.pptx,.png,.jpg,.jpeg,.webp';

export const libraryKeys = {
  all: ['admin', 'library'] as const,
  curricula: (includeArchived: boolean) => [...libraryKeys.all, 'curricula', includeArchived] as const,
  materials: (f: MaterialFilters) => [...libraryKeys.all, 'materials', f] as const,
  material: (id: string) => [...libraryKeys.all, 'material', id] as const,
};

const ifMatch = (version: number) => ({ 'If-Match': `"${version}"` });

export function useCurricula(includeArchived = false) {
  return useQuery({
    queryKey: libraryKeys.curricula(includeArchived),
    queryFn: ({ signal }) => apiFetch<Curriculum[]>('/admin/ai/curricula', { signal, query: { includeArchived } }),
  });
}

export function useMaterials(f: MaterialFilters) {
  return useQuery({
    queryKey: libraryKeys.materials(f),
    queryFn: ({ signal }) =>
      apiFetch<{ items: Material[]; page: PageMeta }>('/admin/ai/materials', {
        signal,
        query: { curriculumId: f.curriculumId, type: f.type, status: f.status, q: f.q, page: f.page, size: f.size },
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
  const url = `/api/admin/ai/materials/${materialId}/versions/${v.versionNo}/file`;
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
  const objectUrl = URL.createObjectURL(await response.blob());
  const a = document.createElement('a');
  a.href = objectUrl;
  a.download = v.originalFilename;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(objectUrl), 10_000);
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
  const base = name.replace(/\.[a-z0-9]{2,5}$/i, '').replace(/[_]+/g, ' ').replace(/\s+/g, ' ').trim();
  return base.length >= 2 ? base.slice(0, 200) : 'Untitled material';
}
