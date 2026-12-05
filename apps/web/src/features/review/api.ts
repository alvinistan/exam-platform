import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';
import type { PageMeta } from '@/features/exams/api';
import type { QuestionDetail } from '@/features/admin/questions/api';
import type { BadgeTone } from '@/components/ui';

/** contracts/openapi/catalog-service.yaml → Review (AI extension Phase 9). Reviewers and administrators. */
export type ReviewState = 'TO_REVIEW' | 'NEEDS_CHANGES' | 'REVIEWED' | 'PUBLISHED' | 'REJECTED' | 'ALL';
export type Decision = 'APPROVE' | 'SEND_BACK' | 'REJECT';
export type CheckStatus = 'PASS' | 'PASS_WITH_WARNINGS' | 'NEEDS_REVIEW' | 'INSUFFICIENT_EVIDENCE';

export interface ReviewItem {
  questionId: string;
  bank: 'MAIN' | 'TRIAL';
  status: 'DRAFT' | 'REVIEWED' | 'PUBLISHED' | 'ARCHIVED';
  needsChanges: boolean;
  stemText: string;
  difficulty: 'SIMPLE' | 'MEDIUM' | 'HARD';
  topicTitle: string;
  subjectTitle: string;
  topicName: string;
  checkStatus: CheckStatus | null;
  answerSource: 'WRITER' | 'ADMIN';
  writerModel: string;
  checkerModel: string | null;
  categoryId: string | null;
  sentAt: string;
  reviewedAt: string | null;
  reviewNote: string | null;
}

export interface Provenance {
  generatedQuestionId: string;
  bank: 'MAIN' | 'TRIAL';
  questionId: string;
  requestId: string;
  categoryId: string | null;
  topicName: string;
  curriculum: string;
  evidence: { title: string; pageFrom: number; pageTo: number }[];
  writerModel: string;
  writerPrompt: string;
  checkerModel: string | null;
  checkerPrompt: string | null;
  checkStatus: CheckStatus | null;
  checkReasons: string[];
  checkerAnswer: string | null;
  checkerQuote: string | null;
  quoteFound: boolean;
  answerSource: 'WRITER' | 'ADMIN';
  answerNote: string | null;
  sentBy: string;
  sentAt: string;
  reviewedBy: string | null;
  reviewedAt: string | null;
  reviewNote: string | null;
  needsChanges: boolean;
  /** The labelled picture a question was made from (Phase 12). */
  image: { mediaKey: string; annotationId: string; revision: number } | null;
}

export interface ReviewDetail {
  question: QuestionDetail;
  provenance: Provenance;
}

export const STATES: { value: ReviewState; label: string }[] = [
  { value: 'TO_REVIEW', label: 'To review' },
  { value: 'NEEDS_CHANGES', label: 'Sent back' },
  { value: 'REVIEWED', label: 'Reviewed' },
  { value: 'PUBLISHED', label: 'Published' },
  { value: 'REJECTED', label: 'Rejected' },
  { value: 'ALL', label: 'All' },
];

export const BANK: Record<'MAIN' | 'TRIAL', string> = { MAIN: 'Main bank', TRIAL: 'Free Public bank' };

export const CHECK: Record<CheckStatus, { label: string; tone: BadgeTone }> = {
  PASS: { label: 'Checker agreed', tone: 'free' },
  PASS_WITH_WARNINGS: { label: 'Checker agreed, with remarks', tone: 'warning' },
  NEEDS_REVIEW: { label: 'Models disagreed', tone: 'danger' },
  INSUFFICIENT_EVIDENCE: { label: 'Not enough evidence', tone: 'warning' },
};

/** The question's place in review, in plain words. */
export function stage(status: ReviewItem['status'], needsChanges: boolean): { label: string; tone: BadgeTone } {
  if (status === 'DRAFT') return needsChanges ? { label: 'Sent back', tone: 'danger' } : { label: 'To review', tone: 'warning' };
  if (status === 'REVIEWED') return { label: 'Reviewed', tone: 'primary' };
  if (status === 'PUBLISHED') return { label: 'Published', tone: 'free' };
  return { label: 'Rejected', tone: 'neutral' };
}

export const reviewKeys = {
  all: ['review'] as const,
  list: (state: ReviewState, page: number) => [...reviewKeys.all, 'list', state, page] as const,
  detail: (id: string) => [...reviewKeys.all, 'detail', id] as const,
};

export const useReviewList = (state: ReviewState, page: number) =>
  useQuery({
    queryKey: reviewKeys.list(state, page),
    queryFn: ({ signal }) =>
      apiFetch<{ items: ReviewItem[]; page: PageMeta }>('/review/ai-questions', {
        signal,
        query: { state, page, size: 25 },
      }),
    placeholderData: keepPreviousData,
  });

export const useReviewDetail = (id: string) =>
  useQuery({
    queryKey: reviewKeys.detail(id),
    queryFn: ({ signal }) => apiFetch<ReviewDetail>(`/review/ai-questions/${id}`, { signal }),
  });

export const decide = (id: string, decision: Decision, note: string | null) =>
  apiFetch<ReviewDetail>(`/review/ai-questions/${id}/decision`, { method: 'POST', json: { decision, note } });

export const publish = (id: string) => apiFetch<ReviewDetail>(`/review/ai-questions/${id}/publish`, { method: 'POST' });
