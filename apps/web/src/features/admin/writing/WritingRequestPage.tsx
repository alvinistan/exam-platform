import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Ban, Gavel, Library, RotateCcw, Send, ShieldCheck, Square } from 'lucide-react';
import { Alert, Badge, Button, Card, Dialog, ErrorState, Skeleton, TextAreaField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import {
  BANK_LABEL,
  STATUS,
  TARGET_REASON,
  cancelJob,
  fetchFigure,
  pages,
  reviewQuestion,
  useBankStatus,
  useRequest,
  writingKeys,
  type CheckInput,
  type CheckStatus,
  type Detail,
  type SendResult,
  type WrittenQuestion,
} from './api';
import { CheckDialog, CheckResult, DecideDialog } from './CheckParts';
import { SendDialog } from './SendParts';
import { useBlobUrl } from '@/lib/useBlobUrl';

const LETTERS = ['A', 'B', 'C', 'D', 'E'];

const message = (e: unknown) =>
  e instanceof ApiError ? (e.problem?.errors?.[0]?.message ?? e.problem?.detail ?? e.message) : 'That didn’t work. Try again.';

/** One writing request: progress, the evidence used, and the questions written. */
export function WritingRequestPage() {
  const { requestId = '' } = useParams();
  const detail = useRequest(requestId);
  const queryClient = useQueryClient();
  const [rejecting, setRejecting] = useState<WrittenQuestion | null>(null);
  const [deciding, setDeciding] = useState<WrittenQuestion | null>(null);
  const [checking, setChecking] = useState<{ input: CheckInput; title: string } | null>(null);
  const [sending, setSending] = useState(false);
  const [sendResult, setSendResult] = useState<SendResult>();
  const bankStatus = useBankStatus();
  const [error, setError] = useState<string>();
  const cancel = useMutation({
    mutationFn: (jobId: string) => cancelJob(jobId),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: writingKeys.all }),
    onError: (e) => setError(message(e)),
  });
  const restore = useMutation({
    mutationFn: (q: WrittenQuestion) => reviewQuestion(q, 'DRAFT', null),
    onSuccess: (d) => queryClient.setQueryData(writingKeys.detail(requestId), d),
    onError: (e) => setError(message(e)),
  });

  if (detail.isPending) return <Skeleton className="h-96" />;
  if (detail.isError) return <ErrorState onRetry={() => void detail.refetch()} />;
  const { request: r, questions } = detail.data;
  const busy = r.status === 'QUEUED' || r.status === 'RUNNING';
  const checkBusy = r.check.status === 'QUEUED' || r.check.status === 'RUNNING';
  const drafts = questions.filter((q) => q.status === 'DRAFT');
  const unchecked = drafts.filter((q) => !q.check).length;
  const tally = drafts.reduce<Partial<Record<CheckStatus, number>>>((t, q) => {
    if (q.check) t[q.check.status] = (t[q.check.status] ?? 0) + 1;
    return t;
  }, {});
  const ready = drafts.filter((q) => q.sendBlocker === null);
  const sent = questions.filter((q) => q.status === 'SENT');
  const saved = (d: Detail) => {
    queryClient.setQueryData(writingKeys.detail(requestId), d);
    void queryClient.invalidateQueries({ queryKey: writingKeys.list() });
  };

  return (
    <div className="flex flex-col gap-6">
      <div>
        <p className="text-[14px]">
          <Link to="/admin/ai/writing">AI question writing</Link>
        </p>
        <h1 className="text-2xl font-extrabold tracking-tight">{r.topic}</h1>
        <p className="mt-1 flex flex-wrap items-center gap-2 text-[14px] text-muted">
          <Badge tone={STATUS[r.status].tone}>{STATUS[r.status].label}</Badge>
          {r.made} of {r.count} written · {r.mode === 'VARIATION' ? 'variations' : r.mode === 'FIGURES' ? 'picture questions from the book’s figures' : 'new questions'} · {r.difficulty.toLowerCase()}
          {r.modelName && ` · ${r.modelName}`}
        </p>
        {r.target && (
          <p className="mt-1 text-[14px] text-ink-2">
            For <strong>{r.target.examTitle}</strong> › <strong>{r.target.topicTitle}</strong> ({TARGET_REASON[r.target.reason]})
          </p>
        )}
      </div>
      {busy && (
        <Alert tone="info" title="Writing">
          <p>This page updates by itself.</p>
          {r.jobId && (
            <Button
              className="mt-2"
              size="sm"
              variant="secondary"
              loading={cancel.isPending}
              onClick={() => cancel.mutate(r.jobId ?? '')}
            >
              <Square aria-hidden="true" className="size-4" /> Stop
            </Button>
          )}
        </Alert>
      )}
      {r.status === 'FAILED' && (
        <Alert tone="error" title="Writing failed">
          {r.error && <p>{r.error}</p>}
        </Alert>
      )}
      {r.warnings.length > 0 && (
        <Alert tone="warning" title="Check these">
          <ul className="list-disc pl-5">
            {r.warnings.map((w) => (
              <li key={w}>{w}</li>
            ))}
          </ul>
        </Alert>
      )}
      {error && <Alert tone="error" title={error} />}

      {!busy && drafts.length > 0 && (
        <section aria-labelledby="answer-check" className="flex flex-col gap-3">
          <Card className="flex flex-col gap-3 p-5">
            <div className="flex flex-wrap items-start justify-between gap-3">
              <div>
                <h2 id="answer-check" className="font-bold">
                  Independent answer check
                </h2>
                <p className="text-[14px] text-muted">
                  {unchecked === drafts.length
                    ? 'Not checked yet.'
                    : [
                        tally.PASS && `${tally.PASS} agree`,
                        tally.PASS_WITH_WARNINGS && `${tally.PASS_WITH_WARNINGS} agree with remarks`,
                        tally.NEEDS_REVIEW && `${tally.NEEDS_REVIEW} disagree`,
                        tally.FAIL && `${tally.FAIL} failed`,
                        tally.INSUFFICIENT_EVIDENCE && `${tally.INSUFFICIENT_EVIDENCE} not enough evidence`,
                        unchecked && `${unchecked} not checked`,
                      ]
                        .filter(Boolean)
                        .join(' · ')}
                </p>
              </div>
              <div className="flex flex-wrap gap-2">
                {unchecked > 0 && (
                  <Button
                    size="sm"
                    disabled={checkBusy}
                    onClick={() => setChecking({ input: { scope: 'UNCHECKED' }, title: 'Check answers' })}
                  >
                    <ShieldCheck aria-hidden="true" className="size-4" /> Check answers ({unchecked})
                  </Button>
                )}
                {unchecked < drafts.length && (
                  <Button
                    size="sm"
                    variant="secondary"
                    disabled={checkBusy}
                    onClick={() => setChecking({ input: { scope: 'ALL' }, title: 'Check all again' })}
                  >
                    Check all again
                  </Button>
                )}
              </div>
            </div>
            {checkBusy && (
              <Alert tone="info" title="Checking answers">
                <p>This page updates by itself.</p>
                {r.check.jobId && (
                  <Button
                    className="mt-2"
                    size="sm"
                    variant="secondary"
                    loading={cancel.isPending}
                    onClick={() => cancel.mutate(r.check.jobId ?? '')}
                  >
                    <Square aria-hidden="true" className="size-4" /> Stop checking
                  </Button>
                )}
              </Alert>
            )}
            {r.check.status === 'FAILED' && (
              <Alert tone="error" title="Checking failed">
                {r.check.error && <p>{r.check.error}</p>}
              </Alert>
            )}
            {r.check.warnings.length > 0 && (
              <Alert tone="warning" title="About the last check">
                <ul className="list-disc pl-5">
                  {r.check.warnings.map((w) => (
                    <li key={w}>{w}</li>
                  ))}
                </ul>
              </Alert>
            )}
          </Card>
        </section>
      )}

      {!busy && (drafts.length > 0 || sent.length > 0) && (
        <section aria-labelledby="to-bank">
          <Card className="flex flex-col gap-3 p-5">
            <div className="flex flex-wrap items-start justify-between gap-3">
              <div>
                <h2 id="to-bank" className="font-bold">
                  Question bank
                </h2>
                <p className="text-[14px] text-muted">
                  {ready.length} ready to send · {sent.length} sent. Ready means checked, and either the checker agreed or an
                  admin decided the answer. A reviewer checks each one in the question bank before it can be published.
                </p>
              </div>
              <Button
                size="sm"
                disabled={ready.length === 0 || bankStatus.data?.configured === false}
                onClick={() => {
                  setSendResult(undefined);
                  setSending(true);
                }}
              >
                <Send aria-hidden="true" className="size-4" /> Send ready questions ({ready.length})
              </Button>
            </div>
            {bankStatus.data?.configured === false && (
              <Alert tone="info" title="Sending isn’t set up on this server">
                Whoever runs the server needs to set KNOWLEDGE_SERVICE_CLIENT_SECRET (see the deployment notes).
              </Alert>
            )}
            {sendResult && (
              <Alert
                tone={sendResult.stoppedBecause ? 'warning' : 'success'}
                title={`${sendResult.sent} sent to the question bank.`}
              >
                {sendResult.stoppedBecause && <p>Stopped: {sendResult.stoppedBecause}</p>}
                {sendResult.skipped.length > 0 && (
                  <ul className="list-disc pl-5">
                    {sendResult.skipped.map((s) => (
                      <li key={s.questionId}>
                        Question {s.position + 1}: {s.reason}
                      </li>
                    ))}
                  </ul>
                )}
                {sendResult.sent > 0 && (
                  <p>
                    <Link to="/review">Open the review queue</Link>
                  </p>
                )}
              </Alert>
            )}
          </Card>
        </section>
      )}

      {r.seed && (
        <Card className="p-5">
          <h2 className="mb-2 font-bold">Variations of</h2>
          <p className="whitespace-pre-line">{r.seed.question}</p>
          <p className="mt-1 text-[14px] text-ink-2">
            {r.seed.options.map((o, i) => `${LETTERS[i]}. ${o}`).join(' · ')} — correct: {r.seed.correct}
          </p>
        </Card>
      )}

      {r.evidence.length > 0 && (
        <Card className="p-5">
          <h2 className="mb-2 font-bold">Evidence given to the writer</h2>
          <ul className="flex flex-wrap gap-2 text-[13.5px]">
            {r.evidence.map((e) => (
              <li key={e.id} className="rounded-md border border-border px-2 py-1">
                <span className="font-semibold">{e.id}</span> <Link to={`/admin/library/${e.materialId}`}>{e.title}</Link>,{' '}
                {pages(e)}
              </li>
            ))}
          </ul>
        </Card>
      )}

      {questions.length > 0 && (
        <section aria-labelledby="written" className="flex flex-col gap-3">
          <h2 id="written" className="text-lg font-bold">
            Questions written
          </h2>
          <p className="text-[14px] text-muted">
            Drafts in the Temporary AI Bank. The answer is the writer’s; it is checked independently before anyone relies on it.
          </p>
          <ol className="flex flex-col gap-3">
            {questions.map((q, i) => (
              <li key={q.id}>
                <Card
                  className={`flex flex-col gap-3 p-5 ${q.status === 'REJECTED' ? 'opacity-70' : ''}`}
                  aria-label={`Question ${i + 1}`}
                >
                  <div className="flex flex-wrap items-start justify-between gap-2">
                    <p className="flex flex-wrap items-center gap-2 text-[13px] text-muted">
                      <span className="text-base font-extrabold text-ink tabular-nums">{i + 1}.</span>
                      <Badge tone={q.status === 'REJECTED' ? 'neutral' : q.status === 'SENT' ? 'free' : 'warning'}>
                        {q.status === 'REJECTED' ? 'Rejected' : q.status === 'SENT' ? 'In the question bank' : 'Draft'}
                      </Badge>
                      {q.difficulty.toLowerCase()}
                    </p>
                    {q.status === 'SENT' ? (
                      q.sentQuestionId && (
                        <Link
                          to={`/review/${q.sentQuestionId}`}
                          className="inline-flex items-center gap-1.5 text-[14px] font-semibold"
                          aria-label={`Open question ${i + 1} in the question bank`}
                        >
                          <Library aria-hidden="true" className="size-4" /> {q.sentBank ? BANK_LABEL[q.sentBank] : 'Open'}
                        </Link>
                      )
                    ) : q.status === 'DRAFT' ? (
                      <Button size="sm" variant="ghost" aria-label={`Reject question ${i + 1}`} onClick={() => setRejecting(q)}>
                        <Ban aria-hidden="true" className="size-4" /> Reject
                      </Button>
                    ) : (
                      <Button
                        size="sm"
                        variant="ghost"
                        aria-label={`Restore question ${i + 1}`}
                        onClick={() => restore.mutate(q)}
                      >
                        <RotateCcw aria-hidden="true" className="size-4" /> Restore
                      </Button>
                    )}
                  </div>
                  <p className="whitespace-pre-line">{q.question}</p>
                  {q.figureId && <FigurePicture figureId={q.figureId} label={`Picture for question ${i + 1}`} />}
                  <ul className="grid gap-1 sm:grid-cols-2">
                    {q.options.map((o, j) => {
                      const correct = q.correct === LETTERS[j];
                      const checker = !correct && q.check?.checkerAnswer === LETTERS[j];
                      return (
                        <li
                          key={j}
                          className={`rounded-md border px-3 py-1.5 text-[14.5px] ${correct ? 'border-success bg-success-soft' : checker ? 'border-danger border-dashed' : 'border-border'}`}
                        >
                          <span className="mr-2 font-bold">{LETTERS[j]}</span>
                          {o}
                          {correct && (
                            <span className="sr-only">
                              {q.answerSource === 'ADMIN' ? ' (answer decided by an admin)' : ' (proposed answer)'}
                            </span>
                          )}
                          {checker && <span className="ml-1 text-[12.5px] text-danger-ink">(checker’s answer)</span>}
                        </li>
                      );
                    })}
                  </ul>
                  <details className="text-[14px]">
                    <summary className="cursor-pointer font-semibold">Explanation and sources</summary>
                    <p className="mt-2 whitespace-pre-line text-ink-2">{q.explanation}</p>
                    {q.keyPoints.length > 0 && (
                      <ul className="mt-2 list-disc pl-5 text-ink-2">
                        {q.keyPoints.map((k) => (
                          <li key={k}>{k}</li>
                        ))}
                      </ul>
                    )}
                    <p className="mt-2 text-muted">
                      From:{' '}
                      {q.evidence.map((e, k) => (
                        <span key={e.id}>
                          {k > 0 && '; '}
                          {e.title}, {pages(e)}
                        </span>
                      ))}
                    </p>
                  </details>
                  {q.warnings.length > 0 && (
                    <ul className="list-disc pl-5 text-[13px] text-warning-ink">
                      {q.warnings.map((w) => (
                        <li key={w}>{w}</li>
                      ))}
                    </ul>
                  )}
                  {q.answerSource === 'ADMIN' && (
                    <p className="text-[13px] text-ink-2">Answer decided by an admin{q.answerNote ? `: ${q.answerNote}` : '.'}</p>
                  )}
                  {q.check && q.status === 'DRAFT' && <CheckResult check={q.check} correct={q.correct} />}
                  {q.status === 'DRAFT' && q.check && (
                    <div className="flex flex-wrap gap-2">
                      {(q.check?.status === 'NEEDS_REVIEW' || q.check?.status === 'INSUFFICIENT_EVIDENCE') &&
                        q.answerSource === 'WRITER' && (
                          <Button size="sm" aria-label={`Decide the answer of question ${i + 1}`} onClick={() => setDeciding(q)}>
                            <Gavel aria-hidden="true" className="size-4" /> Decide the answer
                          </Button>
                        )}
                      {q.check && (
                        <Button
                          size="sm"
                          variant="ghost"
                          aria-label={`Check question ${i + 1} again`}
                          disabled={checkBusy}
                          onClick={() =>
                            setChecking({
                              input: { scope: 'QUESTION', questionId: q.id },
                              title: `Check question ${i + 1} again`,
                            })
                          }
                        >
                          <ShieldCheck aria-hidden="true" className="size-4" /> Check again
                        </Button>
                      )}
                    </div>
                  )}
                  {q.status === 'DRAFT' && q.check && q.sendBlocker && (
                    <p className="text-[13px] text-muted">Not ready for the question bank: {q.sendBlocker}</p>
                  )}
                  {q.reviewNote && <p className="text-[13px] text-muted">Rejected: {q.reviewNote}</p>}
                </Card>
              </li>
            ))}
          </ol>
        </section>
      )}
      {sending && (
        <SendDialog
          requestId={requestId}
          topic={r.topic}
          targetTopicId={r.target?.topicId}
          ready={ready}
          onClose={() => setSending(false)}
          onSent={(res) => {
            saved(res.detail);
            setSendResult(res);
            setSending(false);
          }}
        />
      )}
      {checking && (
        <CheckDialog
          requestId={requestId}
          input={checking.input}
          title={checking.title}
          onClose={() => setChecking(null)}
          onStarted={(d) => {
            saved(d);
            setChecking(null);
          }}
        />
      )}
      {deciding && (
        <DecideDialog
          question={deciding}
          onClose={() => setDeciding(null)}
          onDone={(d) => {
            saved(d);
            setDeciding(null);
          }}
        />
      )}
      {rejecting && (
        <RejectDialog
          question={rejecting}
          onClose={() => setRejecting(null)}
          onDone={(d) => {
            saved(d);
            setRejecting(null);
          }}
        />
      )}
    </div>
  );
}

