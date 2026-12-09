import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';
import type { GenerationRequest, Qualification } from './studio/studioApi';

/** contracts/openapi/knowledge-service.yaml → Syllabus: an approved syllabus of the category in the Material Library. */
export interface Syllabus {
  materialId: string;
  title: string;
  versionNo: number;
  versionId: string;
  pages: number;
}

export interface SyllabusRunInput {
  categoryId: string;
  parentNodeId: string | null;
  materialId: string;
  pageFrom: number | null;
  pageTo: number | null;
  instructions: string | null;
}

export interface SyllabusPlan {
  materialTitle: string;
  pageFrom: number;
  pageTo: number;
  pages: number;
  syllabusChars: number;
  promptName: string;
  promptVersion: number;
  tokensIn: number;
  tokensOut: number;
  model: string | null;
  free: boolean;
  costUsd: number;
  monthLeftUsd: number;
  dayLeftUsd: number;
  blockedReason: string | null;
}

export type RunStatus = 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED_VALIDATION' | 'FAILED' | 'CANCELLED';

export interface SyllabusRun {
  id: string;
  categoryId: string;
  parentNodeId: string | null;
  materialId: string;
  materialTitle: string;
  versionNo: number;
  pageFrom: number | null;
  pageTo: number | null;
  instructions: string | null;
  promptName: string;
  promptVersion: number;
  status: RunStatus;
  validation: { level: string; code: string; message: string }[];
  tokensIn: number | null;
  tokensOut: number | null;
  costUsd: number;
  model: string | null;
  error: string | null;
  createdAt: string;
  finishedAt: string | null;
  appliedAt: string | null;
}

export interface Outcome {
  id: string;
  text: string;
  found: boolean;
}

/** EXISTS: an item has this number already; MATCH: an item made by hand in its place; NEW: it would be added. */
export interface PreviewItem {
  number: string;
  parentNumber: string | null;
  title: string;
  found: boolean;
  outcomes: Outcome[];
  match: 'EXISTS' | 'MATCH' | 'NEW';
  nodeId: string | null;
  nodeTitle: string | null;
}

export interface SyllabusPreview {
  runId: string;
  chapterLevel: string;
  subtopicLevel: string;
  items: PreviewItem[];
}

export interface SyllabusApplied {
  created: number;
  linked: number;
  retitled: number;
  unchanged: number;
  subtopicsWithOutcomes: number;
}

export const syllabusKeys = {
  all: ['admin', 'syllabus'] as const,
  syllabi: (categoryId: string) => [...syllabusKeys.all, 'syllabi', categoryId] as const,
  runs: (categoryId: string) => [...syllabusKeys.all, 'runs', categoryId] as const,
  preview: (runId: string) => [...syllabusKeys.all, 'preview', runId] as const,
  nodePlan: (nodeId: string, q: string, rewrite: boolean) => [...syllabusKeys.all, 'node-plan', nodeId, q, rewrite] as const,
  batch: (batchId: string) => [...syllabusKeys.all, 'batch', batchId] as const,
};

export function useSyllabi(categoryId: string) {
  return useQuery({
    queryKey: syllabusKeys.syllabi(categoryId),
    queryFn: ({ signal }) => apiFetch<Syllabus[]>(`/admin/ai/categories/${categoryId}/syllabi`, { signal }),
  });
}

const running = (r: SyllabusRun) => r.status === 'QUEUED' || r.status === 'RUNNING';

/** The category's latest runs, newest first; polled every 3 seconds while one is queued or running. */
export function useSyllabusRuns(categoryId: string) {
  return useQuery({
    queryKey: syllabusKeys.runs(categoryId),
    queryFn: ({ signal }) => apiFetch<SyllabusRun[]>('/admin/ai/syllabus-trees', { signal, query: { categoryId } }),
    refetchInterval: (q) => (q.state.data?.some(running) ? 3000 : false),
  });
}

export function useSyllabusPreview(runId: string | null) {
  return useQuery({
    queryKey: syllabusKeys.preview(runId ?? ''),
    queryFn: ({ signal }) => apiFetch<SyllabusPreview>(`/admin/ai/syllabus-trees/${runId}/preview`, { signal }),
    enabled: runId !== null,
  });
}

export const planSyllabusTree = (input: SyllabusRunInput) =>
  apiFetch<SyllabusPlan>('/admin/ai/syllabus-trees/plan', { method: 'POST', json: input });

export const startSyllabusTree = (input: SyllabusRunInput) =>
  apiFetch<SyllabusRun>('/admin/ai/syllabus-trees', { method: 'POST', json: input });

export const cancelSyllabusRun = (runId: string) =>
  apiFetch<SyllabusRun>(`/admin/ai/syllabus-trees/${runId}/cancel`, { method: 'POST' });

export const applySyllabusTree = (runId: string, include: string[], keepTitles: boolean) =>
  apiFetch<SyllabusApplied>(`/admin/ai/syllabus-trees/${runId}/apply`, { method: 'POST', json: { include, keepTitles } });

// --- writing every section of a subtopic, chapter or subject ---------------------------------------------------------

export interface NodeItem {
  subtopicId: string;
  subtopicTitle: string;
  subtopicExternalId: string | null;
  sectionKey: string;
  sectionName: string;
  /** Null when the section has no topic yet; one named after the subtopic is added when writing starts. */
  topicId: string | null;
  topicTitle: string;
  newTopic: boolean;
  /** The topic has a lesson already, so it is left alone unless asked to write it again. */
  written: boolean;
  prompts: number;
  evidenceLabel: string | null;
  tokensIn: number;
  tokensOut: number;
  blockedReason: string | null;
}

export interface NodePlan {
  nodeId: string;
  nodeTitle: string;
  subtopics: number;
  items: NodeItem[];
  requests: number;
  model: string | null;
  free: boolean;
  costUsd: number;
  monthLeftUsd: number;
  dayLeftUsd: number;
  blockedReason: string | null;
}

export interface NodeBatch {
  batchId: string;
  requests: number;
  topicsCreated: number;
  queued: GenerationRequest[];
}

export interface NodeInput {
  categoryId: string;
  nodeId: string;
  qualification: Qualification | '';
  rewrite: boolean;
}

const body = (input: NodeInput) => ({ ...input, qualification: input.qualification || null });

export function useNodePlan(input: NodeInput) {
  return useQuery({
    queryKey: syllabusKeys.nodePlan(input.nodeId, input.qualification, input.rewrite),
    queryFn: ({ signal }) =>
      apiFetch<NodePlan>('/admin/ai/lesson-generations/node-plan', { method: 'POST', signal, json: body(input) }),
    refetchOnWindowFocus: false,
  });
}

export const startNodeGeneration = (input: NodeInput) =>
  apiFetch<NodeBatch>('/admin/ai/lesson-generations/node', { method: 'POST', json: body(input) });

const active = (r: GenerationRequest) => r.status === 'QUEUED' || r.status === 'RUNNING';

/** A batch's requests; polled every 3 seconds while any is queued or running. */
export function useBatch(batchId: string | null) {
  return useQuery({
    queryKey: syllabusKeys.batch(batchId ?? ''),
    queryFn: ({ signal }) =>
      apiFetch<GenerationRequest[]>('/admin/ai/lesson-generations', { signal, query: { batchId: batchId ?? '' } }),
    enabled: batchId !== null,
    refetchInterval: (q) => (q.state.data === undefined || q.state.data.some(active) ? 3000 : false),
  });
}
