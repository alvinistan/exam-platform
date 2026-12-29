import type { ReactNode } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { BookOpen, Bookmark, CheckCircle2, ChevronRight, Lock } from 'lucide-react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Badge, Breadcrumbs, Button, Card, EmptyState, ErrorState, Skeleton, buttonClasses } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { useAuth } from '@/lib/auth/AuthContext';
import { useCategories, type Category } from '@/features/exams/api';
import {
  levelAt,
  removeBookmark,
  useBookmarks,
  useCategoryAccess,
  useChapterProgress,
  useLearningCategories,
  useLearningChapter,
  useLearningTree,
  useSubtopicPage,
  learningKeys,
  type NodeProgress,
  type PublicLevel,
  type PublicNode,
} from './api';
import { LearnShell } from './LearnShell';
import { LessonView } from './LessonView';
import { SectionIcon } from './SectionIcon';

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

/** /learn — categories with published lessons (Learning area, ADR-021). */
export function LearnPage() {
  const signedIn = useAuth().state.status === 'signedIn';
  const learning = useLearningCategories();
  const categories = useCategories();
  const pending = learning.isPending || categories.isPending;
  const list: Category[] = (learning.data ?? [])
    .map((l) => categories.data?.find((c) => c.id === l.categoryId))
    .filter((c): c is Category => c !== undefined);

  return (
    <Page title="Courses">
      <div className="flex flex-col gap-1">
        <h1 className="text-3xl font-extrabold tracking-tight">Explore courses</h1>
        <p className="text-muted">Choose your course and study at your own pace.</p>
        {signedIn && (
          <p className="text-sm">
            <Link to="/learn/saved" className="inline-flex items-center gap-1">
              <Bookmark aria-hidden="true" className="size-4" /> Saved for revision
            </Link>
          </p>
        )}
      </div>
      {pending ? (
        <Loading label="Loading lessons…" />
      ) : learning.isError || categories.isError ? (
        <ErrorState
          title="We couldn’t load the lessons"
          onRetry={() => {
            void learning.refetch();
            void categories.refetch();
          }}
        />
      ) : list.length === 0 ? (
        <EmptyState icon={BookOpen} title="Courses are not available yet">
          <p>Courses appear here as soon as they are published.</p>
        </EmptyState>
      ) : (
        <ul className="grid gap-3 sm:grid-cols-2">
          {list.map((c) => (
            <li key={c.id}>
              <Link
                to={`/learn/${c.slug}`}
                className="flex h-full items-start justify-between gap-3 rounded-lg border border-border bg-surface p-5 text-ink no-underline hover:border-primary"
              >
                <span className="flex flex-col gap-1">
                  <span className="text-lg font-bold">{c.name}</span>
                  {c.description && <span className="text-sm text-muted">{c.description}</span>}
                </span>
                <ChevronRight aria-hidden="true" className="mt-1 size-5 flex-none text-muted" />
              </Link>
            </li>
          ))}
        </ul>
      )}
    </Page>
  );
}

/**
 * /learn/:categorySlug — the category's published tree down to its chapters. /learn/:categorySlug/sections/:sectionKey
 * is the same tree for one section (the Learning menu): its chapters open that section's tab on each page.
 */
export function LearnCategoryPage() {
  const { categorySlug = '', sectionKey } = useParams();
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

  const { levels, nodes } = tree.data;
  const chapterDepth = levels.find((l) => l.chapter)?.depth ?? 0;
  const chapterLevel = levelAt(levels, chapterDepth);
  const query = section ? `?section=${section.key}` : '';
  return (
    <LearnShell title={section ? `${section.name} · ${category.name}` : category.name} categorySlug={category.slug}>
      <Breadcrumbs
        items={
          section
            ? [{ label: 'Courses', to: '/learn' }, { label: category.name, to: `/learn/${category.slug}` }, { label: section.name }]
            : [{ label: 'Courses', to: '/learn' }, { label: category.name }]
        }
      />
      {section ? (
        <div className="flex flex-col gap-1">
          <p className="text-xs font-bold tracking-wider text-muted uppercase">{category.name}</p>
          <h1 className="text-3xl font-extrabold tracking-tight">{section.name}</h1>
          <p className="text-muted">
            Choose a {chapterLevel?.name.toLowerCase() ?? 'chapter'}; each page opens on {section.name}.
          </p>
        </div>
      ) : (
        <div className="flex flex-col gap-1">
          <h1 className="text-3xl font-extrabold tracking-tight">{category.name}</h1>
          <p className="text-muted">Choose a {chapterLevel?.name.toLowerCase() ?? 'chapter'} to start learning.</p>
        </div>
      )}
      {nodes.length === 0 ? (
        <EmptyState icon={BookOpen} title="Chapters are not available yet">
          <p>Nothing has been published in this course so far.</p>
        </EmptyState>
      ) : (
        <TreeList
          nodes={nodes}
          parentId={null}
          levels={levels}
          chapterDepth={chapterDepth}
          chapterLink={(n) => `/learn/${category.slug}/chapters/${n.id}${query}`}
          chapterName={chapterLevel?.pluralName ?? 'Chapters'}
          paidOpen={paidOpen}
        />
      )}
    </LearnShell>
  );
}

