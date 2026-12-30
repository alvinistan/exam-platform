import type { ReactNode } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { BookOpen, Bookmark, CheckCircle2, ChevronRight, Lock } from 'lucide-react';
import { Badge, Breadcrumbs, Button, EmptyState, ErrorState, Skeleton, buttonClasses } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { useAppearance } from '@/features/appearance/api';
import { cn } from '@/lib/cn';
import { useAuth } from '@/lib/auth/AuthContext';
import { useCategories } from '@/features/exams/api';
import {
  levelAt,
  useBookmarks,
  useCategoryAccess,
  useChapterProgress,
  useLearningCategories,
  useLearningChapter,
  useLearningTree,
  useSubtopicPage,
  type NodeProgress,
  type PublicNode,
} from './api';
import { CourseCard, CourseCards, CourseProgress } from './CourseCard';
import { coursesOf, onlySubject, plainTitle, unnumbered, useCourses, type Course } from './courses';
import { LearnShell } from './LearnShell';
import { resourceName } from './resources';
import { LessonView } from './LessonView';
import { SavedLessons } from './SavedLessons';

function Loading({ label }: { label: string }) {
  return (
    <div className="flex flex-col gap-3" aria-busy="true">
      <p role="status" className="sr-only">
        {label}
      </p>
      {Array.from({ length: 3 }, (_, i) => (
        <Skeleton key={i} className="h-16 w-full" />
      ))}
    </div>
  );
}

function Page({ title, children }: { title: string; children: ReactNode }) {
  return (
    <div className="mx-auto flex max-w-[960px] flex-col gap-6 px-4 py-10 sm:px-8">
      <title>{`${title} · Edubito`}</title>
      {children}
    </div>
  );
}

const notFound = (error: unknown) => error instanceof ApiError && error.status === 404;

/** /learn — every published course. */
export function LearnPage() {
  const signedIn = useAuth().state.status === 'signedIn';
  const { courses, isPending, isError, refetch } = useCourses();

  return (
    <Page title="Courses">
      <div className="flex flex-col gap-1">
        <h1 className="text-3xl font-extrabold tracking-tight">Explore courses</h1>
        <p className="text-muted">Choose your course and study at your own pace.</p>
        {signedIn && (
          <p className="text-sm">
            <Link to="/learn/saved" className="inline-flex items-center gap-1 py-1">
              <Bookmark aria-hidden="true" className="size-4" /> Saved for revision
            </Link>
          </p>
        )}
      </div>
      {isPending ? (
        <Loading label="Loading courses…" />
      ) : (
        <>
          {isError && <ErrorState title={courses.length > 0 ? 'Some courses didn’t load' : 'We couldn’t load the courses'} onRetry={refetch} />}
          {courses.length > 0 ? (
            <CourseCards courses={courses} />
          ) : (
            !isError && (
              <EmptyState icon={BookOpen} title="Courses are not available yet">
                <p>Courses appear here as soon as they are published.</p>
              </EmptyState>
            )
          )}
        </>
      )}
    </Page>
  );
}

/**
 * /learn/:categorySlug — the category's course and its chapters. With several courses it lists each one's chapters, and
 * ?course=<id> shows just that one. /learn/:categorySlug/sections/:sectionKey
 * is the same tree for one section (the Learning menu): its chapters open that section's tab on each page.
 */
