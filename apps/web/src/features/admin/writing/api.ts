import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';
import { fetchAdminBlob } from '../library/api';
import type { BadgeTone } from '@/components/ui';

/** contracts/openapi/knowledge-service.yaml → AI question writing (Phase 7) and answer checks (Phase 8). */
/** FIGURES: picture questions made from a book's own figures and captions, without AI (book autopilot). */
export type Mode = 'NEW' | 'VARIATION' | 'FIGURES';
export type RequestStatus = 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED' | 'CANCELLED';
export type Difficulty = 'SIMPLE' | 'MEDIUM' | 'HARD' | 'MIXED';

export interface Seed {
  question: string;
  options: string[];
  correct: string;
  explanation?: string | null;
}

export interface Evidence {
  id: string;
  chunkId: string;
  materialId: string;
  title: string;
  pageFrom: number;
  pageTo: number;
}

export interface WritingRequest {
  id: string;
  curriculumId: string;
  nodeId: string;
  nodeName: string;
  mode: Mode;
  seed: Seed | null;
  count: number;
  difficulty: Difficulty;
  subject: string;
  module: string;
  topic: string;
  instructions: string | null;
  status: RequestStatus;
  modelName: string | null;
  promptVersion: string | null;
  evidence: Evidence[];
  made: number;
  dropped: number;
  rejected: number;
  warnings: string[];
  error: string | null;
  jobId: string | null;
  createdAt: string;
  finishedAt: string | null;
  version: number;
  check: CheckRun;
  /** The exam topic the questions are for, from Topic needs (Phase 11); null when not given. */
  target: Target | null;
}

export type TargetReason = 'WEAK_TOPIC' | 'LOW_SUPPLY' | 'NO_QUESTIONS' | 'OTHER';

export interface Target {
  examId: string;
  examTitle: string;
  topicId: string;
  topicTitle: string;
  reason: TargetReason;
}

export const TARGET_REASON: Record<TargetReason, string> = {
  WEAK_TOPIC: 'students struggle here',
  LOW_SUPPLY: 'too few questions for students’ levels',
  NO_QUESTIONS: 'no questions yet',
  OTHER: 'chosen by an administrator',
};

export interface CheckRun {
  status: RequestStatus | null;
  jobId: string | null;
  modelName: string | null;
  warnings: string[];
  error: string | null;
}

export type CheckStatus = 'PASS' | 'PASS_WITH_WARNINGS' | 'NEEDS_REVIEW' | 'FAIL' | 'INSUFFICIENT_EVIDENCE';

export interface Issue {
  code: string;
  note: string;
}

/** The newest independent check of a question. */
export interface Check {
  id: string;
  status: CheckStatus;
  modelName: string;
  provider: string;
  sameProvider: boolean;
  proposedAnswer: string;
  checkerAnswer: string | null;
  agrees: boolean;
  confidence: 'LOW' | 'MEDIUM' | 'HIGH' | null;
  supported: boolean | null;
  quote: string | null;
  quoteFound: boolean;
  issues: Issue[];
  reasons: string[];
  createdAt: string;
}

export interface WrittenQuestion {
  id: string;
  requestId: string;
  position: number;
  question: string;
  options: string[];
  correct: string;
  explanation: string;
  keyPoints: string[];
  difficulty: 'SIMPLE' | 'MEDIUM' | 'HARD';
  evidence: Evidence[];
  warnings: string[];
  status: 'DRAFT' | 'REJECTED' | 'SENT';
  reviewNote: string | null;
  version: number;
  answerSource: 'WRITER' | 'ADMIN';
  answerNote: string | null;
  check: Check | null;
  /** Why it can't be sent to the question bank yet; null when it can (the server's rule). */
  sendBlocker: string | null;
  /** The question it became in the question bank, once sent. */
  sentQuestionId: string | null;
  /** MAIN, or TRIAL (the Free Public bank). */
  sentBank: 'MAIN' | 'TRIAL' | null;
  sentAt: string | null;
  /** The book figure shown with this question (a picture question), or null. */
  figureId: string | null;
}

export interface Detail {
  request: WritingRequest;
  questions: WrittenQuestion[];
}

export interface RequestInput {
  nodeId: string;
  mode: Mode;
  seed: Seed | null;
  count: number;
  difficulty: Difficulty;
  subject: string | null;
  module: string | null;
  topic: string | null;
  instructions: string | null;
  target?: Target | null;
}

export interface Preview {
  model: string | null;
  free: boolean;
  evidence: { title: string; pageFrom: number; pageTo: number }[];
  calls: number;
  tokensIn: number;
  tokensOut: number;
  costUsd: number;
  monthLeftUsd: number;
  dayLeftUsd: number;
  jobLimitUsd: number;
  blockedReason: string | null;
}

export const STATUS: Record<RequestStatus, { label: string; tone: BadgeTone }> = {
  QUEUED: { label: 'Waiting', tone: 'neutral' },
  RUNNING: { label: 'Writing', tone: 'primary' },
  COMPLETED: { label: 'Done', tone: 'free' },
  FAILED: { label: 'Failed', tone: 'danger' },
  CANCELLED: { label: 'Cancelled', tone: 'neutral' },
};

