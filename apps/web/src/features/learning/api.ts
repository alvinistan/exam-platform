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

export interface LearningChapter {
  categoryId: string;
  levels: PublicLevel[];
  path: PublicNode[];
  chapter: PublicNode;
  nodes: PublicNode[];
}

export const learningKeys = {
  all: ['learning'] as const,
  categories: () => [...learningKeys.all, 'categories'] as const,
  tree: (categoryId: string) => [...learningKeys.all, 'tree', categoryId] as const,
  chapter: (nodeId: string) => [...learningKeys.all, 'chapter', nodeId] as const,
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

/** The level's display name for a depth, or a plain fallback when the levels are unknown. */
export function levelAt(levels: PublicLevel[], depth: number): PublicLevel | undefined {
  return levels.find((l) => l.depth === depth);
}
