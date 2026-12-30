import { useState, type ReactNode } from 'react';
import { Link, useSearchParams } from 'react-router';
import { Bookmark, BookOpen, ChevronDown, LayoutGrid, Lock } from 'lucide-react';
import { useAuth } from '@/lib/auth/AuthContext';
import { useCategories } from '@/features/exams/api';
import { firstNumbers, plainTitle, unnumbered } from './courses';
import { useCategoryAccess, useChapterProgress, useLearningChapter, useLearningTree, type PublicNode } from './api';

/**
 * The Learning area's page frame (owner design, 7 Dec 2026): a course sidebar beside the page. The sidebar holds the
 * category, its overview, every chapter (grouped under its subject) with the open chapter's subtopics, saved lessons
 * and the chapter's progress. On phones it folds into a "Chapters" button above the page.
 */
export function LearnShell({
  title,
  categorySlug,
  chapterId,
  subtopicId,
  children,
}: {
  title: string;
  categorySlug: string;
  chapterId?: string | undefined;
  subtopicId?: string | undefined;
  children: ReactNode;
}) {
  const [open, setOpen] = useState(false);
  return (
    <div className="mx-auto w-full max-w-page px-4 py-8 sm:px-8 lg:grid lg:grid-cols-[260px_minmax(0,1fr)] lg:gap-10 lg:py-10">
      <title>{`${title} · Edubito`}</title>
      <aside aria-label="Course" className="mb-6 lg:mb-0">
        <button
          type="button"
          aria-expanded={open}
          aria-controls="learn-sidebar"
          onClick={() => setOpen((o) => !o)}
          className="flex w-full items-center justify-between rounded-lg border border-border bg-surface px-4 py-3 text-[15px] font-semibold lg:hidden"
        >
          <span className="flex items-center gap-2">
            <BookOpen aria-hidden="true" className="size-4 text-primary" /> Chapters and lessons
          </span>
          <ChevronDown
            aria-hidden="true"
            className={`size-4 text-muted motion-safe:transition-transform ${open ? 'rotate-180' : ''}`}
          />
        </button>
        <div id="learn-sidebar" className={`${open ? 'mt-3 block' : 'hidden'} lg:sticky lg:top-6 lg:mt-0 lg:block`}>
          <Sidebar categorySlug={categorySlug} chapterId={chapterId} subtopicId={subtopicId} />
        </div>
      </aside>
      <div className="flex min-w-0 flex-col gap-6">{children}</div>
    </div>
  );
}

