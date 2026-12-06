import { useQuery } from '@tanstack/react-query';
import type { JSONContent } from '@tiptap/react';
import { apiFetch } from '@/lib/api/client';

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
  updatedBy: string | null;
  updatedAt: string;
  createdAt: string;
}

export interface DocumentVersion extends VersionHeader {
  body: JSONContent;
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

export const saveDraft = (documentId: string, editVersion: number, body: JSONContent) =>
  apiFetch<DocumentVersion>(`/admin/lessons/documents/${documentId}/draft`, {
    method: 'PUT',
    json: { body },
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
