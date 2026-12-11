import { useQuery } from '@tanstack/react-query';
import type { JSONContent } from '@tiptap/react';
import { apiFetch } from '@/lib/api/client';
import { ApiError } from '@/lib/api/problem';

/** Block allowlist keys (contracts/lesson-blocks.json). */
export type BlockKey =
  'heading' | 'paragraph' | 'list' | 'table' | 'image' | 'equation' | 'callout' | 'summary' | 'divider' | 'question' | 'download';

export type VersionStatus = 'DRAFT' | 'IN_REVIEW' | 'APPROVED' | 'PUBLISHED' | 'SUPERSEDED' | 'ARCHIVED' | 'REJECTED';
export type ValidationStatus = 'NOT_CHECKED' | 'PASSED' | 'WARNINGS' | 'FAILED';

export const STATUS_NAMES: Record<VersionStatus, string> = {
  DRAFT: 'Draft',
  IN_REVIEW: 'In review',
  APPROVED: 'Approved',
  PUBLISHED: 'Published',
  SUPERSEDED: 'Replaced',
  ARCHIVED: 'Archived',
  REJECTED: 'Rejected',
};

export interface Check {
  level: 'ERROR' | 'WARNING';
  code: string;
  message: string;
  path: string | null;
}

/** contracts/openapi/content-service.yaml → LessonTopicInfo. */
export interface TopicInfo {
  topicId: string;
  title: string;
  description: string | null;
  nodeId: string;
  nodeTitle: string;
  nodeExternalId: string | null;
  sectionId: string;
  sectionKey: string;
  sectionName: string;
  categoryId: string;
  allowedBlocks: BlockKey[];
}

export interface VersionHeader {
  id: string;
  number: number;
  status: VersionStatus;
  sourceType: 'MANUAL' | 'AI' | 'IMPORT' | 'MIXED';
  validationStatus: ValidationStatus;
  /** AI generation requests whose output went into the version. */
  generationRequestIds: string[];
  updatedBy: string | null;
  updatedAt: string;
  createdAt: string;
}

export interface DocumentVersion extends VersionHeader {
  body: JSONContent;
  promptRefs: {
    requestId: string;
    promptId: string;
    promptVersion: number;
    promptName: string;
    /** The AI's note to the reviewer (Learning Phase 11); never part of the lesson. */
    editorialNote?: string;
  }[];
  modelRefs: { provider: string | null; model: string | null }[];
  knowledgeIds: string[];
  packageVersion: string | null;
  costUsd: number;
  validationReport: Check[];
  editVersion: number;
  baseVersionNumber: number | null;
  mediaKeys: string[];
  words: number;
}

export interface VersionEvent {
  id: string;
  versionNumber: number;
  action: string;
  fromStatus: string | null;
  toStatus: string | null;
  note: string | null;
  actorId: string | null;
  createdAt: string;
}

export interface LessonDocument {
  id: string;
  draft: DocumentVersion | null;
  /** The version in review, or approved and waiting to be published. */
  pending: DocumentVersion | null;
  published: VersionHeader | null;
  versions: VersionHeader[];
  events: VersionEvent[];
}

export type RightsStatus = 'OWNED' | 'LICENSED' | 'CC_BY' | 'CC_BY_SA' | 'CC_BY_NC_SA' | 'PUBLIC_DOMAIN' | 'UNKNOWN';

export const RIGHTS_NAMES: Record<RightsStatus, string> = {
  OWNED: 'Ours',
  LICENSED: 'Licensed',
  CC_BY: 'CC BY',
  CC_BY_SA: 'CC BY-SA',
  CC_BY_NC_SA: 'CC BY-NC-SA',
  PUBLIC_DOMAIN: 'Public domain',
  UNKNOWN: 'Unknown',
};

export interface Media {
  key: string;
  categoryId: string;
  contentType: 'image/png' | 'image/jpeg' | 'application/pdf';
  sizeBytes: number;
  width: number | null;
  height: number | null;
  fileName: string | null;
  altText: string | null;
  caption: string | null;
  attribution: string | null;
  rightsStatus: RightsStatus;
  licenceNote: string | null;
  knowledgeIds: string[];
  reviewStatus: 'UNCHECKED' | 'CHECKED';
  usedBy: number;
  version: number;
  createdAt: string;
  /** A signed link that works for a few minutes. */
  url: string;
}

export interface TopicDocument {
  topic: TopicInfo;
  document: LessonDocument | null;
  media: Record<string, Media>;
}

export interface TopicState {
  topicId: string;
  documentId: string | null;
  draftNumber: number | null;
  draftValidation: ValidationStatus | null;
  pendingNumber: number | null;
  pendingStatus: 'IN_REVIEW' | 'APPROVED' | null;
  publishedNumber: number | null;
  updatedAt: string | null;
}

export interface MediaPage {
  items: Media[];
  total: number;
}