export const CHECK: Record<CheckStatus, { label: string; tone: BadgeTone }> = {
  PASS: { label: 'Checked: agrees', tone: 'free' },
  PASS_WITH_WARNINGS: { label: 'Agrees, with remarks', tone: 'warning' },
  NEEDS_REVIEW: { label: 'Answers differ', tone: 'danger' },
  FAIL: { label: 'Failed the check', tone: 'danger' },
  INSUFFICIENT_EVIDENCE: { label: 'Not enough evidence', tone: 'warning' },
};

export const writingKeys = {
  all: ['admin', 'writing'] as const,
  list: () => [...writingKeys.all, 'list'] as const,
  detail: (id: string) => [...writingKeys.all, 'detail', id] as const,
};

const running = (s: RequestStatus | undefined) => s === 'QUEUED' || s === 'RUNNING';

export const useRequests = () =>
  useQuery({
    queryKey: writingKeys.list(),
    queryFn: ({ signal }) => apiFetch<WritingRequest[]>('/admin/ai/generation', { signal }),
    refetchInterval: (q) => (q.state.data?.some((r) => running(r.status)) ? 3000 : false),
  });

/** Requests written for one exam (Phase 11). */
export const useRequestsForExam = (examId: string) =>
  useQuery({
    queryKey: [...writingKeys.list(), 'exam', examId] as const,
    queryFn: ({ signal }) => apiFetch<WritingRequest[]>('/admin/ai/generation', { signal, query: { examId } }),
    enabled: examId !== '',
  });

export const useRequest = (id: string) =>
  useQuery({
    queryKey: writingKeys.detail(id),
    queryFn: ({ signal }) => apiFetch<Detail>(`/admin/ai/generation/${id}`, { signal }),
    refetchInterval: (q) =>
      running(q.state.data?.request.status) || running(q.state.data?.request.check.status ?? undefined) ? 3000 : false,
  });

export const previewRequest = (input: RequestInput) =>
  apiFetch<Preview>('/admin/ai/generation/preview', { method: 'POST', json: input });

export const startRequest = (input: RequestInput) => apiFetch<Detail>('/admin/ai/generation', { method: 'POST', json: input });

export const reviewQuestion = (q: WrittenQuestion, status: 'DRAFT' | 'REJECTED', note: string | null) =>
  apiFetch<Detail>(`/admin/ai/generation/${q.requestId}/questions/${q.id}`, {
    method: 'PUT',
    json: { status, note },
    headers: { 'If-Match': `"${q.version}"` },
  });

export type CheckScope = 'UNCHECKED' | 'ALL' | 'QUESTION';

export interface CheckInput {
  scope: CheckScope;
  questionId?: string | null;
}

export interface CheckPreview {
  model: string | null;
  free: boolean;
  questions: number;
  tokensIn: number;
  tokensOut: number;
  costUsd: number;
  monthLeftUsd: number;
  dayLeftUsd: number;
  jobLimitUsd: number;
  blockedReason: string | null;
}

export const previewCheck = (requestId: string, input: CheckInput) =>
  apiFetch<CheckPreview>(`/admin/ai/generation/${requestId}/check/preview`, { method: 'POST', json: input });

export const startCheck = (requestId: string, input: CheckInput) =>
  apiFetch<Detail>(`/admin/ai/generation/${requestId}/check`, { method: 'POST', json: input });

export const decideAnswer = (q: WrittenQuestion, correct: string, note: string | null) =>
  apiFetch<Detail>(`/admin/ai/generation/${q.requestId}/questions/${q.id}/answer`, {
    method: 'PUT',
    json: { correct, note },
    headers: { 'If-Match': `"${q.version}"` },
  });

export type TargetBank = 'MAIN' | 'TRIAL';
export const BANK_LABEL: Record<TargetBank, string> = { MAIN: 'Main bank', TRIAL: 'Free Public bank' };

export interface SendResult {
  sent: number;
  skipped: { questionId: string; position: number; reason: string }[];
  stoppedBecause: string | null;
  detail: Detail;
}

export const useBankStatus = () =>
  useQuery({
    queryKey: [...writingKeys.all, 'bank-status'] as const,
    queryFn: ({ signal }) => apiFetch<{ configured: boolean }>('/admin/ai/question-bank/status', { signal }),
    staleTime: 60_000,
  });

export const sendToBank = (requestId: string, input: { questionIds: string[] | null; topicId: string; bank: TargetBank }) =>
  apiFetch<SendResult>(`/admin/ai/generation/${requestId}/send`, { method: 'POST', json: input });

export const cancelJob = (jobId: string) => apiFetch<unknown>(`/admin/ai/jobs/${jobId}/cancel`, { method: 'POST' });

const usd = new Intl.NumberFormat('en-US', {
  style: 'currency',
  currency: 'USD',
  minimumFractionDigits: 2,
  maximumFractionDigits: 4,
});
export const money = (n: number) => usd.format(n);
export const pages = (e: { pageFrom: number; pageTo: number }) =>
  e.pageFrom === e.pageTo ? `p. ${e.pageFrom}` : `pp. ${e.pageFrom}–${e.pageTo}`;

export const fetchFigure = (figureId: string) => fetchAdminBlob(`/api/admin/ai/figures/${figureId}/image`);
