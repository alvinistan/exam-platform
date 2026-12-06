import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';
import { useAdminLessonTree } from './api';
import { usePackages } from './packagesApi';

export type ScopeLevel = 'GLOBAL' | 'CATEGORY' | 'CURRICULUM' | 'QUALIFICATION' | 'SUBJECT' | 'CHAPTER' | 'SUBTOPIC';
export type OutputFormat = 'LESSON_BLOCKS' | 'JSON';
export type KnowledgeScope = 'TARGET_SUBTOPIC' | 'WITHIN_CHAPTER' | 'CROSS_CHAPTER' | 'SYLLABUS_SYNTHESIS';
export type Qualification = 'AS' | 'A_LEVEL';

/** Least to most specific; the most specific enabled prompt of a key wins. */
export const SCOPES: ScopeLevel[] = ['GLOBAL', 'CATEGORY', 'CURRICULUM', 'QUALIFICATION', 'SUBJECT', 'CHAPTER', 'SUBTOPIC'];

export const SCOPE_NAMES: Record<ScopeLevel, string> = {
  GLOBAL: 'Every category',
  CATEGORY: 'This category',
  CURRICULUM: 'Knowledge package',
  QUALIFICATION: 'Qualification',
  SUBJECT: 'Subject',
  CHAPTER: 'Chapter',
  SUBTOPIC: 'Subtopic',
};

export const KNOWLEDGE_SCOPES: Record<KnowledgeScope, string> = {
  TARGET_SUBTOPIC: 'The subtopic only',
  WITHIN_CHAPTER: 'Plus linked records in the chapter',
  CROSS_CHAPTER: 'Plus linked records in other chapters',
  SYLLABUS_SYNTHESIS: 'Across the syllabus',
};

/** contracts/openapi/knowledge-service.yaml → PromptSummary. */
export interface PromptSummary {
  id: string;
  sectionKey: string;
  key: string;
  name: string;
  description: string | null;
  scopeLevel: ScopeLevel;
  categoryId: string | null;
  /** A package code, AS / A_LEVEL, or a lesson tree item id, by scope. */
  scopeRef: string | null;
  enabled: boolean;
  status: 'ACTIVE' | 'ARCHIVED';
  source: 'ADMIN' | 'PACKAGE';
  sourcePackageCode: string | null;
  currentVersionId: string;
  currentVersion: number;
  versions: number;
  briefs: number;
  copiedFromId: string | null;
  /** False while the current version has no system instruction; such a prompt can't be turned on. */
  ready: boolean;
  version: number;
  updatedAt: string;
}

export interface PromptVersion {
  id: string;
  number: number;
  systemInstruction: string | null;
  userTemplate: string;
  variables: string[];
  outputFormat: OutputFormat;
  outputSchema: unknown;
  modelId: string | null;
  temperature: number | null;
  maxOutputTokens: number | null;
  maxOutputChars: number | null;
  knowledgeScope: KnowledgeScope;
  qualificationFilter: Qualification | null;
  note: string | null;
  createdBy: string | null;
  createdAt: string;
}

export interface PromptDetail {
  prompt: PromptSummary;
  current: PromptVersion;
  versions: { id: string; number: number; note: string | null; createdBy: string | null; createdAt: string; current: boolean }[];
}

export interface VersionInput {
  systemInstruction: string | null;
  userTemplate: string;
  outputFormat: OutputFormat;
  outputSchema: unknown;
  modelId: string | null;
  temperature: number | null;
  maxOutputTokens: number | null;
  maxOutputChars: number | null;
  knowledgeScope: KnowledgeScope;
  qualificationFilter: Qualification | null;
  note: string | null;
}

export interface Brief {
  nodeExternalId: string;
  text: string;
  updatedAt: string;
}

export interface Resolution {
  categoryId: string;
  sectionKey: string;
  nodeId: string | null;
  qualification: Qualification | null;
  prompts: { key: string; chosen: PromptSummary | null; overridden: PromptSummary[] }[];
}

export interface Preview {
  promptId: string;
  versionNumber: number;
  system: string | null;
  user: string;
  values: Record<string, string>;
  filledAtGeneration: string[];
}

