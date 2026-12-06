import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';

/** contracts/openapi/content-service.yaml → PublicLevel. Level names are data (Subject, Chapter, Grade, Unit…). */
export interface PublicLevel {
  depth: number;
  key: string;
  name: string;
  pluralName: string;
  /** The chapter level: chapter pages, the free rule and the page layout. */
  chapter: boolean;
  /** The deepest level, where learning sections live. */
  sections: boolean;
}

/** contracts/openapi/content-service.yaml → PublicNode. */
export interface PublicNode {
  id: string;
  parentId: string | null;
  depth: number;
  title: string;
  slug: string;
  description: string | null;
  position: number;
  externalId: string | null;
  /** Chapter level only: inside the category's free chapters. */
  free: boolean | null;
}

export interface LearningTree {
  categoryId: string;
  levels: PublicLevel[];
  /** Reading order: each item followed by everything inside it. */
  nodes: PublicNode[];
}

export type DisplayMode = 'SCROLL' | 'ACCORDION';

/** A chapter's page layout (contracts/openapi/content-service.yaml → Display). */
export interface Display {
  mode: DisplayMode;
  accordionSingleOpen: boolean;
  /** Accordion: the section open when the page loads; null = the first. */
  defaultExpandedSectionId: string | null;
}

export interface LearningChapter {
  categoryId: string;
  levels: PublicLevel[];
  path: PublicNode[];
  chapter: PublicNode;
  nodes: PublicNode[];
  display: Display;
}

export interface PageTopic {
  id: string;
  title: string;
  /** Left out while the chapter is locked. */
  description: string | null;
}

export interface PageSection {
  id: string;
  key: string;
  name: string;
  iconKey: string;
  topics: PageTopic[];
}

export interface Neighbour {
  id: string;
  title: string;
  chapterId: string;
}

export type LockReason = 'NO_PLAN' | 'PLAN_EXCLUDES_LEARNING' | 'UNAVAILABLE';

/** contracts/openapi/content-service.yaml → SubtopicPage. */
export interface SubtopicPage {
  categoryId: string;
  levels: PublicLevel[];
  /** Everything above the subtopic, top first (the chapter included). */
  path: PublicNode[];
  chapter: PublicNode;
  subtopic: PublicNode;
  display: Display;
  access: 'OPEN' | 'LOCKED';
  reason: LockReason | null;
  /** An admin's preview: drafts included, no access check. */
  preview: boolean;
  sections: PageSection[];
  previous: Neighbour | null;
  next: Neighbour | null;
}

export interface CategoryAccess {
  categoryId: string;
  /** The student's plan unlocks the category's paid chapters. */
  paidChapters: boolean;
  reason: LockReason | null;
  until: string | null;
}

export const learningKeys = {
  all: ['learning'] as const,
  categories: () => [...learningKeys.all, 'categories'] as const,
  tree: (categoryId: string) => [...learningKeys.all, 'tree', categoryId] as const,
  chapter: (nodeId: string) => [...learningKeys.all, 'chapter', nodeId] as const,
  subtopic: (nodeId: string) => [...learningKeys.all, 'subtopic', nodeId] as const,
  access: (categoryId: string) => [...learningKeys.all, 'access', categoryId] as const,
  preview: (nodeId: string) => [...learningKeys.all, 'preview', nodeId] as const,
};

/** Categories with published lessons; the Learn link shows only when there is at least one. */
export function useLearningCategories() {
  return useQuery({
    queryKey: learningKeys.categories(),
    queryFn: ({ signal }) => apiFetch<{ categoryId: string }[]>('/lessons/categories', { signal }),
    staleTime: 60_000,
  });
}

export function useLearningTree(categoryId: string | undefined) {
  return useQuery({
    queryKey: learningKeys.tree(categoryId ?? ''),
    queryFn: ({ signal }) => apiFetch<LearningTree>(`/lessons/categories/${categoryId ?? ''}`, { signal }),
    enabled: categoryId !== undefined,
  });
}

export function useLearningChapter(nodeId: string) {
  return useQuery({
    queryKey: learningKeys.chapter(nodeId),
    queryFn: ({ signal }) => apiFetch<LearningChapter>(`/lessons/chapters/${nodeId}`, { signal }),
  });
}

/** A subtopic's page; signed in only (a guest gets 401). */
export function useSubtopicPage(nodeId: string) {
  return useQuery({
    queryKey: learningKeys.subtopic(nodeId),
    queryFn: ({ signal }) => apiFetch<SubtopicPage>(`/lessons/subtopics/${nodeId}`, { signal }),
    retry: false,
  });
}

/** Whether the signed-in student's plan unlocks the category's paid chapters; asked fresh on each visit. */
export function useCategoryAccess(categoryId: string | undefined, signedIn: boolean) {
  return useQuery({
    queryKey: learningKeys.access(categoryId ?? ''),
    queryFn: ({ signal }) => apiFetch<CategoryAccess>(`/lessons/categories/${categoryId ?? ''}/access`, { signal }),
    enabled: categoryId !== undefined && signedIn,
    staleTime: 0,
  });
}

/** Admin: the subtopic as a student would see it (drafts included). */
export function useSubtopicPreview(nodeId: string) {
  return useQuery({
    queryKey: learningKeys.preview(nodeId),
    queryFn: ({ signal }) => apiFetch<SubtopicPage>(`/admin/lessons/nodes/${nodeId}/preview`, { signal }),
  });
}

/** The level's display name for a depth, or a plain fallback when the levels are unknown. */
export function levelAt(levels: PublicLevel[], depth: number): PublicLevel | undefined {
  return levels.find((l) => l.depth === depth);
}
