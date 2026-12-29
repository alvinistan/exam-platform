import { useEffect, useRef } from 'react';
import { Link, Navigate, useLocation } from 'react-router';
import { BookOpenCheck, ChevronDown, Sparkles, Timer } from 'lucide-react';
import { Card, Skeleton, buttonClasses } from '@/components/ui';
import { useExamAccess } from '@/features/access/api';
import { useAppearance } from '@/features/appearance/api';
import { usePlansOnSale } from '@/features/availability/useAvailability';
import { ExamCard } from '@/features/exams/ExamCard';
import { MODES, modeLabels, useCategories, useExams, type Mode } from '@/features/exams/api';
import { CourseCard } from '@/features/learning/CourseCard';
import { useLearningCategories } from '@/features/learning/api';
import { exploreLabel, useCourses, type Course } from '@/features/learning/courses';
import { useAuth } from '@/lib/auth/AuthContext';
import { cn } from '@/lib/cn';

const modes: Record<Mode, { icon: typeof Timer; text: string }> = {
  PRACTICE: {
    icon: BookOpenCheck,
    text: 'Choose topics and a number of questions or minutes, and see the answer and explanation after each question.',
  },
  MOCK: { icon: Timer, text: 'Answer a timed set of questions, then review every answer once you submit.' },
  USER_FRIENDLY: {
    icon: Sparkles,
    text: 'Pick how many questions or how much time you have; the next question is chosen from how you answered the last one.',
  },
};

/** Signed-in students start at their dashboard; everyone else sees the public home page. */
export function HomePage() {
  const { state } = useAuth();
  if (state.status === 'signedIn') return <Navigate to="/dashboard" replace />;
  return <PublicHome />;
}

/** The public page describes only what is published: courses, practice questions, or both. */
function PublicHome() {
  const { courses, isPending } = useCourses();
  const exams = useExams({ size: 10 });
  const pending = isPending || exams.isPending;
  // when Learning isn't answering, the exams don't wait for its retries
  const learningFailing = useLearningCategories().failureCount > 0;
  const ready = !pending || (learningFailing && !exams.isPending);
  const hasCourses = courses.length > 0;
  const offered = MODES.filter((m) => exams.data?.items.some((e) => e.modes.includes(m)));
  const hasExams = (exams.data?.items.length ?? 0) > 0;
  const only = courses.length === 1 ? courses[0] : undefined;
  const centered = useAppearance().homeLayout === 'CENTERED';
  return (
    <>
      <section className="border-b border-border bg-surface">
        <div
          className={cn(
            'mx-auto grid max-w-page items-center gap-8 px-4 py-10 sm:px-8 sm:py-16',
            centered ? 'justify-items-center text-center' : 'lg:grid-cols-[55fr_45fr] lg:gap-12',
          )}
        >
          <div className={cn('flex flex-col gap-4', centered && 'max-w-3xl items-center')}>
            <p className="font-semibold text-primary">Understand more. Remember better.</p>
            <h1 className="text-[36px] leading-[1.1] font-extrabold tracking-tight text-balance sm:text-[52px]">
              Learn the concepts. Build your exam confidence.
            </h1>
            {pending ? (
              <Skeleton className="h-24 w-full max-w-md" />
            ) : (
              <HeroNext courses={courses} hasExams={hasExams} centered={centered} />
            )}
          </div>
          {pending && <Skeleton className="h-60 w-full rounded-lg" />}
          {!pending && only && (
            <div className={cn('w-full max-w-xl text-left', !centered && 'lg:max-w-none')}>
              <CourseCard course={only} />
            </div>
          )}
        </div>
      </section>
      {/* everything under the first screen arrives together, so nothing jumps while the parts load */}
      {ready && courses.length > 1 && (
        <section aria-labelledby="courses-heading" className="mx-auto max-w-page px-4 pt-14 sm:px-8">
          <h2 id="courses-heading" className="text-[26px] font-bold sm:text-[32px]">
            Available courses
          </h2>
          <ul className="mt-6 grid gap-5 sm:grid-cols-2 lg:grid-cols-3">
            {courses.slice(0, 6).map((c) => (
              <li key={c.id}>
                <CourseCard course={c} headingLevel="h3" />
              </li>
            ))}
          </ul>
        </section>
      )}
      {/* mounted at once, so its request doesn't wait for the others */}
      <div hidden={!ready}>
        <FeaturedExams />
      </div>
      {!pending && (hasCourses || hasExams) && <HowItWorks learn={hasCourses} practise={hasExams} />}
      {ready && offered.length > 0 && (
        <section aria-labelledby="modes-heading" className="mx-auto max-w-page px-4 pt-14 sm:px-8">
          <h2 id="modes-heading" className="text-[26px] font-bold sm:text-[32px]">
            Choose how to practise
          </h2>
          <ul className="mt-6 grid gap-5 md:grid-cols-3">
            {offered.map((mode) => {
              const { icon: Icon, text } = modes[mode];
              return (
                <li key={mode}>
                  <Card className="flex h-full flex-col gap-3 p-6">
                    <Icon aria-hidden="true" className="size-6 text-primary" />
                    <h3 className="text-lg font-bold">{modeLabels[mode]}</h3>
                    <p className="text-muted">{text}</p>
                  </Card>
                </li>
              );
            })}
          </ul>
        </section>
      )}
      {ready && <Questions learn={hasCourses} />}
    </>
  );
}

