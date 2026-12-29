import { useId, useState } from 'react';
import { Link, Navigate, useNavigate, useParams, useSearchParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ChevronRight, Clock, ListOrdered, Lock, UserRound } from 'lucide-react';
import { Alert, Badge, Button, Card, EmptyState, ErrorState, Skeleton } from '@/components/ui';
import { accessKeys, describeModeAccess, useExamAccess } from '@/features/access/api';
import { modeLabels, useExamBySlug, type ExamDetail, type Mode, type PublicModeSettings } from '@/features/exams/api';
import { formatDuration } from '@/features/exams/format';
import { ApiError } from '@/lib/api/problem';
import { cn } from '@/lib/cn';
import { forgetGuestVisit, guestKeys, guestToken, startGuestVisit, useGuestVisit, type GuestVisit } from '@/features/guest/visit';
import { useAuth } from '@/lib/auth/AuthContext';
import { attemptKeys, startAttempt } from './api';
import { useAttemptChannel } from './channel';
import { countChoices, minuteChoices, modeFromSlug, startHeading } from './modes';

const intro: Record<Mode, string> = {
  PRACTICE: 'Answer one question at a time, and see the right answer and why after each one.',
  MOCK: 'Timed questions chosen from this exam’s topics, at the length you pick. It is a custom format, not an official paper.',
  USER_FRIENDLY:
    'The next question is chosen from how you answered the last one: harder when you’re doing well, easier when a topic needs work. It guides your practice; it doesn’t predict a grade.',
};

/** /exams/:slug/start/:mode — choose topics and how long, then start. */
export function StartPage() {
  const { slug = '', mode: modeSlug } = useParams();
  const mode = modeFromSlug(modeSlug);
  const exam = useExamBySlug(slug);
  const channel = useAttemptChannel();
  const { signIn } = useAuth();

  if (!mode) return <Navigate to={`/exams/${slug}`} replace />;
  if (exam.isPending) {
    return (
      <div className="mx-auto flex max-w-3xl flex-col gap-4 px-4 py-10 sm:px-8">
        <p role="status" className="sr-only">
          Loading…
        </p>
        <Skeleton className="h-9 w-2/3" />
        <Skeleton className="h-64 w-full" />
      </div>
    );
  }
  if (exam.isError) {
    return <ErrorState title="We couldn’t load this exam" onRetry={() => void exam.refetch()} />;
  }
  if (channel.guest && !exam.data.guestAccess) {
    return (
      <EmptyState
        headingLevel="h1"
        title="Sign in to take this exam"
        action={<Button onClick={() => signIn(`/exams/${exam.data.slug}/start/${modeSlug ?? ''}`)}>Sign in</Button>}
      >
        <p>{exam.data.title} isn’t open to guests.</p>
      </EmptyState>
    );
  }
  const settings = exam.data.modeSettings.find((m) => m.mode === mode);
  if (!settings) {
    return (
      <EmptyState
        headingLevel="h1"
        title={`${modeLabels[mode]} isn’t offered for this exam`}
        action={
          <Link to={`/exams/${exam.data.slug}`} className="font-semibold">
            Back to the exam
          </Link>
        }
      >
        <p>Choose another way to study on the exam page.</p>
      </EmptyState>
    );
  }
  return <StartForm exam={exam.data} settings={settings} />;
}

