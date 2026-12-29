import { useEffect, useRef, useState, type KeyboardEvent, type ReactNode } from 'react';
import { Link, useSearchParams } from 'react-router';
import { ArrowLeft, ArrowRight, ChevronDown, Lock } from 'lucide-react';
import { Alert, Badge, buttonClasses, Skeleton } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { LessonContent } from './LessonContent';
import { PageProgress, PracticePanel, TopicActions } from './ProgressControls';
import { plainTitle } from './courses';
import { SectionIcon } from './SectionIcon';
import {
  updatedSinceRead,
  useSectionLessons,
  type LockReason,
  type Neighbour,
  type PageSection,
  type PageTopic,
  type SubtopicPage,
} from './api';

const LOCK_TEXT: Record<LockReason, { title: string; body: string }> = {
  NO_PLAN: {
    title: 'This chapter is included with a plan',
    body: 'You can see what it covers below. A plan that includes Learning opens every lesson in it.',
  },
  PLAN_EXCLUDES_LEARNING: {
    title: 'Your plan doesn’t include these lessons',
    body: 'You can see what this chapter covers below. A plan that includes Learning for this category opens it.',
  },
  UNAVAILABLE: {
    title: 'We couldn’t check your plan just now',
    body: 'The lessons stay closed until we can. Please try again in a moment.',
  },
};

/**
 * A subtopic's learning page (DESIGN §7): its sections one after another (Scroll), opening and closing (Accordion) or
 * one at a time from tabs (Tabs), as the chapter's layout says. `?section=<key>` opens that section (the Learning menu). A locked page lists titles only; there is never a blurred body.
 */
export function LessonView({
  page,
  breadcrumb,
  linkFor,
  sectionPath,
}: {
  page: SubtopicPage;
  breadcrumb: ReactNode;
  linkFor: (n: Neighbour) => string;
  /** Where a section's lessons come from: the student's endpoint, or the admin preview's. */
  sectionPath: (sectionId: string) => string;
}) {
  const locked = page.access === 'LOCKED';
  const level = page.levels.find((l) => l.depth === page.subtopic.depth);
  const lock = locked ? LOCK_TEXT[page.reason ?? 'NO_PLAN'] : null;
  // a student's own page: progress, saving and practice; the admin preview has none of these
  const student = page.preview ? null : page.subtopic.id;
  const [params, setParams] = useSearchParams();
  const requested = page.sections.find((s) => s.key === params.get('section'));
  const scrollTo = page.display.mode === 'SCROLL' ? requested?.key : undefined;
  useEffect(() => {
    if (scrollTo) document.getElementById(`section-${scrollTo}`)?.scrollIntoView();
  }, [scrollTo]);

  return (
    <div className="flex flex-col gap-6">
      {breadcrumb}
      <header className="flex flex-col gap-2">
        {level && <p className="text-xs font-bold tracking-wider text-muted uppercase">{level.name}</p>}
        <div className="flex flex-wrap items-center gap-3">
          <h1 className="text-3xl font-extrabold tracking-tight">{plainTitle(page.subtopic.title)}</h1>
          {page.chapter.free && <Badge tone="free">Free</Badge>}
          {locked && (
            <Badge tone="premium">
              <Lock aria-hidden="true" className="size-3.5" /> {page.reason === 'UNAVAILABLE' ? 'Locked' : 'Plan required'}
            </Badge>
          )}
        </div>
        {page.subtopic.description && <p className="text-muted">{page.subtopic.description}</p>}
        {!page.preview && <PageProgress page={page} />}
      </header>
      {lock && (
        <Alert tone={page.reason === 'UNAVAILABLE' ? 'warning' : 'premium'} title={lock.title}>
          <p>{lock.body}</p>
          {page.reason !== 'UNAVAILABLE' && (
            <p className="mt-2">
              <Link to="/plans" className={buttonClasses('primary', 'sm')}>
                View eligible plans
              </Link>
            </p>
          )}
        </Alert>
      )}
      {page.sections.length === 0 ? (
        <p className="text-muted">Nothing to show here yet.</p>
      ) : page.display.mode === 'TABS' ? (
        <TabsLayout
          sections={page.sections}
          selected={requested?.id ?? page.display.defaultExpandedSectionId}
          onSelect={(s) => {
            const next = new URLSearchParams(params);
            next.set('section', s.key);
            setParams(next, { replace: true, preventScrollReset: true });
          }}
          locked={locked}
          sectionPath={sectionPath}
          student={student}
        />
      ) : page.display.mode === 'ACCORDION' ? (
        <AccordionLayout
          sections={page.sections}
          singleOpen={page.display.accordionSingleOpen}
          openFirst={requested?.id ?? page.display.defaultExpandedSectionId}
          locked={locked}
          sectionPath={sectionPath}
          student={student}
        />
      ) : (
        <ScrollLayout sections={page.sections} locked={locked} sectionPath={sectionPath} student={student} />
      )}
      {!page.preview && <PracticePanel nodeId={page.subtopic.id} />}
      {(page.previous || page.next) && (
        <nav
          aria-label={`Other ${level?.pluralName.toLowerCase() ?? 'pages'}`}
          className="flex flex-wrap justify-between gap-3 border-t border-border pt-5"
        >
          {page.previous ? (
            <Link to={linkFor(page.previous)} className="flex items-center gap-2 font-semibold no-underline">
              <ArrowLeft aria-hidden="true" className="size-4" />
              <span>
                <span className="block text-xs font-normal text-muted">Previous</span>
                {plainTitle(page.previous.title)}
              </span>
            </Link>
          ) : (
            <span />
          )}
          {page.next && (
            <Link to={linkFor(page.next)} className="flex items-center gap-2 text-right font-semibold no-underline">
              <span>
                <span className="block text-xs font-normal text-muted">Next</span>
                {plainTitle(page.next.title)}
              </span>
              <ArrowRight aria-hidden="true" className="size-4" />
            </Link>
          )}
        </nav>
      )}
    </div>
  );
}

