import { useState, type ReactNode } from 'react';
import { Link } from 'react-router';
import { CircleCheck, CircleMinus, CircleX, Clock, RotateCcw, Target } from 'lucide-react';
import { Alert, Badge, Button, Card, buttonClasses } from '@/components/ui';
import { modeLabels } from '@/features/exams/api';
import { formatDuration } from '@/features/exams/format';
import { QuestionView } from '@/features/questions/QuestionView';
import { cn } from '@/lib/cn';
import type { Attempt, AttemptQuestion, TopicResult } from './api';
import { difficultyLabels } from './modes';
import { useAttemptChannel } from './channel';
import { useAuth } from '@/lib/auth/AuthContext';
import { toViewQuestion } from './hooks';

type Filter = 'ALL' | 'INCORRECT' | 'UNANSWERED' | 'CORRECT';

const filterLabels: Record<Filter, string> = {
  ALL: 'All',
  INCORRECT: 'Incorrect',
  UNANSWERED: 'Unanswered',
  CORRECT: 'Correct',
};

const outcome = (q: AttemptQuestion): Exclude<Filter, 'ALL'> =>
  q.review?.correct === true ? 'CORRECT' : q.review?.correct === false ? 'INCORRECT' : 'UNANSWERED';

/** Topics under this share correct are worth revisiting, once enough of their questions were answered to say so. */
const WEAK_BELOW = 50;
const ENOUGH_ANSWERS = 3;
const enough = (t: TopicResult) => t.correct + t.incorrect >= ENOUGH_ANSWERS;