function StartForm({ exam, settings }: { exam: ExamDetail; settings: PublicModeSettings }) {
  const mode = settings.mode;
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const channel = useAttemptChannel();
  const guest = channel.guest;
  const visit = useGuestVisit(guest).data;
  const access = useExamAccess(guest ? [] : [exam.id]).data?.[exam.id];
  const modeAccess = guest ? undefined : access?.modes.find((m) => m.mode === mode);
  const locked = modeAccess?.access === 'LOCKED';
  const guestUsedUp = guest && !!visit && (!visit.open || visit.attemptsLeft === 0);

  const groups = topicGroups(exam);
  const topics = groups.flatMap((g) => g.topics);
  // "Practise these topics" on My progress links here with ?topics=…; otherwise every topic starts chosen.
  const [params] = useSearchParams();
  const [chosen, setChosen] = useState<string[]>(() => {
    const asked = (params.get('topics') ?? '').split(',').filter((id) => topics.some((t) => t.id === id));
    return asked.length ? asked : topics.map((t) => t.id);
  });
  // Guests have their own, smaller limits (Phase 10); before a visit starts the server's defaults apply.
  const maxCount = guest ? Math.min(settings.maxCount, visit?.maxQuestions ?? 20) : settings.maxCount;
  const counts = countChoices(maxCount);
  const mockLimit = mode === 'MOCK' ? settings.timeLimitSeconds : null;
  const guestLimit = (visit?.maxMinutes ?? 30) * 60;
  const minutes = minuteChoices(guest ? Math.min(mockLimit ?? guestLimit, guestLimit) : mockLimit);
  const [sizeBy, setSizeBy] = useState<'COUNT' | 'TIME'>('COUNT');
  const [count, setCount] = useState(counts.includes(10) ? 10 : (counts[counts.length - 1] ?? 1));
  const [minute, setMinute] = useState(minutes[0] ?? 10);
  // One key per visit to this page: pressing Start twice (or a retried request) starts one attempt.
  const [key] = useState(() => crypto.randomUUID());
  const topicsId = useId();

  const start = useMutation({
    mutationFn: async () => {
      if (guest && !guestToken()) await startGuestVisit();
      return startAttempt(
        {
          examId: exam.id,
          mode,
          topicIds: settings.allowTopicChoice && chosen.length < topics.length ? chosen : [],
          sizeBy,
          ...(sizeBy === 'COUNT' ? { questionCount: count } : { minutes: minute }),
        },
        key,
        channel,
      );
    },
    onSuccess: (attempt) => {
      queryClient.setQueryData(attemptKeys.one(attempt.id), attempt);
      void queryClient.invalidateQueries({ queryKey: guest ? guestKeys.visit : accessKeys.all });
      void queryClient.invalidateQueries({ queryKey: attemptKeys.histories() });
      void navigate(channel.attemptPath(attempt.id));
    },
    onError: (e) => {
      // The visit ended or was removed: forget it, so the next Start begins a new one.
      if (e instanceof ApiError && e.code === 'GUEST_SESSION_INVALID') {
        forgetGuestVisit();
        void queryClient.invalidateQueries({ queryKey: guestKeys.visit });
      }
    },
  });
  const error = start.error instanceof ApiError ? start.error : undefined;
  const noTopics = settings.allowTopicChoice && chosen.length === 0;

  return (
    <div className="mx-auto flex max-w-3xl flex-col gap-6 px-4 py-8 sm:px-8 sm:py-10">
      <title>{`${modeLabels[mode]} · ${exam.title} · Edubito`}</title>
      <nav aria-label="Breadcrumb">
        <ol className="flex flex-wrap items-center gap-1 text-sm text-muted">
          <li>
            <Link to={`/exams/${exam.slug}`}>{exam.title}</Link>
          </li>
          <li aria-hidden="true">
            <ChevronRight className="size-4" />
          </li>
          <li aria-current="page">{modeLabels[mode]}</li>
        </ol>
      </nav>
      <header className="flex flex-col gap-2">
        <h1 className="text-3xl font-extrabold tracking-tight">{startHeading(modeLabels[mode])}</h1>
        <p className="text-muted">{intro[mode]}</p>
        {modeAccess && (
          <p className="flex flex-wrap items-center gap-2 text-[14.5px]">
            <Badge tone={modeAccess.access === 'FREE' ? 'free' : 'premium'}>
              {modeAccess.access === 'LOCKED' && <Lock aria-hidden="true" className="size-3.5" />}
              {modeAccess.access === 'OPEN' || modeAccess.access === 'PLAN'
                ? 'Your plan'
                : modeAccess.access === 'FREE'
                  ? 'Free'
                  : 'Plan required'}
            </Badge>
            <span className="text-ink-2">{describeModeAccess(modeAccess)}</span>
          </p>
        )}
        {guest && <GuestLine visit={visit} />}
      </header>

      <Card className="flex flex-col gap-7 p-5 sm:p-7">
        <fieldset className="flex min-w-0 flex-col gap-3" aria-describedby={`${topicsId}-help`}>
          <legend className="mb-1 text-lg font-bold">Choose topics</legend>
          {settings.allowTopicChoice ? (
            <>
              <div className="flex flex-wrap items-center justify-between gap-2">
                <p id={`${topicsId}-help`} className="text-[14.5px] text-muted">
                  {chosen.length === topics.length ? 'All topics' : `${chosen.length} of ${topics.length} topics`} chosen.
                </p>
                <div className="flex flex-wrap gap-1">
                  <Button variant="ghost" size="sm" onClick={() => setChosen(topics.map((t) => t.id))}>
                    Select all
                  </Button>
                  <Button variant="ghost" size="sm" onClick={() => setChosen([])}>
                    Clear selection
                  </Button>
                </div>
              </div>
              <TopicChoices groups={groups} chosen={chosen} onChange={setChosen} />
              {noTopics && <p className="text-[14px] font-semibold text-warning-ink">Choose at least one topic.</p>}
            </>
          ) : (
            <p id={`${topicsId}-help`} className="text-ink-2">
              Every topic of the exam is included ({topics.length}).
            </p>
          )}
        </fieldset>

        <fieldset className="flex min-w-0 flex-col gap-3">
          <legend className="mb-1 text-lg font-bold">Set session length</legend>
          <div role="radiogroup" aria-label="Choose by" className="grid gap-2 [grid-template-columns:repeat(auto-fit,minmax(min(9rem,100%),1fr))] sm:max-w-md">
            {(
              [
                ['COUNT', 'Number of questions', ListOrdered],
                ['TIME', 'Available time', Clock],
              ] as const
            ).map(([value, label, Icon]) => (
              <button
                key={value}
                type="button"
                role="radio"
                aria-checked={sizeBy === value}
                onClick={() => setSizeBy(value)}
                className={cn(
                  'flex min-h-12 items-center justify-center gap-2 rounded-md border px-3 font-semibold transition-colors',
                  sizeBy === value
                    ? 'border-primary bg-primary text-white'
                    : 'border-border-strong bg-surface hover:border-primary',
                )}
              >
                <Icon aria-hidden="true" className="size-4 flex-none" /> {label}
              </button>
            ))}
          </div>
          {sizeBy === 'COUNT' ? (
            <Choices
              label="Questions"
              values={counts}
              value={count}
              onChange={setCount}
              format={(n) => `${n}`}
              help={`Picked at random from the topics you chose, up to ${maxCount}. Questions you saw this week come last.`}
            />
          ) : (
            <Choices
              label="Minutes"
              values={minutes}
              value={minute}
              onChange={setMinute}
              format={(n) => `${n} min`}
              help={
                mode === 'MOCK'
                  ? 'The paper gets as many questions as fit in this time, and the countdown is this long.'
                  : 'We fit in as many questions as you can answer in this time, using each question’s estimated solving time.'
              }
            />
          )}
          {mode === 'MOCK' && sizeBy === 'COUNT' && settings.timeLimitSeconds && (
            <p className="text-[14px] text-muted">
              The countdown is the time these questions usually take, never more than {formatDuration(settings.timeLimitSeconds)}.
            </p>
          )}
        </fieldset>

        <SessionSummary
          topics={
            !settings.allowTopicChoice || chosen.length === topics.length
              ? `All ${topics.length} topics`
              : chosen.length === 1
                ? (topics.find((t) => t.id === chosen[0])?.title ?? '1 topic')
                : `${chosen.length} of ${topics.length} topics`
          }
          length={
            sizeBy === 'COUNT'
              ? `${count} questions${mode === 'MOCK' ? ', with a countdown' : ', no time limit'}`
              : `As many questions as fit in ${minute} minutes${mode === 'MOCK' ? ', with a countdown' : ''}`
          }
          feedback={
            settings.feedbackTiming === 'AFTER_SUBMIT'
              ? 'After you submit. Until then you can move between questions, flag them and change answers.'
              : 'After you check each answer.'
          }
          clock={mode === 'MOCK'}
        />

        {error && <StartError error={error} examSlug={exam.slug} />}
        {guestUsedUp && !error && <GuestUsedUp examSlug={exam.slug} />}
        {locked && (
          <Alert tone="premium" title={`You’ve used your free ${modeLabels[mode].toLowerCase()} attempts`}>
            <p>Your past results are kept. A plan can give you more attempts.</p>
          </Alert>
        )}

        <div className="flex flex-wrap items-center justify-between gap-3 border-t border-border pt-5">
          <Link to={`/exams/${exam.slug}`} className="inline-flex min-h-11 items-center font-semibold">
            Cancel
          </Link>
          <Button size="lg" className="max-w-full whitespace-normal" loading={start.isPending} disabled={locked || noTopics || guestUsedUp} onClick={() => start.mutate()}>
            Start {modeLabels[mode].toLowerCase()}
          </Button>
        </div>
      </Card>
    </div>
  );
}