export interface PromptsImported {
  packageCode: string;
  packageVersion: string;
  created: number;
  updated: number;
  unchanged: number;
  briefsCreated: number;
  briefsUpdated: number;
  briefsUnchanged: number;
  skipped: string[];
}

export const promptKeys = {
  all: ['admin', 'prompts'] as const,
  list: (categoryId: string, sectionKey: string, archived: boolean) =>
    [...promptKeys.all, 'list', categoryId, sectionKey, archived] as const,
  detail: (promptId: string) => [...promptKeys.all, 'detail', promptId] as const,
  version: (promptId: string, versionId: string) => [...promptKeys.all, 'version', promptId, versionId] as const,
  briefs: (promptId: string) => [...promptKeys.all, 'briefs', promptId] as const,
  resolve: (categoryId: string, sectionKey: string, nodeId: string, qualification: string) =>
    [...promptKeys.all, 'resolve', categoryId, sectionKey, nodeId, qualification] as const,
  variables: () => [...promptKeys.all, 'variables'] as const,
};

export function usePrompts(categoryId: string, sectionKey: string, archived: boolean) {
  return useQuery({
    queryKey: promptKeys.list(categoryId, sectionKey, archived),
    queryFn: ({ signal }) =>
      apiFetch<PromptSummary[]>(
        `/admin/ai/prompts?categoryId=${categoryId}&sectionKey=${encodeURIComponent(sectionKey)}&archived=${archived}`,
        { signal },
      ),
    enabled: sectionKey !== '',
  });
}

export function usePrompt(promptId: string) {
  return useQuery({
    queryKey: promptKeys.detail(promptId),
    queryFn: ({ signal }) => apiFetch<PromptDetail>(`/admin/ai/prompts/${promptId}`, { signal }),
  });
}

export function usePromptVersion(promptId: string, versionId: string | null) {
  return useQuery({
    queryKey: promptKeys.version(promptId, versionId ?? ''),
    queryFn: ({ signal }) => apiFetch<PromptVersion>(`/admin/ai/prompts/${promptId}/versions/${versionId ?? ''}`, { signal }),
    enabled: versionId !== null,
  });
}

export function useBriefs(promptId: string) {
  return useQuery({
    queryKey: promptKeys.briefs(promptId),
    queryFn: ({ signal }) => apiFetch<Brief[]>(`/admin/ai/prompts/${promptId}/briefs`, { signal }),
  });
}

export function usePromptVariables() {
  return useQuery({
    queryKey: promptKeys.variables(),
    queryFn: ({ signal }) => apiFetch<{ name: string; description: string }[]>('/admin/ai/prompt-variables', { signal }),
    staleTime: Infinity,
  });
}

export function useResolution(categoryId: string, sectionKey: string, nodeId: string, qualification: string) {
  return useQuery({
    queryKey: promptKeys.resolve(categoryId, sectionKey, nodeId, qualification),
    queryFn: ({ signal }) => {
      const q = new URLSearchParams({ categoryId, sectionKey });
      if (nodeId) q.set('nodeId', nodeId);
      if (qualification) q.set('qualification', qualification);
      return apiFetch<Resolution>(`/admin/ai/prompts/resolve?${q.toString()}`, { signal });
    },
    enabled: sectionKey !== '',
  });
}

export const createPrompt = (input: {
  sectionKey: string;
  key: string;
  name: string;
  description: string | null;
  scopeLevel: ScopeLevel;
  categoryId: string | null;
  scopeRef: string | null;
  enabled: boolean;
  version: VersionInput;
}) => apiFetch<PromptDetail>('/admin/ai/prompts', { method: 'POST', json: input });

export const updatePrompt = (
  promptId: string,
  input: { name: string; description: string | null; enabled: boolean; version: number },
) => apiFetch<PromptDetail>(`/admin/ai/prompts/${promptId}`, { method: 'PUT', json: input });

export const addVersion = (promptId: string, input: VersionInput) =>
  apiFetch<PromptDetail>(`/admin/ai/prompts/${promptId}/versions`, { method: 'POST', json: input });

export const rollbackPrompt = (promptId: string, versionId: string) =>
  apiFetch<PromptDetail>(`/admin/ai/prompts/${promptId}/rollback`, { method: 'POST', json: { versionId } });