function HeroNext({ courses, hasExams, centered }: { courses: Course[]; hasExams: boolean; centered: boolean }) {
  const first = courses[0];
  if (!first && !hasExams) return <p className="text-lg text-muted">Courses and practice questions are not available yet.</p>;
  return (
    <>
      <p className="max-w-xl text-lg text-muted">
        {first && hasExams
          ? 'Study clear explanations, strengthen your recall and practise exam-style questions in one place.'
          : first
            ? 'Study your course chapter by chapter, at your own pace.'
            : 'Practise exam-style questions and see which topics to revisit.'}
      </p>
      <div className={cn('flex flex-wrap gap-3', centered && 'justify-center')}>
        {first && (
          <Link
            to={courses.length === 1 ? first.to : '/learn'}
            className={buttonClasses('primary', 'lg', 'text-center whitespace-normal')}
          >
            {/* a long name is already on the card beside the button */}
            {exploreLabel(courses)}
          </Link>
        )}
        {hasExams && (
          <Link to="/exams" className={buttonClasses(first ? 'secondary' : 'primary', 'lg')}>
            Practise questions
          </Link>
        )}
      </div>
    </>
  );
}

/** The learning cycle, limited to the steps that lead somewhere now. The header links here (/#how-it-works). */
function HowItWorks({ learn, practise }: { learn: boolean; practise: boolean }) {
  const { hash, key } = useLocation();
  const section = useRef<HTMLElement>(null);
  useEffect(() => {
    if (hash !== '#how-it-works') return;
    section.current?.scrollIntoView();
    section.current?.focus({ preventScroll: true });
  }, [hash, key]);
  const steps = [
    ...(learn
      ? [
          ['Understand', 'Open a chapter, choose a topic and read its lessons.'],
          ['Remember', 'Save lessons for revision and come back to them whenever you need.'],
        ]
      : []),
    ...(practise
      ? [
          ['Practise', 'Answer questions on the topics you choose and read why each answer is right.'],
          ['Improve', 'See your accuracy by topic and which ones to revisit.'],
        ]
      : []),
  ];
  return (
    <section
      ref={section}
      id="how-it-works"
      tabIndex={-1}
      aria-labelledby="how-heading"
      className="mx-auto w-full max-w-page px-4 pt-14 focus:shadow-none sm:px-8"
    >
      <h2 id="how-heading" className="text-[26px] font-bold sm:text-[32px]">
        How it works
      </h2>
      <ol className="mt-6 grid gap-x-8 gap-y-5 sm:grid-cols-2 lg:grid-flow-col lg:auto-cols-fr lg:grid-cols-none">
        {steps.map(([title, text], i) => (
          <li key={title} className="flex gap-3 border-t-2 border-primary pt-4">
            <span aria-hidden="true" className="text-lg font-extrabold text-primary tabular-nums">
              {i + 1}
            </span>
            <span>
              <span className="block text-lg font-bold">{title}</span>
              <span className="text-muted">{text}</span>
            </span>
          </li>
        ))}
      </ol>
    </section>
  );
}

