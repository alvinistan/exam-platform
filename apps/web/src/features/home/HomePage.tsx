import { useEffect, useRef, type ReactNode } from 'react';
import { Link, Navigate, useLocation } from 'react-router';
import { BookOpen, BookOpenCheck, Check, ChevronDown, CircleCheck, Lock, Sparkles, Star, Timer } from 'lucide-react';
import { Badge, Card, Skeleton, buttonClasses } from '@/components/ui';
import { useExamAccess } from '@/features/access/api';
import { useAppearance } from '@/features/appearance/api';
import { usePlansOnSale } from '@/features/availability/useAvailability';
import {
  describeLearning,
  describeLimits,
  formatPriceShort,
  monthsLabel,
  priceNow,
  usePlans,
  type Currency,
  type PublicPlan,
} from '@/features/billing/api';
import { ExamCard } from '@/features/exams/ExamCard';
import { MODES, modeLabels, useCategories, useExams, type ExamSummary, type Mode } from '@/features/exams/api';
import { CourseCard } from '@/features/learning/CourseCard';
import { useLearningCategories, type LearningSection } from '@/features/learning/api';
import { exploreLabel, plainTitle, useCourses, type Course } from '@/features/learning/courses';
import { grouped, resourceName } from '@/features/learning/resources';
import { useAuth } from '@/lib/auth/AuthContext';
import { cn } from '@/lib/cn';
import { STUDENTS_FROM, useSiteReviews, useStudentTotal } from './api';
import { CountUp, Reveal } from './motion';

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

const heading = 'text-[28px] leading-tight font-extrabold tracking-tight text-balance sm:text-[38px]';

/** Signed-in students start at their dashboard; everyone else sees the public home page. */
export function HomePage() {
  const { state } = useAuth();
  if (state.status === 'signedIn') return <Navigate to="/dashboard" replace />;
  return <PublicHome />;
}

/** The public page describes only what is published: courses, practice questions, plans and confirmed reviews. */
function PublicHome() {
  const { courses, isPending } = useCourses();
  const exams = useExams({ newest: true, size: 10 });
  const pending = isPending || exams.isPending;
  // when Learning isn't answering, the exams don't wait for its retries
  const learning = useLearningCategories();
  const ready = !pending || (learning.failureCount > 0 && !exams.isPending);
  const newest = exams.data?.items ?? [];
  const examTotal = exams.data?.page.totalElements ?? 0;
  const hasCourses = courses.length > 0;
  const hasExams = newest.length > 0;
  const offered = MODES.filter((m) => newest.some((e) => e.modes.includes(m)));
  const only = courses.length === 1 ? courses[0] : undefined;
  const centered = useAppearance().homeLayout === 'CENTERED';
  return (
    <>
      <section className="home-hero text-white">
        <div
          className={cn(
            'mx-auto grid max-w-page grid-cols-1 items-center gap-10 px-4 pt-12 pb-24 sm:px-8 sm:pt-20 sm:pb-32',
            centered ? 'justify-items-center text-center' : 'lg:grid-cols-[55fr_45fr] lg:gap-14',
          )}
        >
          <div className={cn('flex min-w-0 flex-col gap-5', centered && 'max-w-3xl items-center')}>
            <p className="font-semibold">Understand more. Remember better.</p>
            <h1 className="text-[38px] leading-[1.08] font-extrabold tracking-tight text-balance sm:text-[60px]">
              Learn the concepts. Build your exam confidence.
            </h1>
            {pending ? (
              <Skeleton className="h-28 w-full max-w-md opacity-20" />
            ) : (
              <HeroNext courses={courses} hasExams={hasExams} centered={centered} />
            )}
          </div>
          {pending && <Skeleton className="h-72 w-full rounded-lg opacity-20" />}
          {!pending && hasExams && <QuestionDemo />}
          {!pending && !hasExams && only && (
            <div className={cn('w-full max-w-xl text-left text-ink', !centered && 'lg:max-w-none')}>
              <CourseCard course={only} />
            </div>
          )}
        </div>
      </section>
      {/* everything under the first screen arrives together, so nothing jumps while the parts load */}
      {ready && (
        <div className="flex flex-col gap-20 pb-20 sm:gap-28 sm:pb-28">
          <Numbers courses={courses} exams={examTotal} />
          {(hasCourses || hasExams) && <HowItWorks learn={hasCourses} practise={hasExams} />}
          {courses.length > 1 && (
            <Section id="courses" title="Available courses">
              <ul className="grid grid-cols-1 gap-5 sm:grid-cols-2 lg:grid-cols-3">
                {courses.slice(0, 6).map((c, i) => (
                  <li key={c.id}>
                    <Reveal order={i % 3}>
                      <CourseCard course={c} headingLevel="h3" />
                    </Reveal>
                  </li>
                ))}
              </ul>
            </Section>
          )}
          {hasCourses && <Topics courses={courses} />}
          <LessonParts sections={(learning.data ?? []).flatMap((l) => l.sections)} />
          <LatestExams exams={newest.slice(0, 5)} total={examTotal} />
          {offered.length > 0 && (
            <Section id="modes" title="Choose how to practise">
              <ul className="grid grid-cols-1 gap-5 md:grid-cols-3">
                {offered.map((mode, i) => {
                  const { icon: Icon, text } = modes[mode];
                  return (
                    <li key={mode}>
                      <Reveal order={i}>
                        <Card className="flex h-full flex-col gap-3 p-6">
                          <span className="flex size-12 items-center justify-center rounded-md bg-primary-soft text-primary">
                            <Icon aria-hidden="true" className="size-6" />
                          </span>
                          <h3 className="text-xl font-bold">{modeLabels[mode]}</h3>
                          <p className="text-muted">{text}</p>
                        </Card>
                      </Reveal>
                    </li>
                  );
                })}
              </ul>
            </Section>
          )}
          <Plans courses={courses} />
          <Reviews />
          <Questions learn={hasCourses} />
          {(hasCourses || hasExams) && <LastStep courses={courses} />}
        </div>
      )}
    </>
  );
}