interface TopicGroup {
  key: string;
  title: string;
  topics: { id: string; title: string }[];
}

/** The exam's own structure: by subject when it has several, and by module inside a subject that has several. */
function topicGroups(exam: ExamDetail): TopicGroup[] {
  return exam.subjects.flatMap((s) => {
    const modules = s.modules.filter((m) => m.topics.length > 0);
    if (modules.length <= 1) return modules.map((m) => ({ key: s.id, title: s.title, topics: m.topics }));
    return modules.map((m) => ({
      key: m.id,
      title: exam.subjects.length > 1 ? `${s.title}: ${m.title}` : m.title,
      topics: m.topics,
    }));
  });
}

/** Topic check boxes; with several groups each one opens on its own, says how many are chosen and can be ticked whole. */
function TopicChoices({
  groups,
  chosen,
  onChange,
}: {
  groups: TopicGroup[];
  chosen: string[];
  onChange: (ids: string[]) => void;
}) {
  const boxes = (g: TopicGroup) => (
    <ul className="grid grid-cols-1 gap-2 sm:grid-cols-2">
      {g.topics.map((t) => {
        const on = chosen.includes(t.id);
        return (
          <li key={t.id}>
            <label
              className={cn(
                'flex min-h-12 cursor-pointer items-center gap-3 rounded-md border px-3.5 py-2.5 transition-colors',
                on ? 'border-primary bg-primary-soft' : 'border-border-strong bg-surface hover:border-primary',
              )}
            >
              <input
                type="checkbox"
                className="size-5 flex-none accent-[var(--color-primary)]"
                checked={on}
                onChange={() => onChange(on ? chosen.filter((id) => id !== t.id) : [...chosen, t.id])}
              />
              <span className="min-w-0 font-semibold break-words hyphens-auto">{t.title}</span>
            </label>
          </li>
        );
      })}
    </ul>
  );
  // Groups that arrive partly chosen (a "practise this topic" link) start open, and so does a short list.
  const [openAtFirst] = useState(() =>
    groups
      .filter((g) => {
        const n = g.topics.filter((t) => chosen.includes(t.id)).length;
        return groups.length <= 3 || (n > 0 && n < g.topics.length);
      })
      .map((g) => g.key),
  );
  if (groups.length <= 1) return <>{groups.map((g) => <div key={g.key}>{boxes(g)}</div>)}</>;
  return (
    <div className="flex flex-col gap-2">
      {groups.map((g) => {
        const ids = g.topics.map((t) => t.id);
        const n = ids.filter((id) => chosen.includes(id)).length;
        const all = n === ids.length;
        return (
          <details key={g.key} open={openAtFirst.includes(g.key)} className="group rounded-md border border-border">
            <summary className="flex min-h-12 cursor-pointer list-none items-center gap-3 px-3.5 py-2 [&::-webkit-details-marker]:hidden">
              <ChevronRight
                aria-hidden="true"
                className="size-4 flex-none text-muted group-open:rotate-90 motion-safe:transition-transform"
              />
              <span className="min-w-0 flex-1 font-semibold">{g.title}</span>
              <span className="text-[14px] text-muted tabular-nums">
                {n} of {ids.length} chosen
              </span>
            </summary>
            <div className="flex flex-col gap-2 px-3.5 pb-3.5">
              <Button
                variant="ghost"
                size="sm"
                className="self-start"
                aria-label={`${all ? 'Clear' : 'Select all'}: ${g.title}`}
                onClick={() => onChange(all ? chosen.filter((id) => !ids.includes(id)) : [...new Set([...chosen, ...ids])])}
              >
                {all ? 'Clear' : 'Select all'}
              </Button>
              {boxes(g)}
            </div>
          </details>
        );
      })}
    </div>
  );
}

