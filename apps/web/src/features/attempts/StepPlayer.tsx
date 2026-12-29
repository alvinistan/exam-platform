import { useEffect, useRef, useState, type ReactNode } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ArrowRight, CircleCheck, CircleX } from 'lucide-react';
import { Alert, Badge, Button, Card, Dialog } from '@/components/ui';
import { modeLabels } from '@/features/exams/api';
import { formatDuration } from '@/features/exams/format';
import { QuestionView } from '@/features/questions/QuestionView';
import { ApiError } from '@/lib/api/problem';
import { attemptKeys, saveAnswer, submitAttempt, type Attempt, type AttemptQuestion } from './api';
import { useAttemptChannel } from './channel';
import { difficultyLabels, levelLabels } from './modes';
import { Countdown } from './Countdown';
import { toViewQuestion, useQuestionTimer, useSaveQueue, useSecondsLeft } from './hooks';


/**
 * Practice, Adaptive, and a Mock exam set up for instant answers: one question at a time. The student chooses, then
 * presses "Check answer" (owner decision, 29 Dec 2026: a tap alone no longer answers). The server checks it; right or
 * wrong, the correct answer and the explanation stay until the student presses "Next question".
 */
export function StepPlayer({ attempt }: { attempt: Attempt }) {
  const queryClient = useQueryClient();
  const channel = useAttemptChannel();
  // An Adaptive exam gets each question after the previous answer, so fewer than planned may be here yet.
  const total = Math.max(attempt.plannedCount, attempt.questions.length);
  const adaptive = attempt.mode === 'USER_FRIENDLY';
  const firstOpen = attempt.questions.findIndex((q) => !q.review);
  const [index, setIndex] = useState(firstOpen === -1 ? attempt.questions.length - 1 : firstOpen);
  const [confirming, setConfirming] = useState(false);
  // Choices not checked yet, by question, so looking at another question doesn't lose them.
  const [drafts, setDrafts] = useState<Record<number, string[]>>({});
  const question = attempt.questions[index] ?? attempt.questions[0];
  const secondsLeft = useSecondsLeft(attempt);
  const takeTime = useQuestionTimer(index);

  const replace = (updated: AttemptQuestion) =>
    queryClient.setQueryData<Attempt>(attemptKeys.one(attempt.id), (old) =>
      old ? { ...old, questions: old.questions.map((q) => (q.position === updated.position ? updated : q)) } : old,
    );

  const queue = useSaveQueue();
  // Questions whose answer is on its way or checked: each is sent once, however fast the button is tapped.
  const sent = useRef(new Set<number>());
  const check = useMutation({
    mutationFn: (selected: string[]) => {
      const position = question?.position ?? 1;
      const body = { selected, timeSpentMs: takeTime() };
      return queue.run(position, () => saveAnswer(attempt.id, position, body, channel)).then((r) => r.reply);
    },
    onSuccess: (updated) => {
      replace(updated);
      // The server has chosen the next question from this answer: fetch it.
      if (adaptive) void queryClient.invalidateQueries({ queryKey: attemptKeys.one(attempt.id) });
    },
    onError: (e) => {
      sent.current.clear(); // not checked: the student may send it again
      if (e instanceof ApiError && (e.code === 'ATTEMPT_EXPIRED' || e.code === 'ATTEMPT_FINISHED')) {
        void queryClient.invalidateQueries({ queryKey: attemptKeys.one(attempt.id) });
      }
    },
  });
  const finish = useMutation({
    // An answer still being checked reaches the server before the attempt is finished.
    mutationFn: async (timeUp: boolean) => {
      // Time ran out on a choice that wasn't checked: send it first. The server takes answers for a few seconds more.
      const draft = question && !question.review ? drafts[question.position] : undefined;
      if (timeUp && question && draft?.length && !sent.current.has(question.position)) {
        const body = { selected: draft, timeSpentMs: takeTime() };
        await queue.run(question.position, () => saveAnswer(attempt.id, question.position, body, channel)).catch(() => undefined);
      }
      await queue.idle();
      return submitAttempt(attempt.id, channel);
    },
    onSuccess: (done) => {
      queryClient.setQueryData(attemptKeys.one(attempt.id), done);
      void queryClient.invalidateQueries({ queryKey: attemptKeys.histories() });
    },
  });

  // Time is up on a timed attempt: hand it in (the server marks what was answered in time).
  const handedIn = useRef(false);
  useEffect(() => {
    if (secondsLeft === 0 && !handedIn.current) {
      handedIn.current = true;
      finish.mutate(true);
    }
  }, [secondsLeft, finish]);

  if (!question) return null;
  const answered = attempt.questions.filter((q) => q.review).length;
  const correct = attempt.questions.filter((q) => q.review?.correct).length;
  const last = index >= total - 1;
  const nextReady = last || attempt.questions[index + 1] !== undefined;
  const unchecked = attempt.questions.filter((q) => !q.review && drafts[q.position]?.length).map((q) => q.position);
  const goNext = () => {
    if (last) setConfirming(true);
    else if (nextReady) setIndex(index + 1);
  };

  return (
    <div className="mx-auto flex max-w-3xl flex-col gap-5 px-4 py-6 sm:px-8 sm:py-8">
      <title>{`${modeLabels[attempt.mode]} · ${attempt.examTitle} · Edubito`}</title>
      <header className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="min-w-0">
            <p className="text-sm font-semibold text-primary-ink">{modeLabels[attempt.mode]}</p>
            <h1 className="truncate text-xl font-extrabold tracking-tight sm:text-2xl">{attempt.examTitle}</h1>
          </div>
          <div className="flex items-center gap-2">
            {secondsLeft !== null && <Countdown seconds={secondsLeft} />}
            <Button variant="secondary" size="sm" onClick={() => setConfirming(true)}>
              Finish
            </Button>
          </div>
        </div>
        <div className="flex flex-wrap items-center justify-between gap-2 text-[14.5px]">
          <span className="font-semibold">
            Question {index + 1} of {total}
          </span>
          <span className="text-muted">
            {correct} correct of {answered} answered
            {attempt.sizeBy === 'TIME' && attempt.requestedMinutes ? ` · planned ${attempt.requestedMinutes} min` : ''}
          </span>
        </div>
        <div
          role="progressbar"
          aria-label="Questions answered"
          aria-valuemin={0}
          aria-valuemax={total}
          aria-valuenow={answered}
          className="h-2 overflow-hidden rounded-full bg-surface-2"
        >
          <div className="h-full rounded-full bg-primary transition-[width]" style={{ width: `${(answered / total) * 100}%` }} />
        </div>
        {attempt.requestedCount !== null && attempt.requestedCount > total && index === 0 && !answered && (
          <Alert tone="info" title={`Only ${total} questions are available for these topics`}>
            <p>You asked for {attempt.requestedCount}. Choose more topics next time for a longer session.</p>
          </Alert>
        )}
      </header>

      <Card className="flex flex-col gap-5 p-5 sm:p-7">
        <div className="flex flex-wrap gap-2">
          <Badge tone="primary">{question.topicTitle}</Badge>
          <Badge>{difficultyLabels[question.difficulty]}</Badge>
          {adaptive && question.level && (
            <span className="self-center text-[13px] text-muted">
              Current practice difficulty: {levelLabels[question.level]}
            </span>
          )}
        </div>
        <QuestionStep
          key={question.position}
          question={question}
          number={index + 1}
          chosen={drafts[question.position] ?? question.selected}
          onChoose={(selected) => setDrafts((d) => ({ ...d, [question.position]: selected }))}
          busy={check.isPending}
          timed={secondsLeft !== null}
          onCheck={(selected) => {
            if (sent.current.has(question.position)) return;
            sent.current.add(question.position);
            check.mutate(selected);
          }}
          verdict={question.review && <Verdict question={question} />}
        />
        {check.error && !(check.error instanceof ApiError && check.error.code === 'ATTEMPT_EXPIRED') && (
          <Alert tone="error" title="Your answer wasn’t checked">
            <p>
              {check.error instanceof ApiError ? check.error.message : 'Check your connection.'} Your choice is still here; press
              Check answer again.
            </p>
          </Alert>
        )}
        {question.review && (
          <NextStep
            key={`f${question.position}`}
            question={question}
            last={last}
            nextReady={nextReady}
            onNext={goNext}
          />
        )}
      </Card>

      <nav aria-label="Questions" className="flex flex-wrap items-center justify-between gap-3">
        <Button variant="ghost" disabled={index === 0} onClick={() => setIndex(index - 1)}>
          ← Previous
        </Button>
        {!question.review && !last && !adaptive && (
          <Button variant="ghost" onClick={() => setIndex(index + 1)}>
            Skip <ArrowRight aria-hidden="true" className="size-4" />
          </Button>
        )}
      </nav>

      <Dialog
        open={confirming}
        onClose={() => setConfirming(false)}
        title={answered === total ? 'See your results?' : 'Finish this session?'}
        description={
          answered === total
            ? 'Every question is answered.'
            : `${total - answered} question${total - answered === 1 ? ' is' : 's are'} not answered yet and will count as unanswered.`
        }
        footer={
          <>
            <Button variant="secondary" onClick={() => setConfirming(false)}>
              Keep going
            </Button>
            <Button loading={finish.isPending} onClick={() => finish.mutate(false)}>
              See results
            </Button>
          </>
        }
      >
        {unchecked.length > 0 && (
          <Alert tone="warning" title="You chose an answer but didn’t check it">
            <p>
              Question{unchecked.length === 1 ? '' : 's'} {unchecked.join(', ')} will count as unanswered. Keep going to check{' '}
              {unchecked.length === 1 ? 'it' : 'them'} first.
            </p>
          </Alert>
        )}
        {finish.isError && (
          <Alert tone="error" title="That didn’t work">
            <p>Check your connection and try again.</p>
          </Alert>
        )}
      </Dialog>
    </div>
  );
}

