import { queryOptions, useQuery } from '@tanstack/react-query';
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
  /** Its items are parts of the item above, such as AS Level and A Level (content-service → dividesParent). */
  part?: boolean;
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

export type DisplayMode = 'SCROLL' | 'ACCORDION' | 'TABS';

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
  /** Topics with a published lesson on the shown sections, and how many the student marked done (Phase 10). */
  progress: { completed: number; total: number };
  /** The student saved this page. */
  bookmarked: boolean;
}

export interface CategoryAccess {
  categoryId: string;
  /** The student's plan unlocks the category's paid chapters. */
  paidChapters: boolean;
  reason: LockReason | null;
  until: string | null;
}

/** A lesson as students read it (Learning Phase 9); in an admin preview, the newest version in any state. */
export interface Lesson {
  versionNumber: number;
  status: 'DRAFT' | 'IN_REVIEW' | 'APPROVED' | 'PUBLISHED';
  /** A TipTap document of the blocks in contracts/lesson-blocks.json, checked by the server. */
  body: LessonNode;
  publishedAt: string | null;
}

/** A node of a lesson body (TipTap JSON). */
export interface LessonNode {
  type: string;
  attrs?: Record<string, unknown>;
  content?: LessonNode[];
  text?: string;
  marks?: { type: string; attrs?: Record<string, unknown> }[];
}

/** A file a lesson uses, with a link that works for a few minutes. */
export interface LessonFile {
  key: string;
  contentType: 'image/png' | 'image/jpeg' | 'application/pdf';
  width: number | null;
  height: number | null;
  sizeBytes: number;
  fileName: string | null;
  altText: string | null;
  caption: string | null;
  attribution: string | null;
  url: string;
}

export interface TopicLesson {
  id: string;
  title: string;
  description: string | null;
  /** Null while the lesson is being written. */
  lesson: Lesson | null;
  /** The published version the student marked done, or null; lower than the lesson's means it was updated since. */
  completedVersion: number | null;
  bookmarked: boolean;
}

/** contracts/openapi/content-service.yaml → SectionLessons. */
export interface SectionLessons {
  nodeId: string;
  sectionId: string;
  preview: boolean;
  topics: TopicLesson[];
  media: Record<string, LessonFile>;
}

export const learningKeys = {
  all: ['learning'] as const,
  categories: () => [...learningKeys.all, 'categories'] as const,
  tree: (categoryId: string) => [...learningKeys.all, 'tree', categoryId] as const,
  chapter: (nodeId: string) => [...learningKeys.all, 'chapter', nodeId] as const,
  subtopic: (nodeId: string) => [...learningKeys.all, 'subtopic', nodeId] as const,
  access: (categoryId: string) => [...learningKeys.all, 'access', categoryId] as const,
  preview: (nodeId: string) => [...learningKeys.all, 'preview', nodeId] as const,
  section: (path: string) => [...learningKeys.all, 'section', path] as const,
  chapterProgress: (chapterId: string) => [...learningKeys.all, 'chapter-progress', chapterId] as const,
  bookmarks: () => [...learningKeys.all, 'bookmarks'] as const,
  practice: (nodeId: string) => [...learningKeys.all, 'practice', nodeId] as const,
};

// --- progress, bookmarks and exam practice (Learning Phase 10) ------------------------------------------------------

export interface NodeProgress {
  nodeId: string;
  completed: number;
  total: number;
}

export interface Bookmark {
  id: string;
  categoryId: string;
  chapterId: string;
  chapterTitle: string;
  nodeId: string;
  nodeTitle: string;
  nodeExternalId: string | null;
  /** Null when the whole page is saved. */
  topicId: string | null;
  topicTitle: string | null;
  createdAt: string;
}

export interface PracticeExam {
  examId: string;
  title: string;
  slug: string;
  /** The exam offers Practice mode; otherwise link to its page. */
  practice: boolean;
  topics: { topicId: string; title: string }[];
}

/** Per chapter with lessons: how many the student finished. Undefined for visitors. */
export function useCategoryProgress(categoryId: string | undefined, enabled: boolean) {
  return useQuery({
    queryKey: [...learningKeys.all, 'category-progress', categoryId] as const,
    queryFn: ({ signal }) => apiFetch<NodeProgress[]>(`/lessons/categories/${categoryId}/progress`, { signal }),
    enabled: enabled && categoryId !== undefined,
  });
}

