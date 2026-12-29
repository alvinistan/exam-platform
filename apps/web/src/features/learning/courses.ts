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

/** The words on a button that opens what is published: the only course by name, unless the name is long. */
export const exploreLabel = (courses: Course[]) => {
  const [first] = courses;
  if (!first || courses.length > 1) return 'Explore courses';
  return first.shortTitle.length > 24 ? 'Explore the course' : `Explore ${first.shortTitle}`;
};

/** The published courses of one category, in reading order. */
export function coursesOf(category: Category, tree: LearningTree): Course[] {
  const chapterDepth = tree.levels.find((l) => l.chapter)?.depth ?? 0;
  const byId = new Map(tree.nodes.map((n) => [n.id, n]));
  const chapters = new Map<string | null, PublicNode[]>();
  for (const n of tree.nodes) {
    if (n.depth === chapterDepth) chapters.set(n.parentId, [...(chapters.get(n.parentId) ?? []), n]);
  }
  return [...chapters].map(([parentId, list]) => {
    const names: string[] = [];
    let holder = parentId === null ? undefined : byId.get(parentId);
    const shortTitle = holder ? plainTitle(holder.title) : category.name;
    const description = holder?.description ?? category.description ?? null;
    for (; holder; holder = holder.parentId === null ? undefined : byId.get(holder.parentId)) names.unshift(plainTitle(holder.title));
    // "Cambridge" + "Biology"; a name that already says "Cambridge" isn't said twice
    const join = (parts: string[]) =>
      parts.reduceRight((rest, name) => (rest.toLowerCase().includes(name.toLowerCase()) ? rest : `${name} ${rest}`));
    return {
      id: parentId ?? category.id,
      title: join([category.name, ...names]),
      shortTitle,
      categoryId: category.id,
      categoryName: category.name,
      nameInCategory: names.length > 0 ? join(names) : category.name,
      description,
      chapters: list,
      // the category's address shows its only course; with several, ?course= picks one
      to: chapters.size > 1 && parentId !== null ? `/learn/${category.slug}?course=${parentId}` : `/learn/${category.slug}`,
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