export const archivePrompt = (promptId: string, archived: boolean) =>
  apiFetch<PromptDetail>(`/admin/ai/prompts/${promptId}/${archived ? 'archive' : 'restore'}`, { method: 'POST' });

export const deletePrompt = (promptId: string) => apiFetch<undefined>(`/admin/ai/prompts/${promptId}`, { method: 'DELETE' });

export const copyPrompt = (
  promptId: string,
  input: { scopeLevel: ScopeLevel; categoryId: string | null; scopeRef: string | null },
) => apiFetch<PromptDetail>(`/admin/ai/prompts/${promptId}/copy`, { method: 'POST', json: input });

export const saveBrief = (promptId: string, externalId: string, text: string) =>
  apiFetch<Brief>(`/admin/ai/prompts/${promptId}/briefs/${encodeURIComponent(externalId)}`, { method: 'PUT', json: { text } });

export const deleteBrief = (promptId: string, externalId: string) =>
  apiFetch<undefined>(`/admin/ai/prompts/${promptId}/briefs/${encodeURIComponent(externalId)}`, { method: 'DELETE' });

export const previewPrompt = (
  promptId: string,
  input: { versionId: string | null; categoryId: string | null; nodeId: string; qualification: Qualification | null },
) => apiFetch<Preview>(`/admin/ai/prompts/${promptId}/preview`, { method: 'POST', json: input });

export const importPackagePrompts = (packageId: string) =>
  apiFetch<PromptsImported>(`/admin/ai/packages/${packageId}/prompts`, { method: 'POST' });

/** What a prompt's scope points at, in words. */
export function scopeTarget(p: PromptSummary, nodeTitle: (id: string) => string | undefined): string {
  switch (p.scopeLevel) {
    case 'GLOBAL':
    case 'CATEGORY':
      return SCOPE_NAMES[p.scopeLevel];
    case 'QUALIFICATION':
      return p.scopeRef === 'AS' ? 'AS' : 'A Level';
    case 'CURRICULUM':
      return `Package ${p.scopeRef ?? ''}`;
    default:
      return `${SCOPE_NAMES[p.scopeLevel]}: ${(p.scopeRef && nodeTitle(p.scopeRef)) ?? 'an item no longer in the tree'}`;
  }
}

export const EMPTY_VERSION: VersionInput = {
  systemInstruction: null,
  userTemplate: '',
  outputFormat: 'LESSON_BLOCKS',
  outputSchema: null,
  modelId: null,
  temperature: null,
  maxOutputTokens: null,
  maxOutputChars: null,
  knowledgeScope: 'TARGET_SUBTOPIC',
  qualificationFilter: null,
  note: null,
};

/** Which items of the tree each node scope may point at. */
export function useScopeTargets(categoryId: string) {
  const tree = useAdminLessonTree(categoryId, true);
  const packages = usePackages(categoryId);
  const levels = tree.data?.levels ?? [];
  const nodes = tree.data?.nodes ?? [];
  const chapterDepth = levels.find((l) => l.holdsDisplaySettings)?.depth ?? levels.length - 1;
  const deepest = levels.at(-1)?.depth ?? -1;
  const options = (scope: ScopeLevel): { value: string; label: string }[] => {
    switch (scope) {
      case 'SUBJECT':
        return nodes.filter((n) => n.depth < chapterDepth).map((n) => ({ value: n.id, label: n.title }));
      case 'CHAPTER':
        return nodes.filter((n) => n.depth === chapterDepth).map((n) => ({ value: n.id, label: n.title }));
      case 'SUBTOPIC':
        return nodes.filter((n) => n.depth === deepest).map((n) => ({ value: n.id, label: n.title }));
      case 'QUALIFICATION':
        return [
          { value: 'AS', label: 'AS' },
          { value: 'A_LEVEL', label: 'A Level' },
        ];
      case 'CURRICULUM':
        return [...new Set((packages.data ?? []).map((p) => p.code))].map((c) => ({ value: c, label: c }));
      default:
        return [];
    }
  };
  const title = (id: string) => nodes.find((n) => n.id === id)?.title;
  return { options, title, nodes, deepest, ready: tree.isSuccess };
}