/** What pressing Start will begin, in one place. */
function SessionSummary(props: { topics: string; length: string; feedback: string; clock: boolean }) {
  const rows = [
    ['Topics', props.topics],
    ['Length', props.length],
    ['Answers shown', props.feedback],
    ...(props.clock ? [['Clock', 'Kept by our server. It keeps running if you close the page.']] : []),
  ];
  return (
    <section aria-labelledby="summary-heading" className="rounded-md bg-surface-2 p-4 sm:p-5">
      <h2 id="summary-heading" className="font-bold">
        Your session
      </h2>
      <dl className="mt-2 grid gap-x-5 gap-y-1.5 text-[15px] sm:grid-cols-[max-content_1fr]">
        {rows.map(([name, value]) => (
          <div key={name} className="contents">
            <dt className="text-muted">{name}</dt>
            <dd className="mb-1 font-medium sm:mb-0">{value}</dd>
          </div>
        ))}
      </dl>
    </section>
  );
}

function Choices(props: {
  label: string;
  values: number[];
  value: number;
  onChange: (n: number) => void;
  format: (n: number) => string;
  help: string;
}) {
  const helpId = useId();
  return (
    <div className="flex flex-col gap-2">
      <div role="radiogroup" aria-label={props.label} aria-describedby={helpId} className="flex flex-wrap gap-2">
        {props.values.map((n) => (
          <button
            key={n}
            type="button"
            role="radio"
            aria-checked={props.value === n}
            onClick={() => props.onChange(n)}
            className={cn(
              'min-h-11 min-w-16 rounded-md border px-4 font-semibold tabular-nums transition-colors',
              props.value === n
                ? 'border-primary bg-primary-soft text-primary-ink'
                : 'border-border-strong bg-surface hover:border-primary',
            )}
          >
            {props.format(n)}
          </button>
        ))}
      </div>
      <p id={helpId} className="text-[14px] text-muted">
        {props.help}
      </p>
    </div>
  );
}

