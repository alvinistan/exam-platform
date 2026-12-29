import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';
import { ApiError } from '@/lib/api/problem';

export type DisplayMode = 'SCROLL' | 'ACCORDION' | 'TABS';
export type NodeState = 'DRAFT' | 'PUBLISHED' | 'HIDDEN' | 'ARCHIVED';

/** contracts/openapi/content-service.yaml → LearningSettings. */
export interface LearningSettings {
  categoryId: string;
  enabled: boolean;
  freeChapterCount: number;
  defaultDisplayMode: DisplayMode;
  defaultAccordionSingleOpen: boolean;
  version: number;
  levels: number;
  nodes: number;
  publishedNodes: number;
  /** Chapters that follow the default page layout, so changing it changes them. */
  inheritingChapters: number;
}

export interface SettingsInput {
  enabled: boolean;
  freeChapterCount: number;
  defaultDisplayMode: DisplayMode;
  defaultAccordionSingleOpen: boolean;
  version: number | null;
}

/** contracts/openapi/content-service.yaml → Level. */
export interface Level {
  id: string;
  depth: number;
  key: string;
  name: string;
  pluralName: string;
  holdsDisplaySettings: boolean;
  holdsSections: boolean;
  /** Its items are parts of the item above, such as AS Level and A Level. */
  dividesParent?: boolean;
}

export interface Levels {
  categoryId: string;
  levels: Level[];
  chapterLevel: string | null;
  /** The tree has items, so only names can change. */
  inUse: boolean;
}

export interface LevelInput {
  key: string;
  name: string;
  pluralName: string;
}

/** contracts/openapi/content-service.yaml → Node. */
export interface LessonNode {
  id: string;
  parentId: string | null;
  typeId: string;
  depth: number;
  title: string;
  slug: string;
  description: string | null;
  position: number;
  externalId: string | null;
  state: NodeState;
  freeOverride: boolean | null;
  version: number;
}

export interface AdminTree {
  categoryId: string;
  levels: Level[];
  nodes: LessonNode[];
}

export interface NodeUpdate {
  version: number;
  title: string;
  slug: string | null;
  description: string | null;
  externalId: string | null;
  state: NodeState;
  freeOverride: boolean | null;
}

/** contracts/openapi/content-service.yaml → ChapterDisplay. */
export interface ChapterDisplay {
  nodeId: string;
  categoryId: string;
  title: string;
  /** null when the chapter was never configured (or was reset); null fields follow the category. */
  stored: { mode: DisplayMode | null; accordionSingleOpen: boolean | null; defaultExpandedSectionId: string | null } | null;
  /** 0 when nothing is stored. */
  configVersion: number;
  categoryDefault: { mode: DisplayMode; accordionSingleOpen: boolean };
  effective: { mode: DisplayMode; accordionSingleOpen: boolean; defaultExpandedSectionId: string | null };
}

export interface DisplayInput {
  mode: DisplayMode | null;
  accordionSingleOpen: boolean | null;
  defaultExpandedSectionId: string | null;
  configVersion: number;
}

export const learningAdminKeys = {
  all: ['admin', 'learning'] as const,
  list: () => [...learningAdminKeys.all, 'list'] as const,
  settings: (categoryId: string) => [...learningAdminKeys.all, 'settings', categoryId] as const,
  levels: (categoryId: string) => [...learningAdminKeys.all, 'levels', categoryId] as const,
  tree: (categoryId: string) => [...learningAdminKeys.all, 'tree', categoryId] as const,
  display: (nodeId: string) => [...learningAdminKeys.all, 'display', nodeId] as const,
};

export function useChapterDisplay(nodeId: string) {
  return useQuery({
    queryKey: learningAdminKeys.display(nodeId),
    queryFn: ({ signal }) => apiFetch<ChapterDisplay>(`/admin/lessons/nodes/${nodeId}/display`, { signal }),
  });
}

export const saveDisplay = (nodeId: string, input: DisplayInput) =>
  apiFetch<ChapterDisplay>(`/admin/lessons/nodes/${nodeId}/display`, { method: 'PUT', json: input });

export const resetDisplay = (nodeId: string) =>
  apiFetch<ChapterDisplay>(`/admin/lessons/nodes/${nodeId}/display`, { method: 'DELETE' });

export function useLearningSettingsList() {
  return useQuery({
    queryKey: learningAdminKeys.list(),
    queryFn: ({ signal }) => apiFetch<LearningSettings[]>('/admin/lessons/categories', { signal }),
  });
}

/** Resolves to null when Learning was never set up for the category. */
export function useLearningSettings(categoryId: string) {
  return useQuery({
    queryKey: learningAdminKeys.settings(categoryId),
    queryFn: ({ signal }) =>
      apiFetch<LearningSettings>(`/admin/lessons/categories/${categoryId}/settings`, { signal }).catch((e: unknown) => {
        if (e instanceof ApiError && e.status === 404) return null;
        throw e;
      }),
  });
}

export function useLearningLevels(categoryId: string, enabled: boolean) {
  return useQuery({
    queryKey: learningAdminKeys.levels(categoryId),
    queryFn: ({ signal }) => apiFetch<Levels>(`/admin/lessons/categories/${categoryId}/levels`, { signal }),
    enabled,
  });
}

export function useAdminLessonTree(categoryId: string, enabled: boolean) {
  return useQuery({
    queryKey: learningAdminKeys.tree(categoryId),
    queryFn: ({ signal }) => apiFetch<AdminTree>(`/admin/lessons/categories/${categoryId}/tree`, { signal }),
    enabled,
  });
}

export const saveLearningSettings = (categoryId: string, input: SettingsInput) =>
  apiFetch<LearningSettings>(`/admin/lessons/categories/${categoryId}/settings`, { method: 'PUT', json: input });

export const saveLevels = (categoryId: string, levels: LevelInput[], chapterLevel: string) =>
  apiFetch<Levels>(`/admin/lessons/categories/${categoryId}/levels`, { method: 'PUT', json: { levels, chapterLevel } });

export const createNode = (categoryId: string, parentId: string | null, title: string) =>
  apiFetch<LessonNode>(`/admin/lessons/categories/${categoryId}/nodes`, { method: 'POST', json: { parentId, title } });

export interface SubjectParts {
  subjectId: string;
  parts: { title: string; chapterIds: string[] }[];
}

/** Puts a level (AS Level, A Level) between the subjects and their chapters; every chapter keeps its id and lessons. */
export const divideSubjects = (categoryId: string, levelName: string, levelPlural: string, subjects: SubjectParts[]) =>
  apiFetch<AdminTree>(`/admin/lessons/categories/${categoryId}/parts`, { method: 'POST', json: { levelName, levelPlural, subjects } });

export const updateNode = (nodeId: string, input: NodeUpdate) =>
  apiFetch<LessonNode>(`/admin/lessons/nodes/${nodeId}`, { method: 'PUT', json: input });

export const moveNode = (nodeId: string, parentId: string | null, position: number) =>
  apiFetch<LessonNode>(`/admin/lessons/nodes/${nodeId}/move`, { method: 'POST', json: { parentId, position } });

export const deleteNode = (nodeId: string) => apiFetch<undefined>(`/admin/lessons/nodes/${nodeId}`, { method: 'DELETE' });

/** The default starting levels offered for a new category; the admin can change every one. */
export const SUGGESTED_LEVELS: LevelInput[] = [
  { key: 'subject', name: 'Subject', pluralName: 'Subjects' },
  { key: 'chapter', name: 'Chapter', pluralName: 'Chapters' },
  { key: 'subtopic', name: 'Subtopic', pluralName: 'Subtopics' },
];