function Section({ id, title, intro, more, children }: { id: string; title: string; intro?: string; more?: ReactNode; children: ReactNode }) {
  return (
    <section aria-labelledby={`${id}-heading`} className="mx-auto w-full max-w-page px-4 sm:px-8">
      <Reveal className="mb-8 flex h-auto flex-wrap items-end justify-between gap-x-8 gap-y-3">
        <div className="flex max-w-2xl min-w-0 flex-col gap-2">
          <h2 id={`${id}-heading`} className={heading}>
            {title}
          </h2>
          {intro && <p className="text-lg text-muted">{intro}</p>}
        </div>
        {more}
      </Reveal>
      {children}
    </section>
  );
}

function HeroNext({ courses, hasExams, centered }: { courses: Course[]; hasExams: boolean; centered: boolean }) {
  const first = courses[0];
  if (!first && !hasExams) return <p className="text-lg">Courses and practice questions are not available yet.</p>;
  const main = 'bg-white text-primary-ink hover:bg-primary-soft hover:text-primary-ink';
  const second = 'border-white/70 bg-transparent text-white hover:bg-white/15 hover:text-white';
  return (
    <>
      <p className="max-w-xl text-lg sm:text-xl">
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
            className={cn(buttonClasses('primary', 'lg', 'text-center whitespace-normal'), main)}
          >
            {/* a long name is already on the card beside the button */}
            {exploreLabel(courses)}
          </Link>
        )}
        {hasExams && (
          <Link to="/exams" className={cn(buttonClasses('primary', 'lg', 'text-center whitespace-normal'), first ? second : main)}>
            Practise questions
          </Link>
        )}
      </div>
    </>
  );
}