/** Items above the chapter level become headed groups; chapters become links. */
function TreeList({
  nodes,
  parentId,
  levels,
  chapterDepth,
  chapterLink,
  chapterName,
  paidOpen,
}: {
  nodes: PublicNode[];
  parentId: string | null;
  levels: PublicLevel[];
  chapterDepth: number;
  chapterLink: (n: PublicNode) => string;
  chapterName: string;
  /** The student's plan opens paid chapters, so they show no lock. */
  paidOpen: boolean;
}) {
  const children = nodes.filter((n) => n.parentId === parentId);
  if (children.length === 0) return null;
  if (children[0]?.depth === chapterDepth) {
    return (
      <ol aria-label={chapterName} className="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
        {children.map((n, i) => (
          <li key={n.id}>
            <Link
              to={chapterLink(n)}
              className="flex h-full flex-col gap-3 rounded-lg border border-border bg-surface p-4 text-ink no-underline hover:border-primary hover:shadow-raised"
            >
              <span className="flex items-start justify-between gap-2">
                <span className="flex size-10 flex-none items-center justify-center rounded-md bg-primary-soft text-lg font-extrabold tabular-nums text-primary-ink">
                  {i + 1}
                </span>
                {n.free && <Badge tone="free">Free</Badge>}
                {!n.free && !paidOpen && (
                  <Badge tone="premium">
                    <Lock aria-hidden="true" className="size-3.5" /> Plan required
                  </Badge>
                )}
              </span>
              <span className="flex flex-col gap-1">
                <span className="font-bold">{n.title}</span>
                {n.description && <span className="text-sm text-muted">{n.description}</span>}
              </span>
            </Link>
          </li>
        ))}
      </ol>
    );
  }
  const Heading = parentId === null ? 'h2' : 'h3';
  return (
    <div className="flex flex-col gap-6">
      {children.map((n) => (
        <section key={n.id} aria-labelledby={`node-${n.id}`} className="flex flex-col gap-3">
          <div>
            <p className="text-xs font-bold tracking-wider text-muted uppercase">{levelAt(levels, n.depth)?.name}</p>
            <Heading id={`node-${n.id}`} className="text-xl font-bold">
              {n.title}
            </Heading>
            {n.description && <p className="text-muted">{n.description}</p>}
          </div>
          <TreeList
            nodes={nodes}
            parentId={n.id}
            levels={levels}
            chapterDepth={chapterDepth}
            chapterLink={chapterLink}
            chapterName={chapterName}
            paidOpen={paidOpen}
          />
        </section>
      ))}
    </div>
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
  const learning = useLearningCategories();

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
  const firstPage = nodes.find((n) => n.depth === pageDepth);
  const sections = learning.data?.find((l) => l.categoryId === chapter.data.categoryId)?.sections ?? [];
  const done = (progress.data ?? []).reduce((sum, p) => sum + p.completed, 0);
  const total = (progress.data ?? []).reduce((sum, p) => sum + p.total, 0);
  const locked = !ch.free && access.data?.paidChapters !== true;
  return (
    <LearnShell title={ch.title} categorySlug={categorySlug} chapterId={ch.id}>
      <Breadcrumbs
        items={[
          { label: 'Courses', to: '/learn' },
          { label: category?.name ?? 'Lessons', to: `/learn/${categorySlug}` },
          ...path.map((p) => ({ label: p.title, key: p.id })),
        ]}
      />
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div className="flex min-w-0 flex-col gap-2">
          <p className="text-xs font-bold tracking-wider text-muted uppercase">{levelAt(levels, ch.depth)?.name}</p>
          <div className="flex flex-wrap items-center gap-3">
            <h1 className="text-3xl font-extrabold tracking-tight">{ch.title}</h1>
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
            {done} of {total} done
          </p>
        )}
      </div>
      {sections.length > 0 && firstPage && (
        <section aria-labelledby="chapter-sections" className="flex flex-col gap-3">
          <h2 id="chapter-sections" className="text-lg font-bold">
            Study this {levelAt(levels, ch.depth)?.name.toLowerCase() ?? 'chapter'} your way
          </h2>
          <ul className="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
            {sections.map((sec, i) => (
              <li key={sec.id}>
                <Link
                  to={`/learn/${categorySlug}/chapters/${ch.id}/subtopics/${firstPage.id}?section=${encodeURIComponent(sec.key)}`}
                  className="flex h-full items-center gap-3 rounded-lg border border-border bg-surface p-4 text-ink no-underline hover:border-primary hover:shadow-raised"
                >
                  <span
                    className={`flex size-11 flex-none items-center justify-center rounded-full ${TONES[i % TONES.length] ?? ''}`}
                  >
                    <SectionIcon iconKey={sec.iconKey} className="size-5" />
                  </span>
                  <span className="flex min-w-0 flex-1 flex-col">
                    <span className="font-bold">{sec.name}</span>
                    {sec.description && <span className="text-[13.5px] text-muted">{sec.description}</span>}
                  </span>
                  <ChevronRight aria-hidden="true" className="size-4 flex-none text-muted" />
                </Link>
              </li>
            ))}
          </ul>
        </section>
      )}
      {below && (
        <Card className="flex flex-col gap-3 p-5">
          <h2 className="text-lg font-bold">{below.pluralName}</h2>
          {nodes.filter((n) => n.parentId === ch.id).length === 0 ? (
            <p className="text-muted">Nothing published in this {levelAt(levels, ch.depth)?.name.toLowerCase()} yet.</p>
          ) : (
            <NestedList
              nodes={nodes}
              parentId={ch.id}
              pageDepth={pageDepth}
              linkFor={(n) => `/learn/${categorySlug}/chapters/${ch.id}/subtopics/${n.id}${query}`}
              progress={progress.data}
            />
          )}
        </Card>
      )}
    </LearnShell>
  );
}