/** A section's topics: titles only when locked; otherwise each topic's lesson, fetched with the section. */
function Topics({
  section,
  locked,
  sectionPath,
  student,
}: {
  section: PageSection;
  locked: boolean;
  sectionPath: (id: string) => string;
  /** The subtopic's id on a student's page; null in the admin preview. */
  student: string | null;
}) {
  const topics = section.topics;
  const lessons = useSectionLessons(sectionPath(section.id), !locked && topics.length > 0);
  if (topics.length === 0) return <p className="text-muted">This resource is not yet available.</p>;
  if (locked) return <TopicTitles topics={topics} />;
  if (lessons.isPending) return <Skeleton className="h-32 w-full" />;
  if (lessons.isError) {
    return (
      <Alert tone="warning" title="These lessons didn’t load">
        <p>{lessons.error instanceof ApiError ? lessons.error.message : 'Please try again in a moment.'}</p>
        <p className="mt-2">
          <button type="button" className={buttonClasses('secondary', 'sm')} onClick={() => void lessons.refetch()}>
            Try again
          </button>
        </p>
      </Alert>
    );
  }
  const { preview, media } = lessons.data;
  return (
    <div className="flex flex-col gap-6">
      {lessons.data.topics.map((t) => (
        <article key={t.id} aria-labelledby={`topic-${t.id}`} className="flex flex-col gap-2">
          <h3 id={`topic-${t.id}`} className="flex flex-wrap items-center gap-2 text-lg font-bold">
            {t.title}
            {preview && t.lesson && t.lesson.status !== 'PUBLISHED' && (
              <Badge tone="warning">
                {t.lesson.status === 'DRAFT' ? 'Draft' : t.lesson.status === 'IN_REVIEW' ? 'In review' : 'Approved'} · not
                published
              </Badge>
            )}
            {student && updatedSinceRead(t) && <Badge tone="primary">Updated since you read it</Badge>}
            {student && t.completedVersion !== null && !updatedSinceRead(t) && (
              <Badge tone="free">
                <span className="sr-only">Topic </span>Done
              </Badge>
            )}
          </h3>
          {t.description && <p className="text-[15px] text-ink-2">{t.description}</p>}
          {t.lesson ? (
            <>
              <LessonContent body={t.lesson.body} media={media} label={t.title} />
              {student && <TopicActions nodeId={student} topic={t} />}
            </>
          ) : (
            <p className="text-[13px] text-muted">The lesson for this topic is being written.</p>
          )}
        </article>
      ))}
    </div>
  );
}

