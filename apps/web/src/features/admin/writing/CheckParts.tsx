import { useEffect, useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { CircleCheck, CircleX, Quote } from 'lucide-react';
import { Alert, Badge, Button, Dialog, TextAreaField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import {
  CHECK,
  decideAnswer,
  money,
  previewCheck,
  startCheck,
  type Check,
  type CheckInput,
  type CheckPreview,
  type Detail,
  type WrittenQuestion,
} from './api';

const LETTERS = ['A', 'B', 'C', 'D', 'E'];

const message = (e: unknown) =>
  e instanceof ApiError ? (e.problem?.errors?.[0]?.message ?? e.problem?.detail ?? e.message) : 'That didn’t work. Try again.';

/** Checks the cost as soon as it opens; checking can start only when nothing blocks it. */
export function CheckDialog({
  requestId,
  input,
  title,
  onClose,
  onStarted,
}: {
  requestId: string;
  input: CheckInput;
  title: string;
  onClose: () => void;
  onStarted: (d: Detail) => void;
}) {
  const [preview, setPreview] = useState<CheckPreview>();
  const [error, setError] = useState<string>();
  const check = useMutation({
    mutationFn: () => previewCheck(requestId, input),
    onSuccess: setPreview,
    onError: (e) => setError(message(e)),
  });
  const start = useMutation({
    mutationFn: () => startCheck(requestId, input),
    onSuccess: onStarted,
    onError: (e) => setError(message(e)),
  });
  const { mutate } = check;
  useEffect(() => mutate(), [mutate]);
  const p = preview;

  return (
    <Dialog
      open
      onClose={onClose}
      title={title}
      description="A different AI model answers each question without seeing the proposed answer. Nothing is sent until you start."
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button disabled={!p || !!p.blockedReason} loading={start.isPending} onClick={() => start.mutate()}>
            Start checking
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3 text-[14px]">
        {error && <Alert tone="error" title={error} />}
        {check.isPending && <p className="text-muted">Working out the cost…</p>}
        {p && (
          <section aria-label="Cost check" className="flex flex-col gap-2 rounded-md bg-surface-2 p-4">
            {p.blockedReason && <Alert tone="warning" title={p.blockedReason} />}
            <p>
              <strong>Checking model:</strong> {p.model ?? 'none chosen'}
              {p.free ? ' (free)' : ''}
            </p>
            <p>
              <strong>
                {p.questions} {p.questions === 1 ? 'question' : 'questions'}, about {money(p.costUsd)}
              </strong>{' '}
              ({p.tokensIn.toLocaleString()} tokens in, up to {p.tokensOut.toLocaleString()} out).
              {!p.free &&
                p.model &&
                ` Left this month: ${money(p.monthLeftUsd)}; today: ${money(p.dayLeftUsd)}; per job: ${money(p.jobLimitUsd)}.`}
            </p>
          </section>
        )}
      </div>
    </Dialog>
  );
}

/** The newest check of a question: status, the checker's answer, why, and its proof from the pages. */
export function CheckResult({ check: c, correct }: { check: Check; correct: string }) {
  const differs = c.checkerAnswer !== null && c.checkerAnswer !== correct;
  return (
    <div className="flex flex-col gap-2 rounded-md border border-border p-3 text-[13.5px]">
      <p className="flex flex-wrap items-center gap-2">
        <Badge tone={CHECK[c.status].tone}>{CHECK[c.status].label}</Badge>
        <span className="text-muted">
          by {c.modelName}
          {c.sameProvider ? ' (same provider as the writer, allowed in AI settings)' : ''}
        </span>
      </p>
      {c.checkerAnswer === null ? (
        <p>The checker gave no answer.</p>
      ) : (
        <p>
          The checker’s own answer: <strong>{c.checkerAnswer}</strong>
          {differs ? ` (the question says ${correct})` : ''}
          {c.confidence && <span className="text-muted"> · {c.confidence.toLowerCase()} confidence</span>}
        </p>
      )}
      {c.reasons.length > 0 && (
        <ul className="list-disc pl-5">
          {c.reasons.map((r) => (
            <li key={r}>{r}</li>
          ))}
        </ul>
      )}
      {c.issues.some((i) => i.note) && (
        <ul className="list-disc pl-5 text-ink-2">
          {c.issues
            .filter((i) => i.note)
            .map((i, k) => (
              <li key={k}>{i.note}</li>
            ))}
        </ul>
      )}
      {c.quote && (
        <figure className="flex gap-2 text-ink-2">
          <Quote aria-hidden="true" className="mt-0.5 size-4 shrink-0" />
          <div>
            <blockquote className="italic">{c.quote}</blockquote>
            <figcaption className="mt-0.5 flex items-center gap-1 text-[12.5px] not-italic">
              {c.quoteFound ? (
                <>
                  <CircleCheck aria-hidden="true" className="size-3.5 text-success" /> Found in the cited pages
                </>
              ) : (
                <>
                  <CircleX aria-hidden="true" className="size-3.5 text-danger" /> Not found word for word in the cited pages
                </>
              )}
            </figcaption>
          </div>
        </figure>
      )}
    </div>
  );
}

/** The admin settles the answer, for example after the two models disagree. */
export function DecideDialog({
  question: q,
  onClose,
  onDone,
}: {
  question: WrittenQuestion;
  onClose: () => void;
  onDone: (d: Detail) => void;
}) {
  const [correct, setCorrect] = useState(q.correct);
  const [note, setNote] = useState('');
  const [error, setError] = useState<string>();
  const save = useMutation({
    mutationFn: () => decideAnswer(q, correct, note.trim() || null),
    onSuccess: onDone,
    onError: (e) => setError(message(e)),
  });
  return (
    <Dialog
      open
      onClose={onClose}
      title="Decide the answer"
      description="Check the cited pages, then choose the correct option. Your decision is recorded as the admin’s."
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button loading={save.isPending} onClick={() => save.mutate()}>
            Save the answer
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-4">
        {error && <Alert tone="error" title={error} />}
        <p className="whitespace-pre-line">{q.question}</p>
        <fieldset className="flex flex-col gap-2">
          <legend className="pb-1 text-sm font-semibold text-ink">Correct option</legend>
          {q.options.map((o, i) => {
            const letter = LETTERS[i] ?? String(i + 1);
            const tags = [
              letter === q.correct ? 'the writer’s answer' : null,
              letter === q.check?.checkerAnswer ? 'the checker’s answer' : null,
            ].filter(Boolean);
            return (
              <label key={letter} className="flex items-start gap-2 text-[14.5px]">
                <input
                  type="radio"
                  name="correct"
                  className="mt-1"
                  checked={correct === letter}
                  onChange={() => setCorrect(letter)}
                />
                <span>
                  <strong>{letter}</strong> {o}
                  {tags.length > 0 && <span className="text-muted">{` (${tags.join(', ')})`}</span>}
                </span>
              </label>
            );
          })}
        </fieldset>
        <TextAreaField
          label="Note (optional)"
          help="For example, the page that settles it."
          rows={2}
          maxLength={1000}
          value={note}
          onChange={(e) => setNote(e.target.value)}
        />
      </div>
    </Dialog>
  );
}
