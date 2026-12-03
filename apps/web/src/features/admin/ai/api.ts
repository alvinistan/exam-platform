import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';

/** contracts/openapi/knowledge-service.yaml → AI settings and retrieval (AI extension Phase 5). */
export type Provider = 'OPENAI' | 'GEMINI' | 'COMPATIBLE';
export type AiTask = 'EMBEDDING' | 'GENERATION' | 'VALIDATION' | 'EXTRACTION' | 'IMAGE';
export type BudgetScope = 'MONTH' | 'DAY' | 'JOB';
export type UsageStatus = 'RESERVED' | 'SUCCEEDED' | 'FAILED' | 'BLOCKED' | 'UNKNOWN';

export interface ProviderStatus {
  provider: Provider;
  name: string;
  configured: boolean;
  baseUrl: string;
}

export interface AiModel {
  id: string;
  provider: Provider;
  model: string;
  displayName: string;
  forEmbedding: boolean;
  forText: boolean;
  free: boolean;
  inputPricePerMtok: number | null;
  outputPricePerMtok: number | null;
  enabled: boolean;
  notes: string | null;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface ModelInput {
  provider: Provider;
  model: string;
  displayName: string;
  forEmbedding: boolean;
  forText: boolean;
  free: boolean;
  inputPricePerMtok: number | null;
  outputPricePerMtok: number | null;
  enabled: boolean;
  notes: string | null;
}

export interface TaskSetting {
  task: AiTask;
  modelId: string | null;
  model: AiModel | null;
  allowSameProvider: boolean;
  version: number;
  updatedBy: string | null;
  updatedAt: string;
}

export interface Budget {
  scope: BudgetScope;
  limitUsd: number;
  spentUsd: number | null;
  version: number;
  updatedAt: string;
}

export interface Usage {
  id: string;
  createdAt: string;
  finishedAt: string | null;
  jobId: string | null;
  task: AiTask;
  modelId: string | null;
  provider: string;
  model: string;
  status: UsageStatus;
  tokensIn: number;
  tokensOut: number;
  tokensEstimated: boolean;
  costUsd: number;
  latencyMs: number | null;
  error: string | null;
}

export interface UsagePage {
  summary: {
    monthUsd: number;
    todayUsd: number;
    monthCalls: number;
    monthBlocked: number;
    monthFailed: number;
    monthStart: string;
    dayStart: string;
  };
  items: Usage[];
  page: number;
  size: number;
  totalElements: number;
}

export interface SearchHit {
  chunkId: string;
  materialId: string;
  materialTitle: string;
  versionNo: number;
  sectionId: string | null;
  sectionTitle: string | null;
  pageFrom: number;
  pageTo: number;
  text: string;
  keywordRank: number | null;
  meaningRank: number | null;
  similarity: number | null;
  score: number;
}

export interface SearchResult {
  mode: 'HYBRID' | 'KEYWORD_ONLY';
  notice: string | null;
  hits: SearchHit[];
}

export interface IndexStatus {
  materialId: string;
  versionNo: number;
  approved: boolean;
  chunkedAt: string | null;
  chunks: number;
  embedded: number;
  embeddedWithOtherModel: number;
  embeddingModel: string | null;
  canEmbed: boolean;
}

export const PROVIDERS: { value: Provider; label: string }[] = [
  { value: 'OPENAI', label: 'OpenAI' },
  { value: 'GEMINI', label: 'Google Gemini' },
  { value: 'COMPATIBLE', label: 'Other (OpenAI-compatible)' },
];

export const TASKS: { value: AiTask; label: string; help: string }[] = [
  { value: 'EMBEDDING', label: 'Embeddings', help: 'Turns material into numbers for meaning search. Needs an embedding model.' },
  { value: 'GENERATION', label: 'Writing questions', help: 'Drafts questions from approved material (Phase 7).' },
  { value: 'VALIDATION', label: 'Checking questions', help: 'Checks each draft independently (Phase 8).' },
  { value: 'EXTRACTION', label: 'Reading past papers', help: 'Pulls questions out of past papers (Phase 6).' },
  { value: 'IMAGE', label: 'Understanding images', help: 'Describes diagrams and figures (later phase).' },
];

export const SCOPES: { value: BudgetScope; label: string; help: string }[] = [
  { value: 'MONTH', label: 'Each month', help: 'Calendar month, UTC.' },
  { value: 'DAY', label: 'Each day', help: 'Calendar day in UTC (starts at 5:30 am in Sri Lanka).' },
  { value: 'JOB', label: 'Each job', help: 'The most one background job (for example one book) may spend.' },
];

export const providerLabel = (p: string) => PROVIDERS.find((x) => x.value === p)?.label ?? p;
export const taskLabel = (t: AiTask) => TASKS.find((x) => x.value === t)?.label ?? t;

const usd = new Intl.NumberFormat('en-US', {
  style: 'currency',
  currency: 'USD',
  minimumFractionDigits: 2,
  maximumFractionDigits: 4,
});
export const money = (n: number | null | undefined) => usd.format(n ?? 0);

export const aiKeys = {
  all: ['admin', 'ai'] as const,
  providers: () => [...aiKeys.all, 'providers'] as const,
  providerModels: (p: Provider) => [...aiKeys.all, 'provider-models', p] as const,
  models: () => [...aiKeys.all, 'models'] as const,
  tasks: () => [...aiKeys.all, 'tasks'] as const,
  budgets: () => [...aiKeys.all, 'budgets'] as const,
  usage: (page: number) => [...aiKeys.all, 'usage', page] as const,
  index: (materialId: string) => [...aiKeys.all, 'index', materialId] as const,
};

const ifMatch = (version: number) => ({ 'If-Match': `"${version}"` });

export const useProviders = () =>
  useQuery({
    queryKey: aiKeys.providers(),
    queryFn: ({ signal }) => apiFetch<ProviderStatus[]>('/admin/ai/providers', { signal }),
  });

export const useProviderModels = (p: Provider, enabled: boolean) =>
  useQuery({
    queryKey: aiKeys.providerModels(p),
    queryFn: ({ signal }) => apiFetch<string[]>(`/admin/ai/providers/${p}/models`, { signal }),
    enabled,
    retry: false,
    staleTime: 10 * 60_000,
  });

export const useModels = () =>
  useQuery({ queryKey: aiKeys.models(), queryFn: ({ signal }) => apiFetch<AiModel[]>('/admin/ai/models', { signal }) });

export const useTasks = () =>
  useQuery({
    queryKey: aiKeys.tasks(),
    queryFn: ({ signal }) => apiFetch<TaskSetting[]>('/admin/ai/settings/tasks', { signal }),
  });

export const useBudgets = () =>
  useQuery({ queryKey: aiKeys.budgets(), queryFn: ({ signal }) => apiFetch<Budget[]>('/admin/ai/budgets', { signal }) });

export const useUsage = (page: number) =>
  useQuery({
    queryKey: aiKeys.usage(page),
    queryFn: ({ signal }) => apiFetch<UsagePage>('/admin/ai/usage', { signal, query: { page, size: 25 } }),
  });

export const useIndexStatus = (materialId: string, enabled: boolean) =>
  useQuery({
    queryKey: aiKeys.index(materialId),
    queryFn: ({ signal }) => apiFetch<IndexStatus>(`/admin/ai/materials/${materialId}/index`, { signal }),
    enabled,
  });

export const addModel = (input: ModelInput) => apiFetch<AiModel>('/admin/ai/models', { method: 'POST', json: input });

export const updateModel = (m: AiModel, input: ModelInput) =>
  apiFetch<AiModel>(`/admin/ai/models/${m.id}`, { method: 'PUT', json: input, headers: ifMatch(m.version) });

export const chooseModel = (t: TaskSetting, modelId: string | null, allowSameProvider: boolean) =>
  apiFetch<TaskSetting[]>(`/admin/ai/settings/tasks/${t.task}`, {
    method: 'PUT',
    json: { modelId, allowSameProvider },
    headers: ifMatch(t.version),
  });

export const setBudget = (b: Budget, limitUsd: number) =>
  apiFetch<Budget[]>(`/admin/ai/budgets/${b.scope}`, { method: 'PUT', json: { limitUsd }, headers: ifMatch(b.version) });

export const searchMaterials = (query: string, curriculumId: string | null, limit = 10) =>
  apiFetch<SearchResult>('/admin/ai/retrieval/search', { method: 'POST', json: { query, curriculumId, limit } });

export const reindex = (materialId: string) => apiFetch<unknown>(`/admin/ai/materials/${materialId}/index`, { method: 'POST' });

export const embedNow = (materialId: string) => apiFetch<unknown>(`/admin/ai/materials/${materialId}/embed`, { method: 'POST' });

export const embedAll = () => apiFetch<{ queued: number }>('/admin/ai/retrieval/embed-all', { method: 'POST' });