function TopicTitles({ topics }: { topics: PageTopic[] }) {
  return (
    <ul className="flex flex-col gap-3">
      {topics.map((t) => (
        <li key={t.id} className="rounded-md border border-border bg-surface px-4 py-3">
          <h3 className="flex items-center gap-2 font-semibold">
            <Lock aria-hidden="true" className="size-4 text-muted" />
            <span className="sr-only">Locked:</span> {t.title}
          </h3>
        </li>
      ))}
    </ul>
  );
}

/** Sections one after another, with a section index: sticky beside the page on wide screens, chips on narrow ones. */
function ScrollLayout({
  sections,
  locked,
  sectionPath,
  student,
}: {
  sections: PageSection[];
  locked: boolean;
  sectionPath: (id: string) => string;
  student: string | null;
}) {
  const anchor = (s: PageSection) => `section-${s.key}`;
  return (
    <div className="flex flex-col gap-6 lg:grid lg:grid-cols-[200px_1fr] lg:gap-10">
      <nav aria-label="Jump to a section" className="-mx-4 overflow-x-auto px-4 lg:hidden">
        <ul className="flex gap-2 pb-1">
          {sections.map((s) => (
            <li key={s.id} className="flex-none">
              <a
                href={`#${anchor(s)}`}
                className="flex items-center gap-1.5 rounded-full border border-border bg-surface px-3 py-1.5 text-sm font-semibold no-underline"
              >
                <SectionIcon iconKey={s.iconKey} className="size-3.5 text-primary" />
                {s.name}
              </a>
            </li>
          ))}
        </ul>
      </nav>
      <nav aria-label="Sections" className="hidden lg:block">
        <ol className="sticky top-24 flex flex-col gap-1 border-l border-border">
          {sections.map((s) => (
            <li key={s.id}>
              <a
                href={`#${anchor(s)}`}
                className="-ml-px block border-l-2 border-transparent px-3 py-1 text-sm no-underline hover:border-primary"
              >
                {s.name}
              </a>
            </li>
          ))}
        </ol>
      </nav>
      <div className="flex flex-col divide-y divide-border">
        {sections.map((s) => (
          <section
            key={s.id}
            id={anchor(s)}
            aria-labelledby={`${anchor(s)}-title`}
            className="flex scroll-mt-24 flex-col gap-3 py-6 first:pt-0"
          >
            <h2 id={`${anchor(s)}-title`} className="flex items-center gap-2 text-xl font-bold">
              <SectionIcon iconKey={s.iconKey} className="size-5 text-primary" />
              {s.name}
            </h2>
            <Topics section={s} locked={locked} sectionPath={sectionPath} student={student} />
          </section>
        ))}
      </div>
    </div>
  );
}

/**
 * Sections that open and close. Each heading is a button (Enter or Space toggles); Up, Down, Home and End move
 * between headings. One or several sections may be open, as the chapter says; the chosen one starts open.
 */
function AccordionLayout({
  sections,
  singleOpen,
  openFirst,
  locked,
  sectionPath,
  student,
}: {
  sections: PageSection[];
  singleOpen: boolean;
  openFirst: string | null;
  locked: boolean;
  sectionPath: (id: string) => string;
  student: string | null;
}) {
  const first = openFirst && sections.some((s) => s.id === openFirst) ? openFirst : sections[0]?.id;
  const [open, setOpen] = useState<string[]>(first ? [first] : []);
  const headers = useRef<(HTMLButtonElement | null)[]>([]);
  const toggle = (id: string) =>
    setOpen((current) => (current.includes(id) ? current.filter((x) => x !== id) : singleOpen ? [id] : [...current, id]));
  const onKey = (e: KeyboardEvent<HTMLButtonElement>, i: number) => {
    const last = sections.length - 1;
    const target =
      e.key === 'ArrowDown'
        ? i === last
          ? 0
          : i + 1
        : e.key === 'ArrowUp'
          ? i === 0
            ? last
            : i - 1
          : e.key === 'Home'
            ? 0
            : e.key === 'End'
              ? last
              : null;
    if (target === null) return;
    e.preventDefault();
    headers.current[target]?.focus();
  };

  return (
    <div className="flex flex-col divide-y divide-border rounded-lg border border-border bg-surface">
      {sections.map((s, i) => {
        const expanded = open.includes(s.id);
        return (
          <div key={s.id}>
            <h2>
              <button
                ref={(el) => {
                  headers.current[i] = el;
                }}
                type="button"
                id={`accordion-${s.key}`}
                aria-expanded={expanded}
                aria-controls={`accordion-${s.key}-panel`}
                onClick={() => toggle(s.id)}
                onKeyDown={(e) => onKey(e, i)}
                className="flex w-full items-center justify-between gap-3 px-5 py-4 text-left text-lg font-bold focus-visible:outline-2 focus-visible:outline-offset-[-2px]"
              >
                <span className="flex items-center gap-2">
                  <SectionIcon iconKey={s.iconKey} className="size-5 text-primary" />
                  {s.name}
                  <span className="text-sm font-normal text-muted">
                    {s.topics.length} {s.topics.length === 1 ? 'topic' : 'topics'}
                  </span>
                </span>
                <ChevronDown
                  aria-hidden="true"
                  className={`size-5 text-muted motion-safe:transition-transform ${expanded ? 'rotate-180' : ''}`}
                />
              </button>
            </h2>
            <div
              id={`accordion-${s.key}-panel`}
              role="region"
              aria-labelledby={`accordion-${s.key}`}
              hidden={!expanded}
              className="px-5 pb-5"
            >
              {expanded && <Topics section={s} locked={locked} sectionPath={sectionPath} student={student} />}
            </div>
          </div>
        );
      })}
    </div>
  );
}