/** The result of a finished attempt: score, per-topic breakdown, and every question with its answer and explanation. */
export function ResultView({ attempt }: { attempt: Attempt }) {
  const channel = useAttemptChannel();
  const { signIn } = useAuth();
  const result = attempt.result;
  const [filter, setFilter] = useState<Filter>('ALL');
  if (!result) return null;
  const shown = attempt.questions.filter((q) => filter === 'ALL' || outcome(q) === filter);
  const counts: Record<Filter, number> = {
    ALL: attempt.questions.length,
    INCORRECT: result.incorrect,
    UNANSWERED: result.unanswered,
    CORRECT: result.correct,
  };
  const weak = result.byTopic.filter((t) => enough(t) && t.percent < WEAK_BELOW);
  const total = attempt.questions.length;
  // One mark a question and nothing taken off: the count says it all.
  const plainMarks = result.maxScore === total && result.score === result.correct;
  const start = channel.startPath(attempt.examSlug, attempt.mode);

  return (
    <div className="mx-auto flex max-w-4xl flex-col gap-6 px-4 py-8 sm:px-8 sm:py-10">
      <title>{`Result · ${attempt.examTitle} · Edubito`}</title>
      <header className="flex flex-col gap-1">
        <p className="text-sm font-semibold text-primary-ink">
          {modeLabels[attempt.mode]} · <Link to={`/exams/${attempt.examSlug}`}>{attempt.examTitle}</Link>
        </p>
        <h1 className="text-3xl font-extrabold tracking-tight">Session results</h1>
      </header>

      {attempt.finishReason === 'EXPIRED' && (
        <Alert tone="warning" title="Time ran out">
          <p>The answers you gave in time were marked.</p>
        </Alert>
      )}
      {attempt.finishReason === 'ABANDONED' && (
        <Alert tone="info" title="This session was closed after a day without activity">
          <p>The answers you gave were marked.</p>
        </Alert>
      )}

      <Card className="grid grid-cols-1 gap-6 p-6 sm:grid-cols-[auto_1fr] sm:items-center sm:p-8">
        <div className="flex flex-col items-center gap-1 text-center sm:pr-6">
          <ScoreRing percent={result.percent} />
          {result.passed !== null && (
            <Badge tone={result.passed ? 'free' : 'danger'} className="mt-2 whitespace-normal">
              {result.passed ? 'Reached' : 'Below'} this session’s pass mark ({result.passMarkPct}%)
            </Badge>
          )}
        </div>
        <div className="flex flex-col gap-4">
          <p className="text-xl font-bold">
            {result.correct} of {total} correct
          </p>
          <dl className="grid gap-4 grid-cols-[repeat(auto-fit,minmax(min(6.5rem,100%),1fr))] sm:grid-cols-4">
            <Stat
              icon={<CircleCheck aria-hidden="true" className="size-5 text-success" />}
              label="Correct"
              value={result.correct}
            />
            <Stat icon={<CircleX aria-hidden="true" className="size-5 text-danger" />} label="Incorrect" value={result.incorrect} />
            <Stat
              icon={<CircleMinus aria-hidden="true" className="size-5 text-subtle" />}
              label="Unanswered"
              value={result.unanswered}
            />
            <Stat
              icon={<Clock aria-hidden="true" className="size-5 text-muted" />}
              label="Time"
              value={formatDuration(result.durationSeconds)}
            />
          </dl>
          {!plainMarks && (
            <p className="text-[15px] text-ink-2">
              Marks: {formatScore(result.score)} out of {formatScore(result.maxScore)}
            </p>
          )}
        </div>
      </Card>

      <section aria-labelledby="topics-heading" className="flex flex-col gap-3">
        <h2 id="topics-heading" className="text-xl font-bold">
          Performance by topic
        </h2>
        {weak.length > 0 ? (
          <p className="text-ink-2">
            <strong>Topics to revisit:</strong> {weak.map((t) => `${t.title} (${t.correct} of ${t.total} correct)`).join(', ')}.
          </p>
        ) : result.incorrect === 0 && result.unanswered === 0 ? (
          <p className="text-ink-2">Every answer was correct. Try more questions, or choose another topic.</p>
        ) : null}
        <Card className="flex flex-col divide-y divide-border">
          {result.byTopic.map((t) => (
            <TopicRow key={t.topicId} topic={t} />
          ))}
        </Card>
      </section>

      {channel.guest && (
        <Alert tone="info" title="You’re trying this as a guest">
          <p>
            This result is kept for a few days, on this device only. Sign in to save your progress, see your weak topics
            over time and get questions chosen for you.
          </p>
        </Alert>
      )}

      <div className="flex flex-wrap gap-3">
        {weak.length > 0 && attempt.topics.length > 1 && (
          <Link to={`${start}?topics=${weak.map((t) => t.topicId).join(',')}`} className={buttonClasses('primary')}>
            <Target aria-hidden="true" className="size-4" /> Practise {weak.length === 1 ? 'this topic' : 'these topics'} again
          </Link>
        )}
        <Link to={start} className={buttonClasses(weak.length > 0 && attempt.topics.length > 1 ? 'secondary' : 'primary')}>
          <RotateCcw aria-hidden="true" className="size-4" /> Start another session
        </Link>
        <Link to={`/exams/${attempt.examSlug}`} className={buttonClasses('secondary')}>
          Back to the exam
        </Link>
        {channel.guest ? (
          <Button variant="ghost" onClick={() => signIn(`/exams/${attempt.examSlug}`)}>
            Sign in to save your progress
          </Button>
        ) : (
          <Link to={`/progress?exam=${attempt.examId}`} className={buttonClasses('ghost')}>
            My progress
          </Link>
        )}
      </div>

      <section aria-labelledby="review-heading" className="flex flex-col gap-4">
        <h2 id="review-heading" className="text-xl font-bold">
          Review answers
        </h2>
        <div role="tablist" aria-label="Show" className="flex flex-wrap gap-2">
          {(Object.keys(filterLabels) as Filter[]).map((f) => (
            <button
              key={f}
              type="button"
              role="tab"
              aria-selected={filter === f}
              onClick={() => setFilter(f)}
              className={cn(
                'min-h-10 rounded-full border px-4 text-[14.5px] font-semibold transition-colors',
                filter === f ? 'border-primary bg-primary text-white' : 'border-border-strong bg-surface hover:border-primary',
              )}
            >
              {filterLabels[f]} ({counts[f]})
            </button>
          ))}
        </div>
        {shown.length === 0 ? (
          <p className="text-muted">No questions here.</p>
        ) : (
          <ol className="flex flex-col gap-4">
            {shown.map((q) => (
              <li key={q.position}>
                <Card className="flex flex-col gap-4 p-5 sm:p-6">
                  <div className="flex flex-wrap items-center gap-2">
                    <OutcomeBadge q={q} />
                    <Badge tone="primary">{q.topicTitle}</Badge>
                    <Badge>{difficultyLabels[q.difficulty]}</Badge>
                  </div>
                  <QuestionView question={toViewQuestion(q)} mode="review" selected={q.selected} number={q.position} />
                </Card>
              </li>
            ))}
          </ol>
        )}
      </section>
    </div>
  );
}