/** Soft colours for the section cards, in turn (sections are data, so colours follow their order, not their names). */
const TONES = [
  'bg-primary-soft text-primary-ink',
  'bg-success-soft text-success-ink',
  'bg-warning-soft text-warning-ink',
  'bg-premium-soft text-premium-ink',
  'bg-danger-soft text-danger-ink',
];

/** Items inside a chapter; those on the deepest level open their learning page. */
function NestedList({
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
    <ol className="ml-5 flex list-decimal flex-col gap-2">
      {children.map((n) => (
        <li key={n.id}>
          {n.depth === pageDepth ? (
            <>
              <Link to={linkFor(n)} className="inline-block py-1 font-semibold">
                {n.title}
              </Link>
              <PageDone p={progress?.find((x) => x.nodeId === n.id)} />
            </>
          ) : (
            <span className="font-semibold">{n.title}</span>
          )}
          {n.description && <span className="block text-sm text-muted">{n.description}</span>}
          <NestedList nodes={nodes} parentId={n.id} pageDepth={pageDepth} linkFor={linkFor} progress={progress} />
        </li>
      ))}
    </ol>
  );
}

function PageDone({ p }: { p: NodeProgress | undefined }) {
  if (!p || p.total === 0) return null;
  const all = p.completed === p.total;
  return (
    <span className={`ml-2 inline-flex items-center gap-1 text-sm ${all ? 'text-success-ink' : 'text-muted'}`}>
      {all && <CheckCircle2 aria-hidden="true" className="size-3.5" />}
      {p.completed} of {p.total} done
    </span>
  );
}

/** /learn/saved — the signed-in student's saved pages and topics (Phase 10). */
export function LearnSavedPage() {
  const { state, signIn } = useAuth();
  const signedIn = state.status === 'signedIn';
  const bookmarks = useBookmarks(signedIn);
  const categories = useCategories();
  const queryClient = useQueryClient();
  const remove = useMutation({
    mutationFn: removeBookmark,
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: learningKeys.all }),
  });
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
  const slug = (categoryId: string) => categories.data?.find((c) => c.id === categoryId)?.slug;
  return (
    <Page title="Saved for revision">
      <Breadcrumbs items={[{ label: 'Courses', to: '/learn' }, { label: 'Saved' }]} />
      <h1 className="text-3xl font-extrabold tracking-tight">Saved for revision</h1>
      {!signedIn || bookmarks.isPending || categories.isPending ? (
        <Loading label="Loading what you saved…" />
      ) : bookmarks.isError ? (
        <ErrorState title="We couldn’t load what you saved" onRetry={() => void bookmarks.refetch()} />
      ) : bookmarks.data.length === 0 ? (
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
      ) : (
        <ul className="flex flex-col divide-y divide-border rounded-lg border border-border bg-surface">
          {bookmarks.data.map((b) => {
            const categorySlug = slug(b.categoryId);
            const to = categorySlug
              ? `/learn/${categorySlug}/chapters/${b.chapterId}/subtopics/${b.nodeId}${b.topicId ? `#topic-${b.topicId}` : ''}`
              : null;
            const title = b.topicTitle ?? b.nodeTitle;
            return (
              <li key={b.id} className="flex items-center justify-between gap-3 px-4 py-3">
                <span>
                  {to ? (
                    <Link to={to} className="font-semibold">
                      {title}
                    </Link>
                  ) : (
                    <span className="font-semibold">{title}</span>
                  )}
                  <span className="block text-sm text-muted">
                    {b.chapterTitle}
                    {b.topicTitle && ` › ${b.nodeTitle}`}
                  </span>
                </span>
                <Button
                  size="sm"
                  variant="ghost"
                  aria-label={`Remove ${title}`}
                  loading={remove.isPending && remove.variables === b.id}
                  onClick={() => remove.mutate(b.id)}
                >
                  Remove
                </Button>
              </li>
            );
          })}
        </ul>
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
  return (
    <LearnShell title={data.subtopic.title} categorySlug={categorySlug} chapterId={data.chapter.id} subtopicId={data.subtopic.id}>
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
              { label: category?.name ?? 'Lessons', to: `/learn/${categorySlug}` },
              ...data.path.map((p) => ({
                label: p.title,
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
