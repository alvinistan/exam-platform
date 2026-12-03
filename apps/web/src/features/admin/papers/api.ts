import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';
import { ApiError, isProblem } from '@/lib/api/problem';
import { getAccessToken, refreshAccessToken } from '@/lib/auth/session';
import type { BadgeTone } from '@/components/ui';

/** contracts/openapi/knowledge-service.yaml → past papers (AI extension Phase 6). */
export type Method = 'RULES' | 'AI';
export type ExtractionStatus = 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED';
export type Review = 'PROPOSED' | 'APPROVED' | 'REJECTED';
export type Difficulty = 'SIMPLE' | 'MEDIUM' | 'HARD';

export interface Extraction {
  id: string;
  paperVersionId: string;
  paperMaterialId: string;
  paperTitle: string;
  paperVersionNo: number;
  markSchemeVersionId: string | null;
  markSchemeMaterialId: string | null;
  markSchemeTitle: string | null;
  curriculumId: string;
  method: Method;
  status: ExtractionStatus;
  error: string | null;
  subject: string;
  module: string;
  sourceLabel: string;
  jobId: string | null;
  warnings: string[];
  counts: { total: number; approved: number; rejected: number; withAnswer: number; needsFigure: number };
  createdAt: string;
  finishedAt: string | null;
  version: number;
}

export interface PaperQuestion {
  id: string;
  extractionId: string;
  number: number;
  pageFrom: number;
  pageTo: number;
  question: string;
  options: string[];
  type: 'SINGLE' | 'MULTI';
  correct: string | null;
  answerSource: 'MARK_SCHEME' | 'ADMIN' | null;
  foundBy: 'RULES' | 'AI' | 'ADMIN';
  needsFigure: boolean;
  topic: string | null;
  suggestedNodeId: string | null;
  suggestedNodeName: string | null;
  difficulty: Difficulty;
  seconds: number;
  warnings: string[];
  status: Review;
  version: number;
}

export interface Detail {
  extraction: Extraction;
  questions: { question: PaperQuestion; problems: string[] }[];
}

export interface QuestionInput {
  question: string;
  options: string[];
  type: 'SINGLE' | 'MULTI';
  correct: string | null;
  needsFigure: boolean;
  topic: string | null;
  difficulty: Difficulty;
  seconds: number;
  status: Review;
}

export const paperKeys = {
  all: ['admin', 'papers'] as const,
  list: () => [...paperKeys.all, 'list'] as const,
  detail: (id: string) => [...paperKeys.all, 'detail', id] as const,
};

const running = (s: ExtractionStatus | undefined) => s === 'QUEUED' || s === 'RUNNING';

export const useExtractions = () =>
  useQuery({
    queryKey: paperKeys.list(),
    queryFn: ({ signal }) => apiFetch<Extraction[]>('/admin/ai/papers', { signal }),
    refetchInterval: (q) => (q.state.data?.some((e) => running(e.status)) ? 3000 : false),
  });

export const useExtraction = (id: string) =>
  useQuery({
    queryKey: paperKeys.detail(id),
    queryFn: ({ signal }) => apiFetch<Detail>(`/admin/ai/papers/${id}`, { signal }),
    refetchInterval: (q) => (running(q.state.data?.extraction.status) ? 3000 : false),
  });

export const startExtraction = (input: {
  paperMaterialId: string;
  markSchemeMaterialId: string | null;
  method: Method;
  subject: string | null;
  module: string | null;
  sourceLabel: string | null;
}) => apiFetch<Detail>('/admin/ai/papers', { method: 'POST', json: input });

export const updateQuestion = (q: PaperQuestion, input: QuestionInput) =>
  apiFetch<Detail>(`/admin/ai/papers/${q.extractionId}/questions/${q.id}`, {
    method: 'PUT',
    json: input,
    headers: { 'If-Match': `"${q.version}"` },
  });

export const addQuestion = (extractionId: string, number: number, page: number, question: QuestionInput) =>
  apiFetch<Detail>(`/admin/ai/papers/${extractionId}/questions`, { method: 'POST', json: { number, page, question } });

export const approveReady = (extractionId: string) =>
  apiFetch<{ approved: number }>(`/admin/ai/papers/${extractionId}/approve-ready`, { method: 'POST' });

export const inputOf = (q: PaperQuestion): QuestionInput => ({
  question: q.question,
  options: q.options,
  type: q.type,
  correct: q.correct,
  needsFigure: q.needsFigure,
  topic: q.topic,
  difficulty: q.difficulty,
  seconds: q.seconds,
  status: q.status,
});

/** Downloads the import file (it needs the access token, so a plain link can't fetch it). */
export async function downloadExport(extractionId: string, format: 'xlsx' | 'csv'): Promise<void> {
  const url = `/api/admin/ai/papers/${extractionId}/export?format=${format}`;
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
  const name = /filename="?([^";]+)"?/.exec(response.headers.get('Content-Disposition') ?? '')?.[1] ?? `questions.${format}`;
  const objectUrl = URL.createObjectURL(await response.blob());
  const a = document.createElement('a');
  a.href = objectUrl;
  a.download = name;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(objectUrl), 10_000);
}

export const EXTRACTION_STATUS: Record<ExtractionStatus, { label: string; tone: BadgeTone }> = {
  QUEUED: { label: 'Waiting', tone: 'neutral' },
  RUNNING: { label: 'Reading', tone: 'primary' },
  COMPLETED: { label: 'Ready to review', tone: 'free' },
  FAILED: { label: 'Failed', tone: 'danger' },
};