function QuestionStep(props: {
  question: AttemptQuestion;
  number: number;
  chosen: string[];
  onChoose: (selected: string[]) => void;
  busy: boolean;
  timed: boolean;
  onCheck: (selected: string[]) => void;
  verdict: ReactNode;
}) {
  const { question, chosen } = props;
  const reviewed = question.review !== null;
  return (
    <div className="flex flex-col gap-4">
      <QuestionView
        question={toViewQuestion(question)}
        mode={reviewed ? 'review' : 'answering'}
        selected={reviewed ? question.selected : chosen}
        number={props.number}
        onSelect={(labels) => {
          if (!props.busy) props.onChoose(labels);
        }}
        verdict={props.verdict}
      />
      {!reviewed && (
        <div className="flex flex-wrap items-center gap-x-4 gap-y-2">
          <Button loading={props.busy} disabled={chosen.length === 0} onClick={() => props.onCheck(chosen)}>
            Check answer
          </Button>
          {chosen.length === 0 && <span className="text-[14px] text-muted">Choose an answer, then check it.</span>}
          {props.timed && chosen.length > 0 && !props.busy && (
            <span className="text-[14px] text-muted">You can change it until you check it.</span>
          )}
        </div>
      )}
    </div>
  );
}

/** Right or wrong, in words, right under the options. */
function Verdict({ question }: { question: AttemptQuestion }) {
  const review = question.review;
  const ref = useRef<HTMLDivElement>(null);
  // Bring the result into view without jumping past it to the button below the explanation.
  useEffect(() => {
    ref.current?.scrollIntoView?.({ block: 'nearest' });
  }, []);
  if (!review) return null;
  return (
    <div ref={ref} className="scroll-m-6">
      {review.correct ? (
        <p className="flex items-center gap-2 text-lg font-bold text-success-ink">
          <CircleCheck aria-hidden="true" className="size-6 flex-none" /> Correct
        </p>
      ) : (
        <p className="flex items-center gap-2 text-lg font-bold text-danger-ink">
          <CircleX aria-hidden="true" className="size-6 flex-none" /> Incorrect. The answer is {review.correctLabels.join(' and ')}.
        </p>
      )}
    </div>
  );
}