const formatScore = (n: number) => (Number.isInteger(n) ? String(n) : n.toFixed(2));

function Stat({ icon, label, value }: { icon: ReactNode; label: string; value: number | string }) {
  return (
    <div className="flex flex-col gap-1">
      <dt className="flex items-center gap-1.5 text-[14px] text-muted">
        {icon}
        {label}
      </dt>
      <dd className="text-2xl font-extrabold tabular-nums">{value}</dd>
    </div>
  );
}

function ScoreRing({ percent }: { percent: number }) {
  const r = 52;
  const c = 2 * Math.PI * r;
  return (
    <div className="relative size-36">
      <svg viewBox="0 0 120 120" className="size-36 -rotate-90" aria-hidden="true">
        <circle cx="60" cy="60" r={r} fill="none" stroke="var(--color-surface-2)" strokeWidth="12" />
        <circle
          cx="60"
          cy="60"
          r={r}
          fill="none"
          stroke="var(--color-primary)"
          strokeWidth="12"
          strokeLinecap="round"
          strokeDasharray={`${(c * percent) / 100} ${c}`}
        />
      </svg>
      <p className="absolute inset-0 flex flex-col items-center justify-center">
        <span className="text-4xl font-extrabold tabular-nums">{percent}%</span>
        <span className="text-[13px] text-muted">score</span>
      </p>
    </div>
  );
}

function TopicRow({ topic }: { topic: TopicResult }) {
  const judged = enough(topic);
  const weak = judged && topic.percent < WEAK_BELOW;
  return (
    <div className="grid gap-2 px-5 py-3.5 sm:grid-cols-[minmax(160px,1fr)_2fr_auto_auto] sm:items-center sm:gap-4">
      <span className="font-semibold">{topic.title}</span>
      <div
        role="meter"
        aria-label={`${topic.title}: ${topic.correct} of ${topic.total} correct`}
        aria-valuemin={0}
        aria-valuemax={100}
        aria-valuenow={topic.percent}
        className="h-2.5 overflow-hidden rounded-full bg-surface-2"
      >
        <div className={cn('h-full rounded-full', !judged ? 'bg-subtle' : weak ? 'bg-warning' : 'bg-success')} style={{ width: `${topic.percent}%` }} />
      </div>
      <span className="flex items-center gap-2 text-[14.5px] tabular-nums">
        {topic.correct} of {topic.total}
        {weak && <Badge tone="warning">Revisit</Badge>}
      </span>
      {topic.level && (
        <span className="text-[13.5px] text-muted">
          Current practice difficulty: <strong className="text-ink">{topic.levelLabel}</strong>
        </span>
      )}
      {!judged && <p className="text-[13.5px] text-muted sm:col-span-full">More practice is needed to assess this topic.</p>}
    </div>
  );
}

function OutcomeBadge({ q }: { q: AttemptQuestion }) {
  const o = outcome(q);
  if (o === 'CORRECT')
    return (
      <Badge tone="free">
        <CircleCheck aria-hidden="true" className="size-3.5" /> Correct
      </Badge>
    );
  if (o === 'INCORRECT')
    return (
      <Badge tone="danger">
        <CircleX aria-hidden="true" className="size-3.5" /> Incorrect
      </Badge>
    );
  return (
    <Badge>
      <CircleMinus aria-hidden="true" className="size-3.5" /> Unanswered
    </Badge>
  );
}