export function LearnCategoryPage() {
  const { categorySlug = '', sectionKey } = useParams();
  const [params] = useSearchParams();
  const categories = useCategories();
  const category = categories.data?.find((c) => c.slug === categorySlug);
  const learning = useLearningCategories();
  const section = sectionKey
    ? learning.data?.find((l) => l.categoryId === category?.id)?.sections.find((x) => x.key === sectionKey)
    : undefined;
  const sectionMissing = sectionKey !== undefined && learning.isSuccess && category !== undefined && !section;
  const tree = useLearningTree(category?.id);
  const { state } = useAuth();
  const access = useCategoryAccess(category?.id, state.status === 'signedIn');
  const paidOpen = access.data?.paidChapters === true;

  if (categories.isPending || (category && tree.isPending) || (sectionKey !== undefined && learning.isPending)) {
    return (
      <Page title="Courses">
        <Loading label="Loading chapters…" />
      </Page>
    );
  }
  if (categories.isError || (tree.isError && !notFound(tree.error))) {
    return (
      <Page title="Courses">
        <ErrorState
          title="We couldn’t load this category"
          onRetry={() => void (category ? tree.refetch() : categories.refetch())}
        />
      </Page>
    );
  }
  if (!category || !tree.data || sectionMissing) {
    return (
      <Page title="Not found">
        <EmptyState icon={BookOpen} title="These lessons aren’t available" headingLevel="h1">
          <p>
            <Link to="/learn">See all courses</Link>
          </p>
        </EmptyState>
      </Page>
    );
  }

  const { levels } = tree.data;
  const chapterLevel = levels.find((l) => l.chapter);
  const chapterName = chapterLevel?.name.toLowerCase() ?? 'chapter';
  const all = coursesOf(category, tree.data);
  const course = all.length === 1 ? all[0] : all.find((c) => c.id === params.get('course'));
  const shown = course ? [course] : all;
  // a subject in parts (AS Level, A Level): its own page shows a card for each
  const subject = onlySubject(all);
  const inParts = !course && !section && all.length > 0 && all.every((c) => c.part !== null);
  const title = course?.title ?? subject?.title ?? category.name;
  const query = section ? `?section=${section.key}` : '';
  const list = (c: Course) => (
    <ChapterList
      chapters={c.chapters}
      start={c.firstNumber}
      label={chapterLevel?.pluralName ?? 'Chapters'}
      linkFor={(n) => `/learn/${category.slug}/chapters/${n.id}${query}`}
      paidOpen={paidOpen}
    />
  );
  return (
    <LearnShell title={section ? `${resourceName(section)} · ${title}` : title} categorySlug={category.slug}>
      <Breadcrumbs
        items={[
          { label: 'Courses', to: '/learn' },
          ...(course?.part ? [{ label: course.subject.title, to: course.subject.to }] : []),
          ...(section ? [{ label: title, to: course?.to ?? `/learn/${category.slug}` }, { label: resourceName(section) }] : [{ label: course?.part ?? title }]),
        ]}
      />
      <div className="flex flex-col gap-1">
        {section && <p className="text-sm font-semibold text-muted">{title}</p>}
        <h1 className="text-3xl font-extrabold tracking-tight text-balance">{section ? resourceName(section) : title}</h1>
        {!section && course?.description && <p className="text-muted">{course.description}</p>}
        <p className="text-muted">
          {section
            ? `Choose a ${chapterName}; each page opens on ${resourceName(section)}.`
            : inParts
              ? 'Choose a course to see its chapters.'
              : `Choose a ${chapterName} to begin.`}
        </p>
      </div>
      {shown.length === 0 ? (
        <EmptyState icon={BookOpen} title={`${chapterLevel?.pluralName ?? 'Chapters'} are not available yet`}>
          <p>Nothing has been published in this course so far.</p>
        </EmptyState>
      ) : course ? (
        <>
          {!section && <CourseProgress course={course} />}
          {list(course)}
        </>
      ) : inParts ? (
        subject ? (
          <ul className="grid grid-cols-1 gap-5 sm:grid-cols-2">
            {all.map((c) => (
              <li key={c.id}>
                <CourseCard course={c} />
              </li>
            ))}
          </ul>
        ) : (
          <CourseCards courses={all} />
        )
      ) : (
        shown.map((c) => (
          <section key={c.id} aria-labelledby={`course-${c.id}`} className="flex flex-col gap-3">
            <h2 id={`course-${c.id}`} className="text-xl font-bold">
              {c.title}
            </h2>
            {list(c)}
          </section>
        ))
      )}
    </LearnShell>
  );
}

/** A course's published chapters as one compact list: number, name and whether it is open to this student. */
function ChapterList({
  chapters,
  start,
  label,
  linkFor,
  paidOpen,
}: {
  chapters: PublicNode[];
  /** The first chapter's number: a subject's later part carries on from the one before. */
  start: number;
  label: string;
  linkFor: (n: PublicNode) => string;
  /** The student's plan opens paid chapters. */
  paidOpen: boolean;
}) {
  const cards = useAppearance().chapterLayout === 'CARDS';
  return (
    <ol
      aria-label={label}
      start={start}
      className={cards ? 'grid gap-3 sm:grid-cols-2' : 'divide-y divide-border overflow-hidden rounded-lg border border-border bg-surface'}
    >
      {chapters.map((n, i) => (
        <li key={n.id}>
          <Link
            to={linkFor(n)}
            className={cn(
              'flex min-h-14 items-center gap-3 px-4 py-3 text-ink no-underline hover:bg-surface-2 hover:text-ink focus-visible:relative',
              cards && 'h-full rounded-lg border border-border bg-surface py-5 hover:border-primary hover:bg-surface',
            )}
          >
            <span className="w-7 flex-none font-bold text-primary tabular-nums">{start + i}.</span>
            <span className="min-w-0 flex-1">
              <span className="block font-semibold">{unnumbered(plainTitle(n.title))}</span>
              {n.description && <span className="block text-sm text-muted">{n.description}</span>}
            </span>
            {n.free ? (
              <Badge tone="free">Free</Badge>
            ) : (
              !paidOpen && (
                <Badge tone="premium">
                  <Lock aria-hidden="true" className="size-3.5" /> Plan required
                </Badge>
              )
            )}
            <ChevronRight aria-hidden="true" className="hidden size-4 flex-none text-muted sm:block" />
          </Link>
        </li>
      ))}
    </ol>
  );
}