/** What a question looks like, drawn for the eye only; the words beside it say the same. */
function QuestionDemo() {
  const options = ['Nucleus', 'Mitochondrion', 'Ribosome', 'Golgi body'];
  return (
    <div aria-hidden="true" className="home-demo mx-auto flex w-full max-w-md flex-col gap-3 rounded-[20px] bg-surface p-5 text-left text-ink shadow-raised sm:p-6">
      <p className="text-[13px] font-semibold text-muted">Example question</p>
      <p className="text-lg font-bold">Where does most aerobic respiration take place in an animal cell?</p>
      {options.map((o, i) => (
        <p
          key={o}
          style={{ '--i': i + 1 } as React.CSSProperties}
          className={cn(
            'flex flex-wrap items-center gap-3 rounded-md border px-3.5 py-2.5 font-semibold',
            i === 1 ? 'border-success bg-success-soft text-success-ink' : 'border-border-strong',
          )}
        >
          <span className="flex size-6 flex-none items-center justify-center rounded-full border border-current text-[12px]">
            {'ABCD'[i]}
          </span>
          {o}
          {i === 1 && <CircleCheck className="ml-auto size-5" />}
        </p>
      ))}
      <p style={{ '--i': 7 } as React.CSSProperties} className="rounded-md bg-primary-soft px-3.5 py-2.5 text-[14.5px]">
        <strong>Why:</strong> its folded inner membrane holds the enzymes that make most of the cell’s ATP.
      </p>
    </div>
  );
}

/** What is really here, counted. Anything there is none of is left out. */
function Numbers({ courses, exams }: { courses: Course[]; exams: number }) {
  const students = useStudentTotal().data?.students ?? null;
  const chapters = courses.flatMap((c) => c.chapters);
  const items = [
    { label: students === 1 ? 'student' : 'students', value: students ?? 0, from: STUDENTS_FROM, suffix: '+' },
    { label: chapters.length === 1 ? 'chapter' : 'chapters', value: chapters.length },
    { label: chapters.filter((c) => c.free).length === 1 ? 'free chapter' : 'free chapters', value: chapters.filter((c) => c.free).length },
    { label: exams === 1 ? 'practice exam' : 'practice exams', value: exams },
  ].filter((i) => i.value > 0);
  if (items.length === 0) return <div />;
  return (
    <section aria-label="Edubito in numbers" className="relative z-10 mx-auto -mt-14 w-full max-w-page px-4 sm:-mt-16 sm:px-8">
      <ul className="grid gap-x-6 gap-y-5 rounded-[20px] border border-border bg-surface p-6 shadow-raised [grid-template-columns:repeat(auto-fit,minmax(min(8rem,100%),1fr))] sm:p-8">
        {items.map((i) => (
          <li key={i.label} className="flex flex-col">
            <span className="text-[34px] leading-none font-extrabold tracking-tight text-primary sm:text-[44px]">
              <CountUp value={i.value} from={i.from ?? 0} suffix={i.suffix ?? ''} />
            </span>
            <span className="mt-1.5 text-muted">{i.label}</span>
          </li>
        ))}
      </ul>
    </section>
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
      className="mx-auto w-full max-w-page scroll-mt-10 px-4 focus:shadow-none sm:px-8"
    >
      <h2 id="how-heading" className={heading}>
        How it works
      </h2>
      <ol className="mt-8 grid grid-cols-1 gap-x-8 gap-y-8 sm:grid-cols-2 lg:grid-flow-col lg:auto-cols-fr lg:grid-cols-none">
        {steps.map(([title, text], i) => (
          <li key={title} className="flex min-w-0 flex-col gap-3">
            <span aria-hidden="true" className="home-line h-1 rounded-full bg-primary" />
            <span aria-hidden="true" className="text-3xl font-extrabold text-primary tabular-nums">
              {i + 1}
            </span>
            <span className="block text-xl font-bold">{title}</span>
            <span className="text-muted">{text}</span>
          </li>
        ))}
      </ol>
    </section>
  );
}

const TOPICS_SHOWN = 8;
/** "1. Cell Structure" in a numbered list reads "Cell Structure". */
const unnumbered = (title: string) => plainTitle(title).replace(/^\d{1,2}[.)]\s+(?=\S)/, '');

