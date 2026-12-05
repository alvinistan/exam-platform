import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';

/** contracts/openapi/knowledge-service.yaml → Autopilot*. */
export interface AutopilotSettings {
  perTopic: number;
  simple: number;
  medium: number;
  hard: number;
  publicPercent: number;
  /** Picture questions per topic from the book's own figures (0–5; 0 for none). */
  figures: number;
}

export interface PlannedTopic {
  sectionId: string;
  chapter: string;
  topic: string;
  nodeId: string | null;
  note: string | null;
}

export interface AutopilotPreview {
  material: string;
  chapters: number;
  topics: number;
  skipped: number;
  questions: number;
  writingCostUsd: number;
  free: boolean;
  plan: PlannedTopic[];
  blockers: string[];
  notes: string[];
}

export type RunStatus = 'RUNNING' | 'COMPLETED' | 'FAILED' | 'CANCELLED';
export type Stage = 'WAITING' | 'WRITING' | 'CHECKING' | 'SENDING' | 'DONE' | 'SKIPPED' | 'FAILED';

export interface AutopilotRun {
  id: string;
  materialId: string;
  examId: string;
  examTitle: string;
  categoryId: string;
  perTopic: number;
  mixSimple: number;
  mixMedium: number;
  mixHard: number;
  publicPercent: number;
  figuresPerTopic: number;
  status: RunStatus;
  error: string | null;
  createdAt: string;
  finishedAt: string | null;
}

export interface AutopilotTopic {
  id: string;
  position: number;
  moduleTitle: string;
  topicTitle: string;
  stage: Stage;
  requestIds: string[];
  written: number;
  sentPublic: number;
  sentMain: number;
  notSent: number;
  note: string | null;
}

export interface Totals {
  topics: number;
  done: number;
  failed: number;
  skipped: number;
  written: number;
  sentPublic: number;
  sentMain: number;
  notSent: number;
}

export interface AutopilotDetail {
  run: AutopilotRun;
  totals: Totals;
  topics: AutopilotTopic[];
}

export interface StartInput {
  materialId: string;
  categoryId: string | null;
  newCategoryName: string | null;
  examTitle: string;
  settings: AutopilotSettings;
}

export const autopilotKeys = {
  all: ['admin', 'ai', 'autopilot'] as const,
  runs: (materialId: string) => [...autopilotKeys.all, 'runs', materialId] as const,
  run: (id: string) => [...autopilotKeys.all, 'run', id] as const,
};

export const previewAutopilot = (materialId: string, settings: AutopilotSettings) =>
  apiFetch<AutopilotPreview>('/admin/ai/autopilot/preview', { method: 'POST', json: { materialId, settings } });

export const startAutopilot = (input: StartInput) =>
  apiFetch<AutopilotDetail>('/admin/ai/autopilot', { method: 'POST', json: input });

export const cancelAutopilot = (id: string) => apiFetch<AutopilotDetail>(`/admin/ai/autopilot/${id}/cancel`, { method: 'POST' });

export const useAutopilotRuns = (materialId: string, enabled: boolean) =>
  useQuery({
    queryKey: autopilotKeys.runs(materialId),
    queryFn: ({ signal }) => apiFetch<AutopilotDetail[]>(`/admin/ai/autopilot?materialId=${materialId}`, { signal }),
    enabled,
  });

/** Refreshes every 5 seconds while the run is going. */
export const useAutopilotRun = (id: string | undefined) =>
  useQuery({
    queryKey: autopilotKeys.run(id ?? ''),
    queryFn: ({ signal }) => apiFetch<AutopilotDetail>(`/admin/ai/autopilot/${id}`, { signal }),
    enabled: id !== undefined,
    refetchInterval: (q) => (q.state.data?.run.status === 'RUNNING' ? 5000 : false),
  });

export const STAGE_LABEL: Record<Stage, string> = {
  WAITING: 'Waiting',
  WRITING: 'Writing',
  CHECKING: 'Checking answers',
  SENDING: 'Sending',
  DONE: 'Done',
  SKIPPED: 'Skipped',
  FAILED: 'Failed',
};

export const RUN_LABEL: Record<RunStatus, string> = {
  RUNNING: 'Running',
  COMPLETED: 'Finished',
  FAILED: 'Failed',
  CANCELLED: 'Cancelled',
};