function GuestLine({ visit }: { visit: GuestVisit | null | undefined }) {
  return (
    <p className="flex flex-wrap items-center gap-2 text-[14.5px]">
      <Badge tone="free">
        <UserRound aria-hidden="true" className="size-3.5" /> Guest
      </Badge>
      <span className="text-ink-2">
        {visit && visit.open
          ? `No sign-in needed. ${visit.attemptsLeft} of ${visit.maxAttempts} free attempts left on this visit.`
          : 'No sign-in needed. You get a few free attempts, with free questions only.'}
      </span>
    </p>
  );
}

function GuestUsedUp({ examSlug }: { examSlug: string }) {
  const { signIn } = useAuth();
  return (
    <Alert tone="premium" title="You’ve used this visit’s guest attempts">
      <p>Sign in for free to keep going: you get free attempts of every exam type, and your progress is saved.</p>
      <Button size="sm" className="mt-2" onClick={() => signIn(`/exams/${examSlug}`)}>
        Sign in
      </Button>
    </Alert>
  );
}

function StartError({ error, examSlug }: { error: ApiError; examSlug: string }) {
  const channel = useAttemptChannel();
  if (error.code === 'CONFLICT' && error.problem?.attemptId) {
    return (
      <Alert tone="warning" title="You have a mock exam in progress">
        <p>
          Finish it before starting another.{' '}
          <Link to={channel.attemptPath(error.problem.attemptId)}>Continue your mock exam</Link>
        </p>
      </Alert>
    );
  }
  if (error.code === 'GUEST_LIMIT_REACHED') return <GuestUsedUp examSlug={examSlug} />;
  if (error.code === 'GUEST_SESSION_INVALID') {
    return (
      <Alert tone="warning" title="Your guest visit has ended">
        <p>Press Start again to begin a new visit, or sign in to keep your results.</p>
      </Alert>
    );
  }
  if (error.code === 'FREE_ALLOWANCE_USED' || error.code === 'SUBSCRIPTION_REQUIRED') {
    return (
      <Alert tone="premium" title="Premium needed">
        <p>{error.message}</p>
      </Alert>
    );
  }
  if (error.code === 'EXAM_UNAVAILABLE') {
    return (
      <Alert tone="error" title="This exam isn’t available">
        <p>
          <Link to={`/exams/${examSlug}`}>Back to the exam</Link>
        </p>
      </Alert>
    );
  }
  return (
    <Alert tone="error" title="We couldn’t start that">
      <p>{error.problem?.errors?.[0]?.message ?? error.message}</p>
    </Alert>
  );
}
