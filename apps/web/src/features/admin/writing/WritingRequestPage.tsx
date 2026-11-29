import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Ban, RotateCcw, Square } from 'lucide-react';
import { Alert, Badge, Button, Card, Dialog, ErrorState, Skeleton, TextAreaField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { STATUS, cancelJob, pages, reviewQuestion, useRequest, writingKeys, type WrittenQuestion } from './api';

const LETTERS = ['A', 'B', 'C', 'D', 'E'];

const message = (e: unknown) =>
  e instanceof ApiError ? (e.problem?.errors?.[0]?.message ?? e.problem?.detail ?? e.message) : 'That didn’t work. Try again.';

/** One writing request: progress, the evidence used, and the questions written. */
export function WritingRequestPage() {
  const { requestId = '' } = useParams();
  const detail = useRequest(requestId);
  const queryClient = useQueryClient();
  const [rejecting, setRejecting] = useState<WrittenQuestion | null>(null);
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

  return (
    <div className="flex flex-col gap-6">
      <div>
        <p className="text-[14px]">
          <Link to="/admin/ai/writing">AI question writing</Link>
        </p>
        <h1 className="text-2xl font-extrabold tracking-tight">{r.topic}</h1>
        <p className="mt-1 flex flex-wrap items-center gap-2 text-[14px] text-muted">
          <Badge tone={STATUS[r.status].tone}>{STATUS[r.status].label}</Badge>
          {r.made} of {r.count} written · {r.mode === 'VARIATION' ? 'variations' : 'new questions'} · {r.difficulty.toLowerCase()}
          {r.modelName && ` · ${r.modelName}`}
        </p>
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
                      <Badge tone={q.status === 'REJECTED' ? 'neutral' : 'warning'}>
                        {q.status === 'REJECTED' ? 'Rejected' : 'Draft'}
                      </Badge>
                      {q.difficulty.toLowerCase()}
                    </p>
                    {q.status === 'DRAFT' ? (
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
                  <ul className="grid gap-1 sm:grid-cols-2">
                    {q.options.map((o, j) => {
                      const correct = q.correct === LETTERS[j];
                      return (
                        <li
                          key={j}
                          className={`rounded-md border px-3 py-1.5 text-[14.5px] ${correct ? 'border-success bg-success-soft' : 'border-border'}`}
                        >
                          <span className="mr-2 font-bold">{LETTERS[j]}</span>
                          {o}
                          {correct && <span className="sr-only"> (proposed answer)</span>}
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
                  {q.reviewNote && <p className="text-[13px] text-muted">Rejected: {q.reviewNote}</p>}
                </Card>
              </li>
            ))}
          </ol>
        </section>
      )}
      {rejecting && (
        <RejectDialog
          question={rejecting}
          onClose={() => setRejecting(null)}
          onDone={(d) => {
            queryClient.setQueryData(writingKeys.detail(requestId), d);
            void queryClient.invalidateQueries({ queryKey: writingKeys.list() });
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