/** The first chapters of the first course, each a way in. */
function Topics({ courses }: { courses: Course[] }) {
  const course = courses[0];
  if (!course) return null;
  const base = course.to.split('?')[0];
  return (
    <Section
      id="topics"
      title="Learning topics"
      intro={`From ${course.title}. Free chapters need only a free account.`}
      more={
        <Link to={courses.length > 1 ? '/learn' : course.to} className="py-1 font-semibold">
          {courses.length > 1 ? 'See all courses' : `See all ${course.chapters.length} chapters`}
        </Link>
      }
    >
      <ol className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
        {course.chapters.slice(0, TOPICS_SHOWN).map((c, i) => (
          <li key={c.id}>
            <Reveal order={i % 4}>
              <Card className="group relative flex h-full min-h-36 flex-col justify-between gap-4 p-5 transition-shadow hover:shadow-raised">
                <span className="flex items-start justify-between gap-3">
                  <span aria-hidden="true" className="text-2xl font-extrabold text-primary tabular-nums">
                    {i + 1}
                  </span>
                  {c.free ? (
                    <Badge tone="free">Free</Badge>
                  ) : (
                    <Badge tone="premium">
                      <Lock aria-hidden="true" className="size-3.5" /> Plan required
                    </Badge>
                  )}
                </span>
                <h3 className="text-[17px] leading-snug font-bold">
                  <Link
                    to={`${base}/chapters/${c.id}`}
                    className="text-ink no-underline after:absolute after:inset-0 after:content-[''] group-hover:text-primary hover:text-primary"
                  >
                    {unnumbered(c.title)}
                  </Link>
                </h3>
              </Card>
            </Reveal>
          </li>
        ))}
      </ol>
    </Section>
  );
}

const groupText: Record<string, string> = {
  Learn: 'Meet an idea for the first time.',
  Revise: 'Bring it back before you forget it.',
  Practise: 'Use it the way an exam asks.',
};

/** The kinds of lesson the administrators switched on, in the groups students see on a lesson page. */
function LessonParts({ sections }: { sections: LearningSection[] }) {
  const once = [...new Map(sections.map((s) => [s.key, s])).values()];
  const groups = grouped(once).filter((g) => groupText[g.group]);
  if (groups.length === 0) return null;
  return (
    <section aria-labelledby="parts-heading" className="border-y border-border bg-surface py-16 sm:py-24">
      <div className="mx-auto grid w-full max-w-page grid-cols-1 gap-10 px-4 sm:px-8 lg:grid-cols-[2fr_3fr] lg:gap-16">
        <div className="flex flex-col gap-3 lg:sticky lg:top-24 lg:self-start">
          <h2 id="parts-heading" className={heading}>
            One topic, several ways to learn it
          </h2>
          <p className="text-lg text-muted">A topic can have any of these. Each one shows what is ready before you open it.</p>
        </div>
        <ul className="flex min-w-0 flex-col gap-5">
          {groups.map((g) => (
            <li key={g.group}>
              <Reveal>
                <div className="rounded-[20px] bg-bg p-6 sm:p-8">
                  <h3 className="text-2xl font-bold">{g.group}</h3>
                  <p className="text-muted">{groupText[g.group]}</p>
                  <ul className="mt-5 grid grid-cols-1 gap-x-6 gap-y-4 sm:grid-cols-2">
                    {g.sections.map((s) => (
                      <li key={s.key} className="flex gap-3">
                        <BookOpen aria-hidden="true" className="mt-0.5 size-5 flex-none text-primary" />
                        <span className="min-w-0">
                          <span className="block font-bold">{resourceName(s)}</span>
                          {s.description && <span className="text-[15px] text-muted">{s.description}</span>}
                        </span>
                      </li>
                    ))}
                  </ul>
                </div>
              </Reveal>
            </li>
          ))}
        </ul>
      </div>
    </section>
  );
}