/**
 * One section at a time, chosen from a row of tabs (owner request, 7 Dec 2026). Left, Right, Home and End move between
 * tabs and show that section; only the shown section's lessons are fetched. The chosen tab is kept in the address.
 */
function TabsLayout({
  sections,
  selected,
  onSelect,
  locked,
  sectionPath,
  student,
}: {
  sections: PageSection[];
  /** The section to show; null or unknown = the first. */
  selected: string | null;
  onSelect: (s: PageSection) => void;
  locked: boolean;
  sectionPath: (id: string) => string;
  student: string | null;
}) {
  const current = sections.find((s) => s.id === selected) ?? sections[0];
  const tabs = useRef<(HTMLButtonElement | null)[]>([]);
  if (!current) return null;
  const onKey = (e: KeyboardEvent<HTMLButtonElement>, i: number) => {
    const last = sections.length - 1;
    const target =
      e.key === 'ArrowRight'
        ? i === last
          ? 0
          : i + 1
        : e.key === 'ArrowLeft'
          ? i === 0
            ? last
            : i - 1
          : e.key === 'Home'
            ? 0
            : e.key === 'End'
              ? last
              : null;
    if (target === null) return;
    e.preventDefault();
    const s = sections[target];
    if (!s) return;
    onSelect(s);
    tabs.current[target]?.focus();
  };

  return (
    <div className="flex flex-col gap-5">
      {/* Phones: one row that scrolls sideways. Wider screens: every tab visible, wrapping onto a second line. */}
      <div className="-mx-4 overflow-x-auto px-4 sm:mx-0 sm:overflow-visible sm:px-0">
        <div
          role="tablist"
          aria-label="Sections"
          className="flex min-w-max gap-x-1 border-b border-border sm:min-w-0 sm:flex-wrap"
        >
          {sections.map((s, i) => {
            const active = s.id === current.id;
            return (
              <button
                key={s.id}
                ref={(el) => {
                  tabs.current[i] = el;
                }}
                type="button"
                role="tab"
                id={`tab-${s.key}`}
                aria-selected={active}
                aria-controls={`tab-${s.key}-panel`}
                tabIndex={active ? 0 : -1}
                onClick={() => onSelect(s)}
                onKeyDown={(e) => onKey(e, i)}
                className={`-mb-px flex items-center gap-1.5 border-b-2 px-3 py-2.5 text-sm font-semibold whitespace-nowrap focus-visible:outline-2 focus-visible:outline-offset-[-2px] ${
                  active ? 'border-primary text-primary' : 'border-transparent text-ink-2 hover:text-ink'
                }`}
              >
                <SectionIcon iconKey={s.iconKey} className="size-4" />
                {s.name}
              </button>
            );
          })}
        </div>
      </div>
      <section
        id={`tab-${current.key}-panel`}
        role="tabpanel"
        aria-labelledby={`tab-${current.key}`}
        className="flex flex-col gap-3"
      >
        <h2 className="sr-only">{current.name}</h2>
        <Topics key={current.id} section={current} locked={locked} sectionPath={sectionPath} student={student} />
      </section>
    </div>
  );
}
