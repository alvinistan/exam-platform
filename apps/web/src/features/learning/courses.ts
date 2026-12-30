import { useQueries } from '@tanstack/react-query';
import { useCategories, type Category } from '@/features/exams/api';
import { learningTreeQuery, useLearningCategories, type LearningTree, type PublicNode } from './api';

/**
 * A course as students see it: the item that holds chapters (a subject, usually) inside its category (an exam board,
 * usually). It is put together from the published tree; there is no course record, and nobody enrols.
 */
export interface Course {
  /** The holding item's id, or the category's when chapters sit directly in it. */
  id: string;
  title: string;
  /** The holding item's own name, for short buttons. */
  shortTitle: string;
  categoryId: string;
  categoryName: string;
  /** Its name inside the category: "Biology", or "AS Level Biology" when a level sits above the subject. */
  nameInCategory: string;
  /** The subject it belongs to: itself, unless the subject is divided into parts. */
  subject: { id: string; title: string; shortTitle: string; to: string };
  /** "AS Level" or "A Level" when it is one part of a subject; its chapters then follow on from the part before. */
  part: string | null;
  /** The number of its first chapter. */
  firstNumber: number;
  description: string | null;
  chapters: PublicNode[];
  /** Its page. */
  to: string;
}

/**
 * A title without the content team's code in front: "C01 - Cell structure" reads "Cell structure". Display only: ids,
 * slugs and the stored title keep the code.
 */
export const plainTitle = (title: string) => title.replace(/^C\d{2}(-S\d{2})?\s*[-–—:]\s+(?=\S)/, '');

/** "1. Cell Structure" beside its own number reads "Cell Structure". Display only. */
export const unnumbered = (title: string) => title.replace(/^\d{1,2}[.)]\s+(?=\S)/, '');

/** The words on a button that opens what is published: the only course by name, unless the name is long. */
export const exploreLabel = (courses: Course[]) => {
  const subject = onlySubject(courses);
  if (!subject) return 'Explore courses';
  return subject.shortTitle.length > 24 ? 'Explore the course' : `Explore ${subject.shortTitle}`;
};

/** The subject, when everything published is one subject (in one or several parts). */
export const onlySubject = (courses: Course[]): Course['subject'] | undefined =>
  courses.every((c) => c.subject.id === courses[0]?.subject.id) ? courses[0]?.subject : undefined;

/** Courses gathered by subject, in order: the parts of a divided subject stay together. */
export function bySubject(courses: Course[]): { subject: Course['subject']; courses: Course[] }[] {
  const groups = new Map<string, Course[]>();
  for (const c of courses) groups.set(c.subject.id, [...(groups.get(c.subject.id) ?? []), c]);
  return [...groups.values()].flatMap((list) => (list[0] ? [{ subject: list[0].subject, courses: list }] : []));
}

/** The number each chapter shows, by its parent: a subject's parts are numbered as one. */
export function firstNumbers(tree: LearningTree): Map<string | null, number> {
  const chapterLevel = tree.levels.find((l) => l.chapter);
  const partDepth = tree.levels.find((l) => l.part)?.depth;
  const byId = new Map(tree.nodes.map((n) => [n.id, n]));
  const inSubject = new Map<string | null, number>();
  const first = new Map<string | null, number>();
  for (const n of tree.nodes) {
    if (n.depth !== chapterLevel?.depth) continue;
    const parent = n.parentId === null ? undefined : byId.get(n.parentId);
    const subject = parent && parent.depth === partDepth ? parent.parentId : n.parentId;
    const number = (inSubject.get(subject) ?? 0) + 1;
    inSubject.set(subject, number);
    if (!first.has(n.parentId)) first.set(n.parentId, number);
  }
  return first;
}

/** The published courses of one category, in reading order. */
export function coursesOf(category: Category, tree: LearningTree): Course[] {
  const chapterDepth = tree.levels.find((l) => l.chapter)?.depth ?? 0;
  const byId = new Map(tree.nodes.map((n) => [n.id, n]));
  const chapters = new Map<string | null, PublicNode[]>();
  for (const n of tree.nodes) {
    if (n.depth === chapterDepth) chapters.set(n.parentId, [...(chapters.get(n.parentId) ?? []), n]);
  }
  const partDepth = tree.levels.find((l) => l.part)?.depth;
  const numbers = firstNumbers(tree);
  // "Cambridge" + "Biology"; a name that already says "Cambridge" isn't said twice
  const join = (parts: string[]) =>
    parts.reduceRight((rest, name) => (rest.toLowerCase().includes(name.toLowerCase()) ? rest : `${name} ${rest}`));
  const page = `/learn/${category.slug}`;
  return [...chapters].map(([parentId, list]) => {
    const holder = parentId === null ? undefined : byId.get(parentId);
    const part = holder && holder.depth === partDepth ? plainTitle(holder.title) : null;
    // the subject itself: the holder, or the item above it when the holder is only a part
    const own = part === null ? holder : byId.get(holder?.parentId ?? '');
    const names: string[] = [];
    for (let n = own; n; n = n.parentId === null ? undefined : byId.get(n.parentId)) names.unshift(plainTitle(n.title));
    const subject = {
      id: own?.id ?? category.id,
      title: join([category.name, ...names]),
      shortTitle: own ? plainTitle(own.title) : category.name,
      to: page,
    };
    const withPart = (name: string) => (part === null ? name : `${name}: ${part}`);
    return {
      id: parentId ?? category.id,
      title: withPart(subject.title),
      shortTitle: withPart(subject.shortTitle),
      categoryId: category.id,
      categoryName: category.name,
      nameInCategory: names.length > 0 ? join(names) : category.name,
      subject,
      part,
      firstNumber: numbers.get(parentId) ?? 1,
      description: holder?.description ?? own?.description ?? category.description ?? null,
      chapters: list,
      // the category's address shows its only course; with several, ?course= picks one
      to: chapters.size > 1 && parentId !== null ? `${page}?course=${parentId}` : page,
    };
  });
}

/** Every published course, from the same public APIs as the course pages. */
export function useCourses() {
  const learning = useLearningCategories();
  const categories = useCategories();
  const list = (learning.data ?? [])
    .map((l) => categories.data?.find((c) => c.id === l.categoryId))
    .filter((c): c is Category => c !== undefined);
  const trees = useQueries({ queries: list.map((c) => learningTreeQuery(c.id)) });
  const courses = list.flatMap((c, i) => {
    const tree = trees[i]?.data;
    return tree ? coursesOf(c, tree) : [];
  });
  return {
    courses,
    isPending: learning.isPending || (categories.isPending && !learning.isError) || trees.some((t) => t.isPending),
    /** Something didn't load; the courses that did are still listed. */
    isError: learning.isError || categories.isError || trees.some((t) => t.isError),
    refetch: () => {
      void learning.refetch();
      void categories.refetch();
      for (const t of trees) if (t.isError) void t.refetch();
    },
  };
}