/** The five exams published last, from the catalogue API (FR-CAT-14), and the categories that have exams. */
function LatestExams({ exams, total }: { exams: ExamSummary[]; total: number }) {
  const categories = useCategories();
  const access = useExamAccess(exams.map((e) => e.id));
  if (exams.length === 0) return null;
  const active = categories.data?.filter((c) => (c.examCount ?? 0) > 0) ?? [];
  return (
    <Section
      id="exams"
      title="Latest exams"
      more={
        <Link to="/exams" className="py-1 font-semibold">
          {total > exams.length ? `See all ${total} exams` : 'See all exams'}
        </Link>
      }
    >
      <ul className="grid grid-cols-1 gap-5 sm:grid-cols-2 lg:grid-cols-6">
        {exams.map((exam, i) => (
          // five cards: three, then two wider ones, so no gap is left
          <li key={exam.id} className={exams.length === 5 && i > 2 ? 'lg:col-span-3' : 'lg:col-span-2'}>
            <Reveal order={i % 3}>
              <ExamCard
                exam={exam}
                categoryName={categories.data?.find((c) => c.id === exam.categoryId)?.name}
                access={access.data?.[exam.id]}
              />
            </Reveal>
          </li>
        ))}
      </ul>
      {active.length > 0 && (
        <nav aria-label="Exam categories" className="mt-6">
          <ul className="flex flex-wrap gap-2.5">
            {active.map((c) => (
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
        </nav>
      )}
    </Section>
  );
}

/** What is free, then what is on sale now. With nothing on sale it says so instead of showing prices. */
function Plans({ courses }: { courses: Course[] }) {
  const catalogue = usePlans();
  const onSale = usePlansOnSale();
  const categories = useCategories();
  const free = courses.flatMap((c) => c.chapters).filter((c) => c.free).length;
  if (catalogue.isPending || (free === 0 && !onSale)) return null;
  const plans = onSale ? (catalogue.data?.plans ?? []) : [];
  const currency: Currency = plans.some((p) => priceNow(p, 'LKR') !== null) ? 'LKR' : 'USD';
  const shown = plans
    .filter((p) => priceNow(p, currency) !== null)
    .sort((a, b) => (priceNow(a, currency) ?? 0) - (priceNow(b, currency) ?? 0))
    .slice(0, free > 0 ? 3 : 4);
  const name = (id: string) => categories.data?.find((c) => c.id === id)?.name;
  return (
    <Section
      id="plans"
      title={shown.length > 0 ? 'Subscription plans' : 'Start free'}
      intro={shown.length > 0 ? 'Start free and choose a plan when you want more. One payment, no automatic renewal.' : 'Paid plans are not yet available.'}
      more={
        shown.length > 0 && (
          <Link to="/plans" className="py-1 font-semibold">
            Compare all plans
          </Link>
        )
      }
    >
      <ul className="grid grid-cols-1 gap-5 sm:grid-cols-2 lg:grid-cols-4">
        {free > 0 && (
          <li>
            <Reveal>
              <PlanBox
                name="Free"
                price="No cost"
                period="with a free account"
                points={[`${free} free ${free === 1 ? 'chapter' : 'chapters'}`, 'Save lessons for revision', 'Keep your progress']}
              >
                <Link to="/signin" className={buttonClasses('primary', 'md', 'w-full')}>
                  Create a free account
                </Link>
              </PlanBox>
            </Reveal>
          </li>
        )}
        {shown.map((p: PublicPlan, i) => (
          <li key={p.id}>
            <Reveal order={i + 1}>
              <PlanBox
                name={p.name}
                price={formatPriceShort(priceNow(p, currency) ?? 0, currency)}
                period={`for ${monthsLabel(p.durationMonths)}`}
                points={[
                  ...describeLimits(p.limits),
                  // what a plan leaves out is on the plans page; every line here has a tick
                  ...(p.learning && p.learning.scope !== 'NONE' ? [describeLearning(p.learning, name)] : []),
                ]}
              >
                <Link to={`/checkout/${p.id}?currency=${currency}`} aria-label={`Choose ${p.name}`} className={buttonClasses('secondary', 'md', 'w-full')}>
                  Choose
                </Link>
              </PlanBox>
            </Reveal>
          </li>
        ))}
      </ul>
    </Section>
  );
}

function PlanBox({ name, price, period, points, children }: { name: string; price: string; period: string; points: string[]; children: ReactNode }) {
  return (
    <Card className="flex h-full flex-col gap-4 p-6">
      <h3 className="text-lg font-bold">{name}</h3>
      <div>
        <p className="text-3xl font-extrabold tracking-tight tabular-nums">{price}</p>
        <p className="text-[14.5px] text-muted">{period}</p>
      </div>
      <ul className="flex flex-col gap-2 text-[15px] text-ink-2">
        {points.map((p) => (
          <li key={p} className="flex items-start gap-2">
            <Check aria-hidden="true" className="mt-1 size-4 flex-none text-success" />
            {p}
          </li>
        ))}
      </ul>
      <div className="mt-auto pt-2">{children}</div>
    </Card>
  );
}

/** Real reviews that an administrator confirmed and published; with none, nothing is shown. */
function Reviews() {
  const reviews = useSiteReviews().data ?? [];
  if (reviews.length === 0) return null;
  return (
    <Section id="reviews" title="What students say">
      <ul className={cn('grid grid-cols-1 gap-5', reviews.length > 1 && 'sm:grid-cols-2', reviews.length > 2 && 'lg:grid-cols-3')}>
        {reviews.map((r, i) => (
          <li key={r.id}>
            <Reveal order={i % 3}>
              <Card className="h-full p-6">
                <figure className="flex h-full flex-col gap-4">
                  {r.rating !== null && (
                    <p role="img" aria-label={`${r.rating} out of 5 stars`} className="flex gap-1 text-accent">
                      {[1, 2, 3, 4, 5].map((n) => (
                        <Star key={n} aria-hidden="true" className={cn('size-5', n <= (r.rating ?? 0) ? 'fill-current' : 'text-border-strong')} />
                      ))}
                    </p>
                  )}
                  <blockquote className="text-[17px] break-words">{r.body}</blockquote>
                  <figcaption className="mt-auto">
                    <span className="block font-bold">{r.name}</span>
                    {r.about && <span className="text-[14.5px] text-muted">{r.about}</span>}
                  </figcaption>
                </figure>
              </Card>
            </Reveal>
          </li>
        ))}
      </ul>
    </Section>
  );
}

function Questions({ learn }: { learn: boolean }) {
  const plansOnSale = usePlansOnSale();
  const items = [
    ...(learn
      ? [
          ['Do I need an account?', 'You can look through courses and their chapters without one. Reading lessons needs a free account.'],
          ['Which chapters are free?', 'Chapters marked Free are open to every signed-in student. The others need a plan that includes their lessons.'],
        ]
      : []),
    plansOnSale
      ? ['Does a plan renew by itself?', 'No. You make one payment for the access period you choose, and nothing renews automatically.']
      : ['Can I buy a plan?', 'Paid plans are not yet available.'],
    ['Can I delete my account?', 'Yes, at any time, from Account settings.'],
  ];
  return (
    <Section id="faq" title="Common questions">
      <div className="max-w-3xl divide-y divide-border border-y border-border">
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
    </Section>
  );
}

function LastStep({ courses }: { courses: Course[] }) {
  const first = courses[0];
  const free = first?.chapters.find((c) => c.free);
  return (
    <section aria-labelledby="start-heading" className="mx-auto w-full max-w-page px-4 sm:px-8">
      <Reveal>
        <div className="home-hero flex flex-col items-start gap-6 rounded-[24px] px-6 py-12 text-white sm:px-14 sm:py-16">
          <h2 id="start-heading" className={heading}>
            {free ? `Start with ${unnumbered(free.title)}` : 'Ready to start?'}
          </h2>
          <Link
            to={first && free ? `${first.to.split('?')[0]}/chapters/${free.id}` : first ? first.to : '/exams'}
            className={cn(buttonClasses('primary', 'lg', 'text-center whitespace-normal'), 'bg-white text-primary-ink hover:bg-primary-soft hover:text-primary-ink')}
          >
            {free ? 'Open the free chapter' : first ? 'See the course' : 'See the exams'}
          </Link>
        </div>
      </Reveal>
    </section>
  );
}
