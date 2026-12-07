import { useEffect, useId, useRef, useState } from 'react';
import { Link, useLocation } from 'react-router';
import { Bookmark, BookOpen, ChevronDown } from 'lucide-react';
import { useAuth } from '@/lib/auth/AuthContext';
import { useCategories } from '@/features/exams/api';
import { useLearningCategories } from '@/features/learning/api';
import { SectionIcon } from '@/features/learning/SectionIcon';

/**
 * The navbar's Learning menu (owner request, 7 Dec 2026): all lessons, saved lessons, and each section of every category
 * with lessons (Learn, Memory Booster, Don't Confuse, …) as its own entry. Sections come from the server, so a category's
 * own sections, names and order show as they are set in Admin → Learning.
 *
 * The panel is placed against the window (fixed), because on phones the nav row scrolls sideways and would clip it.
 */
export function LearningMenu({ className }: { className: (state: { isActive: boolean }) => string }) {
  const location = useLocation();
  const signedIn = useAuth().state.status === 'signedIn';
  const learning = useLearningCategories();
  const categories = useCategories();
  const [openOn, setOpenOn] = useState<string | null>(null);
  const open = openOn === location.pathname;
  const [place, setPlace] = useState<{ top: number; left: number }>({ top: 0, left: 0 });
  const button = useRef<HTMLButtonElement>(null);
  const panel = useRef<HTMLDivElement>(null);
  const panelId = useId();

  useEffect(() => {
    if (!open) return;
    const close = () => setOpenOn(null);
    const onKey = (e: KeyboardEvent) => {
      if (e.key !== 'Escape') return;
      close();
      button.current?.focus();
    };
    const onClick = (e: MouseEvent) => {
      const t = e.target as Node;
      if (!panel.current?.contains(t) && !button.current?.contains(t)) close();
    };
    document.addEventListener('keydown', onKey);
    document.addEventListener('mousedown', onClick);
    window.addEventListener('resize', close);
    window.addEventListener('scroll', close, true);
    return () => {
      document.removeEventListener('keydown', onKey);
      document.removeEventListener('mousedown', onClick);
      window.removeEventListener('resize', close);
      window.removeEventListener('scroll', close, true);
    };
  }, [open]);

  const toggle = () => {
    if (open) {
      setOpenOn(null);
      return;
    }
    const r = button.current?.getBoundingClientRect();
    if (r) setPlace({ top: r.bottom + 6, left: Math.max(8, Math.min(r.left, window.innerWidth - 296)) });
    setOpenOn(location.pathname);
  };

  const groups = (learning.data ?? [])
    .map((l) => ({ ...l, category: categories.data?.find((c) => c.id === l.categoryId) }))
    .filter((g) => g.category !== undefined && g.sections.length > 0);
  const item =
    'flex min-h-10 items-center gap-2.5 rounded-sm px-3 py-2 text-[14.5px] font-medium text-ink no-underline hover:bg-surface-2 hover:text-ink';

  return (
    <>
      <button
        ref={button}
        type="button"
        aria-expanded={open}
        aria-controls={panelId}
        onClick={toggle}
        className={`${className({ isActive: location.pathname.startsWith('/learn') })} inline-flex items-center gap-1`}
      >
        Learning
        <ChevronDown aria-hidden="true" className={`size-4 motion-safe:transition-transform ${open ? 'rotate-180' : ''}`} />
      </button>
      {open && (
        <div
          ref={panel}
          id={panelId}
          style={{ top: place.top, left: place.left }}
          className="fixed z-50 max-h-[70dvh] w-72 overflow-y-auto rounded-md border border-border bg-surface p-1.5 shadow-raised"
        >
          <nav aria-label="Learning">
            <ul className="flex flex-col">
              <li>
                <Link to="/learn" className={item}>
                  <BookOpen aria-hidden="true" className="size-4 text-primary" /> All lessons
                </Link>
              </li>
              {signedIn && (
                <li>
                  <Link to="/learn/saved" className={item}>
                    <Bookmark aria-hidden="true" className="size-4 text-primary" /> Saved lessons
                  </Link>
                </li>
              )}
            </ul>
            {learning.isError && (
              <p className="px-3 py-2 text-[13px] text-muted">The sections couldn’t load. Try again in a moment.</p>
            )}
            {groups.map((g) => (
              <div key={g.categoryId} className="mt-1 border-t border-border pt-1">
                <p className="px-3 pt-1.5 pb-1 text-xs font-bold tracking-wider text-muted uppercase">{g.category?.name}</p>
                <ul className="flex flex-col">
                  {g.sections.map((s) => (
                    <li key={s.id}>
                      <Link to={`/learn/${g.category?.slug ?? ''}/sections/${s.key}`} className={item}>
                        <SectionIcon iconKey={s.iconKey} className="size-4 text-primary" />
                        {s.name}
                      </Link>
                    </li>
                  ))}
                </ul>
              </div>
            ))}
          </nav>
        </div>
      )}
    </>
  );
}
