import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';
import type { DocumentVersion, Media, TopicInfo, VersionEvent } from '@/features/admin/learning/studio/studioApi';

export type QueueStatus = 'IN_REVIEW' | 'APPROVED';

export const SOURCE_NAMES = { MANUAL: 'Written by a person', AI: 'Written by AI', MIXED: 'AI and a person', IMPORT: 'Imported' };

/** contracts/openapi/content-service.yaml → LessonQueueItem. */
export interface QueueItem {
  documentId: string;
  versionId: string;
  number: number;
  status: QueueStatus;
  sourceType: 'MANUAL' | 'AI' | 'IMPORT' | 'MIXED';
  validationStatus: 'NOT_CHECKED' | 'PASSED' | 'WARNINGS' | 'FAILED';
  topicId: string;
  topicTitle: string;
  nodeId: string;
  nodeTitle: string;
  nodeExternalId: string | null;
  sectionName: string;
  categoryId: string;
  publishedNumber: number | null;
  submittedAt: string | null;
  submittedBy: string | null;
}

export interface ReviewView {
  topic: TopicInfo;
  documentId: string;
  version: DocumentVersion;
  /** The version students see now, to compare with; null when nothing is published. */
  published: DocumentVersion | null;
  media: Record<string, Media>;
  events: VersionEvent[];
}

export const lessonReviewKeys = {
  all: ['review', 'lessons'] as const,
  queue: (status: QueueStatus, page: number) => [...lessonReviewKeys.all, 'queue', status, page] as const,
  view: (documentId: string, number: number) => [...lessonReviewKeys.all, 'view', documentId, number] as const,
};

export function useLessonQueue(status: QueueStatus, page: number) {
  return useQuery({
    queryKey: lessonReviewKeys.queue(status, page),
    queryFn: ({ signal }) =>
      apiFetch<{ items: QueueItem[]; total: number }>('/review/lessons/queue', { signal, query: { status, page, size: 25 } }),
  });
}

export function useLessonReview(documentId: string, number: number) {
  return useQuery({
    queryKey: lessonReviewKeys.view(documentId, number),
    queryFn: ({ signal }) => apiFetch<ReviewView>(`/review/lessons/documents/${documentId}/versions/${number}`, { signal }),
  });
}

export type ReviewAction = 'approve' | 'send-back' | 'reject';

export const decide = (documentId: string, number: number, action: ReviewAction, note: string) =>
  apiFetch<ReviewView>(`/review/lessons/documents/${documentId}/versions/${number}/${action}`, {
    method: 'POST',
    json: note.trim() ? { note: note.trim() } : {},
  });
