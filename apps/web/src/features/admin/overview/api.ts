import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';

/** contracts/openapi/knowledge-service.yaml → getAiOverview (AI extension Phase 13). Days are UTC, like the budgets. */
export interface Budget {
  limitUsd: number;
  spentUsd: number;
  /** Null when the budget is $0 (paid calls blocked). */
  percent: number | null;
}

export interface Day {
  day: string;
  costUsd: number;
  calls: number;
  failed: number;
  blocked: number;
  cached: number;
  savedUsd: number;
}

export interface Group {
  key: string;
  label: string;
  calls: number;
  failed: number;
  blocked: number;
  cached: number;
  tokensIn: number;
  tokensOut: number;
  costUsd: number;
  savedUsd: number;
  avgLatencyMs: number | null;
}

export interface JobType {
  type: string;
  queued: number;
  running: number;
  stuck: number;
  succeeded: number;
  failed: number;
  cancelled: number;
  oldestWaitingSeconds: number | null;
  avgRunSeconds: number | null;
}

export interface Failure {
  id: string;
  type: string;
  error: string | null;
  attempts: number;
  finishedAt: string;
}

export interface Overview {
  generatedAt: string;
  month: Budget;
  today: Budget;
  jobLimitUsd: number;
  monthSavedUsd: number;
  monthCachedCalls: number;
  cachedEmbeddings: number;
  warnings: { level: 'WARNING' | 'DANGER'; area: 'BUDGET' | 'CALLS' | 'JOBS'; message: string }[];
  days: Day[];
  byTask: Group[];
  byModel: Group[];
  jobs: JobType[];
  recentFailures: Failure[];
  waiting: {
    materialsToApprove: number;
    draftsToCheck: number;
    draftsToDecide: number;
    draftsToSend: number;
    labelsToApprove: number;
  };
}

export const overviewKeys = { all: ['admin', 'ai-overview'] as const, days: (d: number) => ['admin', 'ai-overview', d] as const };

export const useOverview = (days: number) =>
  useQuery({
    queryKey: overviewKeys.days(days),
    queryFn: ({ signal }) => apiFetch<Overview>('/admin/ai/overview', { signal, query: { days } }),
    refetchInterval: 60_000,
  });

export const retryJob = (jobId: string) => apiFetch<unknown>(`/admin/ai/jobs/${jobId}/retry`, { method: 'POST' });

export const JOB_LABEL: Record<string, string> = {
  DOCUMENT_PROCESSING: 'Reading documents',
  INDEXING: 'Indexing for search',
  EMBEDDING: 'Making search data (embeddings)',
  GRAPH_BUILD: 'Knowledge map',
  GRAPH_CONCEPTS: 'Concept suggestions',
  PAPER_EXTRACTION: 'Reading past papers',
  GENERATION: 'AI question writing',
  ANSWER_CHECK: 'Answer checks',
  AUTOPILOT: 'Book autopilot',
};