function NextStep({
  question,
  last,
  nextReady,
  onNext,
}: {
  question: AttemptQuestion;
  last: boolean;
  /** False while an Adaptive session's next question is still being chosen. */
  nextReady: boolean;
  onNext: () => void;
}) {
  const review = question.review;
  const nextRef = useRef<HTMLButtonElement>(null);
  // The student moves on when they're ready. Enter continues, but the page stays where the result is.
  useEffect(() => {
    nextRef.current?.focus({ preventScroll: true });
  }, []);
  if (!review) return null;
  return (
    <div className="flex flex-wrap items-center gap-3 border-t border-border pt-4">
      <p role="status" className="sr-only">
        {review.correct ? 'Correct.' : `Incorrect. The answer is ${review.correctLabels.join(' and ')}.`}
        {!nextReady && ' Choosing your next question.'}
      </p>
      <Button ref={nextRef} onClick={onNext} loading={!nextReady}>
        {last ? 'See results' : 'Next question'} <ArrowRight aria-hidden="true" className="size-4" />
      </Button>
      {!nextReady && <span className="text-[14px] text-muted">Choosing your next question…</span>}
      {question.estSeconds > 0 && nextReady && (
        <span className="text-[14px] text-muted">Usually takes about {formatDuration(question.estSeconds)}</span>
      )}
    </div>
  );
}