function RejectDialog({
  question,
  onClose,
  onDone,
}: {
  question: WrittenQuestion;
  onClose: () => void;
  onDone: (d: Awaited<ReturnType<typeof reviewQuestion>>) => void;
}) {
  const [note, setNote] = useState('');
  const [error, setError] = useState<string>();
  const save = useMutation({
    mutationFn: () => reviewQuestion(question, 'REJECTED', note.trim()),
    onSuccess: onDone,
    onError: (e) => setError(message(e)),
  });
  return (
    <Dialog
      open
      onClose={onClose}
      title="Reject this question"
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button
            loading={save.isPending}
            onClick={() => {
              if (!note.trim()) {
                setError('Say why, so the writing can be improved.');
                return;
              }
              save.mutate();
            }}
          >
            Reject
          </Button>
        </>
      }
    >
      <TextAreaField
        label="Reason"
        rows={3}
        maxLength={1000}
        value={note}
        error={error}
        onChange={(e) => setNote(e.target.value)}
      />
    </Dialog>
  );
}

/** The book figure a picture question shows (students see it with the question once it's in the bank). */
function FigurePicture({ figureId, label }: { figureId: string; label: string }) {
  const picture = useBlobUrl(() => fetchFigure(figureId), figureId);
  if (picture.failed) return <p className="text-[13px] text-danger-ink">The figure’s picture couldn’t be loaded.</p>;
  if (!picture.url) return <Skeleton className="h-40 w-64" />;
  return <img src={picture.url} alt={label} className="max-h-72 w-auto self-start rounded-lg border border-line bg-white" />;
}
