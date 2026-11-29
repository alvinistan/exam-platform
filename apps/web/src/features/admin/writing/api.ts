import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';
import type { BadgeTone } from '@/components/ui';

/** contracts/openapi/knowledge-service.yaml → AI question writing (AI extension Phase 7). */
export type Mode = 'NEW' | 'VARIATION';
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
  status: 'DRAFT' | 'REJECTED';
  reviewNote: string | null;
  version: number;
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

export const useRequest = (id: string) =>
  useQuery({
    queryKey: writingKeys.detail(id),
    queryFn: ({ signal }) => apiFetch<Detail>(`/admin/ai/generation/${id}`, { signal }),
    refetchInterval: (q) => (running(q.state.data?.request.status) ? 3000 : false),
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