export function useChapterProgress(chapterId: string, enabled: boolean) {
  return useQuery({
    queryKey: learningKeys.chapterProgress(chapterId),
    queryFn: ({ signal }) => apiFetch<NodeProgress[]>(`/lessons/chapters/${chapterId}/progress`, { signal }),
    enabled,
  });
}

export function useBookmarks(enabled = true) {
  return useQuery({
    queryKey: learningKeys.bookmarks(),
    queryFn: ({ signal }) => apiFetch<Bookmark[]>('/lessons/bookmarks', { signal }),
    enabled,
  });
}

export function usePractice(nodeId: string, enabled: boolean) {
  return useQuery({
    queryKey: learningKeys.practice(nodeId),
    queryFn: ({ signal }) => apiFetch<PracticeExam[]>(`/lessons/subtopics/${nodeId}/practice`, { signal }),
    enabled,
  });
}

/** The lesson was published again after the student marked it done. */
export const updatedSinceRead = (t: TopicLesson) =>
  t.completedVersion !== null && t.lesson !== null && t.lesson.versionNumber > t.completedVersion;

export const markDone = (topicId: string) =>
  apiFetch<{ topicId: string; versionNumber: number; completedAt: string }>(`/lessons/topics/${topicId}/progress`, {
    method: 'PUT',
  });

export const markNotDone = (topicId: string) => apiFetch<undefined>(`/lessons/topics/${topicId}/progress`, { method: 'DELETE' });

export const saveBookmark = (nodeId: string, topicId: string | null) =>
  apiFetch<Bookmark>('/lessons/bookmarks', { method: 'POST', json: topicId ? { nodeId, topicId } : { nodeId } });

export const removeBookmark = (id: string) => apiFetch<undefined>(`/lessons/bookmarks/${id}`, { method: 'DELETE' });

/**
 * One section's lessons, from the path the page gives (the student's, or the admin preview's). Media links last a few
 * minutes, so the result is fetched again after five.
 */
export function useSectionLessons(path: string, enabled: boolean) {
  return useQuery({
    queryKey: learningKeys.section(path),
    queryFn: ({ signal }) => apiFetch<SectionLessons>(path, { signal }),
    enabled,
    staleTime: 5 * 60_000,
    retry: false,
  });
}

/** A section students see in a category (the Learning menu). */
export interface LearningSection {
  id: string;
  key: string;
  name: string;
  description: string | null;
  iconKey: string;
}

export interface LearningCategory {
  categoryId: string;
  /** The category's sections students see, in order; an item may still hide one. */
  sections: LearningSection[];
}

/**
 * Categories with published lessons and their sections (the section cards on a chapter page). Asked on every page, so a failure
 * is retried once rather than three times.
 */
export function useLearningCategories() {
  return useQuery({
    queryKey: learningKeys.categories(),
    // an older content-service sends no sections; treat that as none rather than breaking every page's header
    queryFn: async ({ signal }) =>
      (
        await apiFetch<(Omit<LearningCategory, 'sections'> & { sections?: LearningSection[] })[]>('/lessons/categories', {
          signal,
        })
      ).map((c) => ({ categoryId: c.categoryId, sections: c.sections ?? [] })),
    staleTime: 60_000,
    retry: 1,
  });
}

export const learningTreeQuery = (categoryId: string) =>
  queryOptions({
    queryKey: learningKeys.tree(categoryId),
    queryFn: ({ signal }) => apiFetch<LearningTree>(`/lessons/categories/${categoryId}`, { signal }),
  });

export function useLearningTree(categoryId: string | undefined) {
  return useQuery({ ...learningTreeQuery(categoryId ?? ''), enabled: categoryId !== undefined });
}

export function useLearningChapter(nodeId: string, enabled = true) {
  return useQuery({
    queryKey: learningKeys.chapter(nodeId),
    queryFn: ({ signal }) => apiFetch<LearningChapter>(`/lessons/chapters/${nodeId}`, { signal }),
    enabled,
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