/** /learn/:categorySlug/chapters/:chapterId — one chapter and what is published inside it. */
export function LearnChapterPage() {
  const { categorySlug = '', chapterId = '' } = useParams();
  // From the Learning menu: keep the chosen section on the pages this chapter links to
  const [params] = useSearchParams();
  const section = params.get('section');
  const query = section ? `?section=${encodeURIComponent(section)}` : '';
  const chapter = useLearningChapter(chapterId);
  const categories = useCategories();
  const category = categories.data?.find((c) => c.slug === categorySlug);
  const { state } = useAuth();
  const access = useCategoryAccess(chapter.data?.categoryId, state.status === 'signedIn' && chapter.data?.chapter.free === false);
  const progress = useChapterProgress(chapterId, state.status === 'signedIn' && chapter.isSuccess);
  const tree = useLearningTree(category?.id);

  if (chapter.isPending) {
    return (
      <Page title="Courses">
        <Loading label="Loading the chapter…" />
      </Page>
    );
  }
  if (chapter.isError || (category && category.id !== chapter.data.categoryId)) {
    return (
      <Page title="Not found">
        {chapter.isError && !notFound(chapter.error) ? (
          <ErrorState title="We couldn’t load this chapter" onRetry={() => void chapter.refetch()} />
        ) : (
          <EmptyState icon={BookOpen} title="This chapter isn’t available" headingLevel="h1">
            <p>
              <Link to={`/learn/${categorySlug}`}>See the other chapters</Link>
            </p>
          </EmptyState>
        )}
      </Page>
    );
  }

  const { levels, path, nodes } = chapter.data;
  const ch = chapter.data.chapter;
  const below = levelAt(levels, ch.depth + 1);
  const pageDepth = levels.find((l) => l.sections)?.depth ?? -1;
  const courses = category && tree.data ? coursesOf(category, tree.data) : [];
  const course = courses.find((c) => c.chapters.some((n) => n.id === ch.id));
  const number = course ? course.firstNumber + course.chapters.findIndex((n) => n.id === ch.id) : 0;
  const levelName = levelAt(levels, ch.depth)?.name ?? 'Chapter';
  const topics = nodes.filter((n) => n.parentId === ch.id);
  const done = (progress.data ?? []).reduce((sum, p) => sum + p.completed, 0);
  const total = (progress.data ?? []).reduce((sum, p) => sum + p.total, 0);
  const locked = !ch.free && access.data?.paidChapters !== true;
  return (
    <LearnShell title={plainTitle(ch.title)} categorySlug={categorySlug} chapterId={ch.id}>
      <Breadcrumbs
        items={[
          { label: 'Courses', to: '/learn' },
          { label: course?.title ?? category?.name ?? 'Course', to: course?.to ?? `/learn/${categorySlug}` },
          // the course's name already carries these once the tree is here
          ...(course ? [] : path.map((p) => ({ label: plainTitle(p.title), key: p.id }))),
          { label: plainTitle(ch.title) },
        ]}
      />
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div className="flex min-w-0 flex-col gap-2">
          <p className="text-sm font-semibold text-muted">
            {levelName}
            {number > 0 && ` ${number}`}
          </p>
          <div className="flex flex-wrap items-center gap-3">
            <h1 className="text-3xl font-extrabold tracking-tight text-balance">{plainTitle(ch.title)}</h1>
            {ch.free && <Badge tone="free">Free</Badge>}
            {locked && (
              <Badge tone="premium">
                <Lock aria-hidden="true" className="size-3.5" /> Plan required
              </Badge>
            )}
          </div>
          {ch.description && <p className="text-muted">{ch.description}</p>}
        </div>
        {total > 0 && (
          <p className="rounded-full border border-border bg-surface px-3 py-1 text-sm font-semibold tabular-nums">
            {done} of {total} published lessons completed
          </p>
        )}
      </div>
      {below && (
        <section aria-labelledby="chapter-topics" className="flex flex-col gap-3">
          <h2 id="chapter-topics" className="text-xl font-bold">
            Topics in this {levelName.toLowerCase()}
          </h2>
          {topics.length === 0 ? (
            <p className="text-muted">Topics are not available yet.</p>
          ) : (
            <TopicList
              nodes={nodes}
              parentId={ch.id}
              pageDepth={pageDepth}
              linkFor={(n) => `/learn/${categorySlug}/chapters/${ch.id}/subtopics/${n.id}${query}`}
              progress={progress.data}
            />
          )}
        </section>
      )}
    </LearnShell>
  );
}