function Sidebar({
  categorySlug,
  chapterId,
  subtopicId,
}: {
  categorySlug: string;
  chapterId?: string | undefined;
  subtopicId?: string | undefined;
}) {
  const signedIn = useAuth().state.status === 'signedIn';
  const [params] = useSearchParams();
  const section = params.get('section');
  const query = section ? `?section=${encodeURIComponent(section)}` : '';
  const categories = useCategories();
  const category = categories.data?.find((c) => c.slug === categorySlug);
  const tree = useLearningTree(category?.id);
  const chapter = useLearningChapter(chapterId ?? '', chapterId !== undefined);
  const access = useCategoryAccess(category?.id, signedIn);
  const progress = useChapterProgress(chapterId ?? '', signedIn && chapterId !== undefined && chapter.isSuccess);

  const levels = tree.data?.levels ?? [];
  const chapterDepth = levels.find((l) => l.chapter)?.depth ?? 0;
  const pageDepth = levels.find((l) => l.sections)?.depth ?? -1;
  const nodes = tree.data?.nodes ?? [];
  const chapters = nodes.filter((n) => n.depth === chapterDepth);
  // chapters grouped under the item just above them (a subject), in reading order
  const groups: { parent: PublicNode | undefined; chapters: PublicNode[] }[] = [];
  for (const c of chapters) {
    const last = groups.at(-1);
    if (last && (last.parent?.id ?? null) === c.parentId) last.chapters.push(c);
    else groups.push({ parent: nodes.find((n) => n.id === c.parentId), chapters: [c] });
  }
  const numbers = tree.data ? firstNumbers(tree.data) : new Map<string | null, number>();
  // two divided subjects both have an "AS Level", so a part says whose it is
  const partDepth = levels.find((l) => l.part)?.depth;
  const groupName = (n: PublicNode) => {
    const subject = n.depth === partDepth ? nodes.find((x) => x.id === n.parentId) : undefined;
    return subject ? `${plainTitle(subject.title)}: ${plainTitle(n.title)}` : plainTitle(n.title);
  };
  const pages = chapter.data?.nodes.filter((n) => n.depth === pageDepth) ?? [];
  const done = (progress.data ?? []).reduce((sum, p) => sum + p.completed, 0);
  const total = (progress.data ?? []).reduce((sum, p) => sum + p.total, 0);
  const percent = total === 0 ? 0 : Math.round((done / total) * 100);
  const paidOpen = access.data?.paidChapters === true;
  const item = (active: boolean) =>
    `flex min-h-9 items-center gap-2.5 rounded-md px-3 py-1.5 text-[14.5px] no-underline ${
      active ? 'bg-primary-soft font-semibold text-primary-ink' : 'text-ink-2 hover:bg-surface-2 hover:text-ink'
    }`;

  return (
    <div className="flex flex-col gap-4">
      <Link
        to={`/learn/${categorySlug}`}
        className="flex items-center gap-3 rounded-lg bg-primary hover:bg-primary-hover hover:text-white px-4 py-3.5 text-white no-underline"
      >
        <BookOpen aria-hidden="true" className="size-6 flex-none" />
        <span className="flex min-w-0 flex-col">
          <span className="truncate font-bold">{category?.name ?? 'Lessons'}</span>
          <span className="text-[13px] text-white/80">Lessons</span>
        </span>
      </Link>
      <nav aria-label="Chapters and lessons" className="flex flex-col gap-1">
        <Link to={`/learn/${categorySlug}`} aria-current={chapterId ? undefined : 'page'} className={item(!chapterId)}>
          <LayoutGrid aria-hidden="true" className="size-4" /> Overview
        </Link>
        {groups.map((g) => (
          <div key={g.parent?.id ?? 'top'} className="mt-2 flex flex-col gap-0.5">
            {g.parent && <p className="px-3 pb-1 text-xs font-bold tracking-wider text-muted uppercase">{groupName(g.parent)}</p>}
            <ol className="flex flex-col gap-0.5">
              {g.chapters.map((c, i) => {
                const current = c.id === chapterId;
                return (
                  <li key={c.id}>
                    <Link
                      to={`/learn/${categorySlug}/chapters/${c.id}${query}`}
                      aria-current={current && !subtopicId ? 'page' : undefined}
                      className={item(current)}
                    >
                      <span className="w-5 flex-none text-right text-[13px] tabular-nums text-muted">{(numbers.get(c.parentId) ?? 1) + i}</span>
                      <span className="min-w-0 flex-1">{unnumbered(plainTitle(c.title))}</span>
                      {!c.free && !paidOpen && <Lock aria-label="Plan required" className="size-3.5 flex-none text-muted" />}
                    </Link>
                    {current && pages.length > 0 && (
                      <ol className="mt-0.5 mb-1 ml-8 flex flex-col gap-0.5 border-l border-border pl-2">
                        {pages.map((p) => (
                          <li key={p.id}>
                            <Link
                              to={`/learn/${categorySlug}/chapters/${c.id}/subtopics/${p.id}${query}`}
                              aria-current={p.id === subtopicId ? 'page' : undefined}
                              className={`block rounded-md px-2.5 py-1.5 text-[13.5px] no-underline ${
                                p.id === subtopicId
                                  ? 'bg-primary-soft font-semibold text-primary-ink'
                                  : 'text-ink-2 hover:bg-surface-2 hover:text-ink'
                              }`}
                            >
                              {plainTitle(p.title)}
                            </Link>
                          </li>
                        ))}
                      </ol>
                    )}
                  </li>
                );
              })}
            </ol>
          </div>
        ))}
        {signedIn && (
          <Link to="/learn/saved" className={`${item(false)} mt-2`}>
            <Bookmark aria-hidden="true" className="size-4" /> Saved for revision
          </Link>
        )}
      </nav>
      {chapterId && signedIn && total > 0 && (
        <div className="rounded-lg border border-border bg-surface p-4">
          <p className="flex items-baseline justify-between text-sm font-semibold">
            <span>Chapter progress</span>
            <span className="tabular-nums">{percent}%</span>
          </p>
          <div
            role="progressbar"
            aria-label="Chapter progress"
            aria-valuemin={0}
            aria-valuemax={100}
            aria-valuenow={percent}
            className="mt-2 h-2 overflow-hidden rounded-full bg-surface-2"
          >
            <div className="h-full rounded-full bg-success" style={{ width: `${percent}%` }} />
          </div>
          <p className="mt-1.5 text-[13px] text-muted">
            {done} of {total} published lessons completed
          </p>
        </div>
      )}
    </div>
  );
}