function Questions({ learn }: { learn: boolean }) {
  const plansOnSale = usePlansOnSale();
  const items = [
    ...(learn
      ? [
          ['Do I need an account?', 'You can look through courses and their chapters without one. Reading lessons needs a free account, made with Google.'],
          ['Which chapters are free?', 'Chapters marked Free are open to every signed-in student. The others need a plan that includes their lessons.'],
        ]
      : []),
    plansOnSale
      ? ['Does a plan renew by itself?', 'No. You make one payment for the access period you choose, and nothing renews automatically.']
      : ['Can I buy a plan?', 'Paid plans are not yet available.'],
    ['Can I delete my account?', 'Yes, at any time, from Account settings.'],
  ];
  return (
    <section aria-labelledby="faq-heading" className="mx-auto max-w-page px-4 py-14 sm:px-8">
      <h2 id="faq-heading" className="text-[26px] font-bold sm:text-[32px]">
        Common questions
      </h2>
      <div className="mt-5 max-w-3xl divide-y divide-border border-y border-border">
        {items.map(([question, answer]) => (
          <details key={question} className="group">
            <summary className="flex min-h-14 cursor-pointer list-none items-center justify-between gap-4 py-3 text-[17px] font-semibold [&::-webkit-details-marker]:hidden">
              {question}
              <ChevronDown
                aria-hidden="true"
                className="size-5 flex-none text-muted group-open:rotate-180 motion-safe:transition-transform"
              />
            </summary>
            <p className="pb-4 text-muted">{answer}</p>
          </details>
        ))}
      </div>
    </section>
  );
}

/**
 * Featured exams and categories come from the catalogue API (FR-CAT-14), never from hard-coded cards. When nothing
 * is published yet the section simply isn't shown.
 */
function FeaturedExams() {
  const featured = useExams({ featured: true, size: 10 });
  const categories = useCategories();
  const exams = featured.data?.items.slice(0, 6) ?? [];
  const access = useExamAccess(exams.map((e) => e.id));
  const activeCategories = categories.data?.filter((c) => (c.examCount ?? 0) > 0) ?? [];
  const categoryName = (id: string) => categories.data?.find((c) => c.id === id)?.name;

  if (featured.isPending) {
    return (
      <div aria-busy="true" className="mx-auto grid max-w-page gap-5 px-4 pt-14 sm:px-8 [grid-template-columns:repeat(auto-fill,minmax(min(280px,100%),1fr))]">
        <p role="status" className="sr-only">
          Loading featured exams…
        </p>
        {Array.from({ length: 3 }, (_, i) => (
          <Skeleton key={i} className="h-56 w-full rounded-lg" />
        ))}
      </div>
    );
  }
  if (exams.length === 0 && activeCategories.length === 0) return null;

  return (
    <div className="mx-auto flex max-w-page flex-col gap-10 px-4 pt-14 sm:px-8">
      {exams.length > 0 && (
        <section aria-labelledby="featured-heading" className="flex flex-col gap-5">
          <div className="flex flex-wrap items-end justify-between gap-3">
            <h2 id="featured-heading" className="text-2xl font-bold">
              Featured exams
            </h2>
            <Link to="/exams" className="font-semibold">
              See all exams
            </Link>
          </div>
          <ul className="grid gap-5 [grid-template-columns:repeat(auto-fill,minmax(min(280px,100%),1fr))]">
            {exams.map((exam) => (
              <li key={exam.id}>
                <ExamCard exam={exam} categoryName={categoryName(exam.categoryId)} access={access.data?.[exam.id]} />
              </li>
            ))}
          </ul>
        </section>
      )}
      {activeCategories.length > 0 && (
        <section aria-labelledby="categories-heading" className="flex flex-col gap-4">
          <h2 id="categories-heading" className="text-2xl font-bold">
            Browse by category
          </h2>
          <ul className="flex flex-wrap gap-2.5">
            {activeCategories.map((c) => (
              <li key={c.id}>
                <Link
                  to={`/exams?category=${encodeURIComponent(c.slug)}`}
                  className="inline-flex min-h-11 items-center gap-2 rounded-full border border-border bg-surface px-4 py-2 font-semibold text-ink no-underline hover:border-primary hover:text-primary"
                >
                  {c.name}
                  <span className="text-[13px] font-medium text-muted">{c.examCount}</span>
                </Link>
              </li>
            ))}
          </ul>
        </section>
      )}
    </div>
  );
}