export interface MediaInput {
  altText: string | null;
  caption: string | null;
  attribution: string | null;
  rightsStatus: RightsStatus;
  licenceNote: string | null;
  knowledgeIds: string[];
  reviewStatus: 'UNCHECKED' | 'CHECKED';
  version: number;
}

export const studioKeys = {
  all: ['admin', 'studio'] as const,
  topic: (topicId: string) => [...studioKeys.all, 'topic', topicId] as const,
  states: (nodeId: string) => [...studioKeys.all, 'states', nodeId] as const,
  version: (documentId: string, number: number) => [...studioKeys.all, 'version', documentId, number] as const,
  media: (categoryId: string, kind: string, q: string, page: number) =>
    [...studioKeys.all, 'media', categoryId, kind, q, page] as const,
};

export function useTopicDocument(topicId: string | null) {
  return useQuery({
    queryKey: studioKeys.topic(topicId ?? ''),
    queryFn: ({ signal }) => apiFetch<TopicDocument>(`/admin/lessons/topics/${topicId ?? ''}/document`, { signal }),
    enabled: topicId !== null,
    // the editor owns the draft once it is open; refetching would only replace it with an older copy
    refetchOnWindowFocus: false,
  });
}

export function useTopicStates(nodeId: string | null) {
  return useQuery({
    queryKey: studioKeys.states(nodeId ?? ''),
    queryFn: ({ signal }) => apiFetch<TopicState[]>(`/admin/lessons/nodes/${nodeId ?? ''}/documents`, { signal }),
    enabled: nodeId !== null,
  });
}

export function useDocumentVersion(documentId: string, number: number | null) {
  return useQuery({
    queryKey: studioKeys.version(documentId, number ?? 0),
    queryFn: ({ signal }) =>
      apiFetch<{ version: DocumentVersion; media: Record<string, Media> }>(
        `/admin/lessons/documents/${documentId}/versions/${number ?? 0}`,
        { signal },
      ),
    enabled: number !== null,
  });
}

export function useMediaLibrary(categoryId: string, kind: 'IMAGE' | 'PDF' | '', q: string, page: number) {
  return useQuery({
    queryKey: studioKeys.media(categoryId, kind, q, page),
    queryFn: ({ signal }) =>
      apiFetch<MediaPage>(`/admin/lessons/categories/${categoryId}/media`, {
        signal,
        query: { kind: kind || undefined, q: q || undefined, page, size: 24 },
      }),
  });
}

export const createDraft = (topicId: string, fromVersion: number | null) =>
  apiFetch<TopicDocument>(`/admin/lessons/topics/${topicId}/draft`, { method: 'POST', json: { fromVersion } });

export const saveDraft = (documentId: string, editVersion: number, body: JSONContent, generationRequestIds: string[] = []) =>
  apiFetch<DocumentVersion>(`/admin/lessons/documents/${documentId}/draft`, {
    method: 'PUT',
    json: { body, generationRequestIds },
    headers: { 'If-Match': `"${editVersion}"` },
  });

export const discardDraft = (documentId: string) =>
  apiFetch<undefined>(`/admin/lessons/documents/${documentId}/draft`, { method: 'DELETE' });

export function uploadMedia(categoryId: string, file: File) {
  const form = new FormData();
  form.append('file', file);
  return apiFetch<Media>(`/admin/lessons/categories/${categoryId}/media`, { method: 'POST', form });
}

export const updateMedia = (key: string, input: MediaInput) =>
  apiFetch<Media>(`/admin/lessons/media/${key}`, { method: 'PUT', json: input });

export const deleteMedia = (key: string) => apiFetch<undefined>(`/admin/lessons/media/${key}`, { method: 'DELETE' });

export const isPdf = (m: Pick<Media, 'contentType'>) => m.contentType === 'application/pdf';

/** Ready to appear in a published lesson (Phase 9 refuses the others). */
export const publishable = (m: Pick<Media, 'rightsStatus' | 'reviewStatus'>) =>
  m.reviewStatus === 'CHECKED' && m.rightsStatus !== 'UNKNOWN';

// --- AI generation (Learning Phase 8, knowledge-service) -----------------------------------------------------------

export type Qualification = 'AS' | 'A_LEVEL';
export type GenerationStatus = 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED_VALIDATION' | 'FAILED' | 'CANCELLED';

export interface PlanItem {
  promptId: string;
  promptName: string;
  promptKey: string;
  versionId: string;
  versionNumber: number;
  outputFormat: 'LESSON_BLOCKS' | 'JSON';
  knowledgeScope: string;
  qualification: Qualification | null;
  packageLabel: string | null;
  evidence: { id: string; title: string; level: string }[];
  evidenceChars: number;
  tokensIn: number;
  tokensOut: number;
  blockedReason: string | null;
}