/** Items inside a chapter; those on the deepest level open their learning page, others head a group. */
function TopicList({
  nodes,
  parentId,
  pageDepth,
  linkFor,
  progress,
}: {
  nodes: PublicNode[];
  parentId: string;
  pageDepth: number;
  linkFor: (n: PublicNode) => string;
  /** The signed-in student's progress per page (Phase 10). */
  progress?: NodeProgress[] | undefined;
}) {
  const children = nodes.filter((n) => n.parentId === parentId);
  if (children.length === 0) return null;
  return (
    <ol className="divide-y divide-border overflow-hidden rounded-lg border border-border bg-surface">
      {children.map((n) =>
        n.depth === pageDepth ? (
          <li key={n.id} className="relative flex min-h-14 flex-wrap items-center gap-x-3 gap-y-1 px-4 py-3 hover:bg-surface-2">
            <span className="min-w-0 flex-1 basis-52">
              {/* the whole row opens the topic; the link's name stays just the title */}
              <Link to={linkFor(n)} className="font-semibold text-ink no-underline after:absolute after:inset-0 hover:text-ink">
                {plainTitle(n.title)}
              </Link>
              {n.description && <span className="block text-sm text-muted">{n.description}</span>}
            </span>
            <PageDone p={progress?.find((x) => x.nodeId === n.id)} />
            <ChevronRight aria-hidden="true" className="hidden size-4 flex-none text-muted sm:block" />
          </li>
        ) : (
          <li key={n.id} className="flex flex-col gap-2 p-4">
            <span className="font-bold">{plainTitle(n.title)}</span>
            {n.description && <span className="block text-sm text-muted">{n.description}</span>}
            <TopicList nodes={nodes} parentId={n.id} pageDepth={pageDepth} linkFor={linkFor} progress={progress} />
          </li>
        ),
      )}
    </ol>
  );
}

function PageDone({ p }: { p: NodeProgress | undefined }) {
  if (!p || p.total === 0) return null;
  const all = p.completed === p.total;
  return (
    <span className={`inline-flex items-center gap-1 text-sm ${all ? 'text-success-ink' : 'text-muted'}`}>
      {all && <CheckCircle2 aria-hidden="true" className="size-3.5" />}
      {p.completed} of {p.total} completed
    </span>
  );
}

/** /learn/saved — the signed-in student's saved pages and topics (Phase 10). */
export function LearnSavedPage() {
  const { state, signIn } = useAuth();
  const signedIn = state.status === 'signedIn';
  const bookmarks = useBookmarks(signedIn);
  const categories = useCategories();
  if (state.status === 'signedOut') {
    return (
      <Page title="Saved for revision">
        <EmptyState icon={Bookmark} title="Sign in to see what you saved" headingLevel="h1">
          <p className="mt-3">
            <Button onClick={() => signIn('/learn/saved')}>Sign in</Button>
          </p>
        </EmptyState>
      </Page>
    );
  }
  const saved = bookmarks.data ?? [];
  // one list per category, in the order the newest saves come; headings only when there is more than one
  const groups = [...new Set(saved.map((b) => b.categoryId))].map((id) => ({
    id,
    name: categories.data?.find((c) => c.id === id)?.name ?? 'Other lessons',
    items: saved.filter((b) => b.categoryId === id),
  }));
  return (
    <Page title="Saved for revision">
      <Breadcrumbs items={[{ label: 'Courses', to: '/learn' }, { label: 'Saved' }]} />
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h1 className="text-3xl font-extrabold tracking-tight">Saved for revision</h1>
          {saved.length > 0 && (
            <p className="text-muted">
              {saved.length} saved {saved.length === 1 ? 'lesson' : 'lessons'}, newest first
            </p>
          )}
        </div>
        {saved.length > 0 && (
          <Link to="/learn" className={buttonClasses('secondary')}>
            Browse courses
          </Link>
        )}
      </div>
      {!signedIn || bookmarks.isPending || categories.isPending ? (
        <Loading label="Loading what you saved…" />
      ) : bookmarks.isError ? (
        <ErrorState title="We couldn’t load what you saved" onRetry={() => void bookmarks.refetch()} />
      ) : saved.length === 0 ? (
        <EmptyState
          icon={Bookmark}
          title="No saved lessons yet"
          action={
            <Link to="/learn" className={buttonClasses('primary')}>
              Browse courses
            </Link>
          }
        >
          <p>Save a lesson to revisit it here whenever you need.</p>
        </EmptyState>
      ) : groups.length === 1 ? (
        <SavedLessons items={saved} removable />
      ) : (
        groups.map((g) => (
          <section key={g.id} aria-labelledby={`saved-${g.id}`} className="flex flex-col gap-3">
            <h2 id={`saved-${g.id}`} className="text-xl font-bold">
              {g.name}
            </h2>
            <SavedLessons items={g.items} removable />
          </section>
        ))
      )}
    </Page>
  );
}

/** /learn/:categorySlug/chapters/:chapterId/subtopics/:subtopicId — a subtopic's learning page (signed in). */
export function LearnSubtopicPage() {
  const { categorySlug = '', chapterId = '', subtopicId = '' } = useParams();
  // Previous and Next stay on the section the student is reading
  const [params] = useSearchParams();
  const section = params.get('section');
  const { state, signIn } = useAuth();
  const signedIn = state.status === 'signedIn';
  const page = useSubtopicPage(subtopicId);
  const categories = useCategories();
  const category = categories.data?.find((c) => c.slug === categorySlug);
  const tree = useLearningTree(category?.id);

  if (state.status === 'signedOut' || (page.error instanceof ApiError && page.error.status === 401)) {
    return (
      <Page title="Sign in to learn">
        <EmptyState icon={Lock} title="Sign in to read lessons" headingLevel="h1">
          <p>Lessons are free to read with an account, starting with the first chapter of every subject.</p>
          <p className="mt-3">
            <Button onClick={() => signIn()}>Sign in</Button>
          </p>
        </EmptyState>
      </Page>
    );
  }
  if (!signedIn || page.isPending) {
    return (
      <Page title="Courses">
        <Loading label="Loading the lesson…" />
      </Page>
    );
  }
  if (page.isError || (category && category.id !== page.data.categoryId) || page.data.chapter.id !== chapterId) {
    return (
      <Page title="Not found">
        {page.isError && !notFound(page.error) ? (
          <ErrorState title="We couldn’t load this lesson" onRetry={() => void page.refetch()} />
        ) : (
          <EmptyState icon={BookOpen} title="This lesson isn’t available" headingLevel="h1">
            <p>
              <Link to={`/learn/${categorySlug}`}>See the chapters</Link>
            </p>
          </EmptyState>
        )}
      </Page>
    );
  }
  const data = page.data;
  const course =
    category && tree.data ? coursesOf(category, tree.data).find((c) => c.chapters.some((n) => n.id === data.chapter.id)) : undefined;
  return (
    <LearnShell title={plainTitle(data.subtopic.title)} categorySlug={categorySlug} chapterId={data.chapter.id} subtopicId={data.subtopic.id}>
      <LessonView
        page={data}
        sectionPath={(sectionId) => `/lessons/subtopics/${data.subtopic.id}/sections/${sectionId}`}
        linkFor={(n) =>
          `/learn/${categorySlug}/chapters/${n.chapterId}/subtopics/${n.id}${section ? `?section=${encodeURIComponent(section)}` : ''}`
        }
        breadcrumb={
          <Breadcrumbs
            items={[
              { label: 'Courses', to: '/learn' },
              { label: course?.title ?? category?.name ?? 'Course', to: course?.to ?? `/learn/${categorySlug}` },
              ...data.path.filter((p) => !course || p.depth >= data.chapter.depth).map((p) => ({
                label: plainTitle(p.title),
                key: p.id,
                to: p.id === data.chapter.id ? `/learn/${categorySlug}/chapters/${p.id}` : undefined,
              })),
            ]}
          />
        }
      />
    </LearnShell>
  );
}