export interface GenerationPlan {
  topicId: string;
  topicTitle: string;
  sectionKey: string;
  items: PlanItem[];
  model: string | null;
  free: boolean;
  costUsd: number;
  monthLeftUsd: number;
  dayLeftUsd: number;
  blockedReason: string | null;
  reuse: { versionNumber: number; status: string }[];
}

export interface GenerationRequest {
  id: string;
  batchId: string;
  sectionKey: string;
  sectionTopicId: string;
  topicTitle: string;
  promptId: string;
  promptVersionNumber: number;
  promptName: string;
  promptKey: string;
  outputFormat: 'LESSON_BLOCKS' | 'JSON';
  knowledgeScope: string;
  qualification: Qualification | null;
  packageCode: string | null;
  packageVersion: string | null;
  retrievedIds: string[];
  status: GenerationStatus;
  /** SUCCEEDED: {doc, citations, objectives} or {json}; FAILED_VALIDATION: {raw}. */
  output: {
    doc?: JSONContent;
    citations?: string[];
    objectives?: string[];
    /** For the reviewer only (Phase 11). */
    editorialNote?: string;
    json?: unknown;
    raw?: string;
  } | null;
  validation: { level: string; code: string; message: string }[];
  tokensIn: number | null;
  tokensOut: number | null;
  costUsd: number;
  provider: string | null;
  model: string | null;
  error: string | null;
  createdAt: string;
  finishedAt: string | null;
}

const active = (r: GenerationRequest) => r.status === 'QUEUED' || r.status === 'RUNNING';

export const generationKeys = {
  all: ['admin', 'lesson-generations'] as const,
  plan: (topicId: string, q: string) => [...generationKeys.all, 'plan', topicId, q] as const,
  topic: (topicId: string) => [...generationKeys.all, 'topic', topicId] as const,
};

export function useGenerationPlan(topicId: string, qualification: Qualification | '') {
  return useQuery({
    queryKey: generationKeys.plan(topicId, qualification),
    queryFn: ({ signal }) =>
      apiFetch<GenerationPlan>('/admin/ai/lesson-generations/plan', {
        method: 'POST',
        signal,
        json: { topicId, qualification: qualification || null },
      }),
    refetchOnWindowFocus: false,
  });
}

/** The topic's latest requests; polled every 2 seconds while any is queued or running. */
export function useTopicGenerations(topicId: string) {
  return useQuery({
    queryKey: generationKeys.topic(topicId),
    queryFn: ({ signal }) => apiFetch<GenerationRequest[]>('/admin/ai/lesson-generations', { signal, query: { topicId } }),
    refetchInterval: (q) => (q.state.data?.some(active) ? 2000 : false),
  });
}

export const startGeneration = (topicId: string, qualification: Qualification | '', confirmReuse: boolean) =>
  apiFetch<{ batchId: string; requests: GenerationRequest[] }>('/admin/ai/lesson-generations', {
    method: 'POST',
    json: { topicId, qualification: qualification || null, confirmReuse },
  });

export const cancelGeneration = (id: string) =>
  apiFetch<GenerationRequest>(`/admin/ai/lesson-generations/${id}/cancel`, { method: 'POST' });

/** Puts AI output into the topic's lesson on the server: a new draft, or added to the end of the open one. */
export const applyGeneratedOutput = (
  topicId: string,
  requestId: string,
  mode: 'NEW_DRAFT' | 'APPEND',
  editVersion: number | null,
) =>
  apiFetch<TopicDocument>(`/admin/lessons/topics/${topicId}/generated`, {
    method: 'POST',
    json: { requestId, mode, editVersion },
  });

// --- review and publication (Learning Phase 9) ---------------------------------------------------------------------

const note = (text: string | null | undefined) => (text && text.trim() ? { note: text.trim() } : {});

/** Sends the draft for review; editVersion must be the draft's current one. */
export const submitDraft = (documentId: string, editVersion: number, text?: string) =>
  apiFetch<TopicDocument>(`/admin/lessons/documents/${documentId}/submit`, {
    method: 'POST',
    json: note(text),
    headers: { 'If-Match': `"${editVersion}"` },
  });

export const publishVersion = (documentId: string, number: number, text?: string) =>
  apiFetch<TopicDocument>(`/admin/lessons/documents/${documentId}/versions/${number}/publish`, {
    method: 'POST',
    json: note(text),
  });

/** Puts a version published before (replaced or archived) back in front of students. */
export const rollBackVersion = (documentId: string, number: number, text?: string) =>
  apiFetch<TopicDocument>(`/admin/lessons/documents/${documentId}/versions/${number}/rollback`, {
    method: 'POST',
    json: note(text),
  });

export const unpublish = (documentId: string, text: string) =>
  apiFetch<TopicDocument>(`/admin/lessons/documents/${documentId}/unpublish`, { method: 'POST', json: note(text) });

/** The files a publish was refused for. */
export const mediaProblems = (error: unknown) => (error instanceof ApiError ? (error.problem?.mediaProblems ?? []) : []);
