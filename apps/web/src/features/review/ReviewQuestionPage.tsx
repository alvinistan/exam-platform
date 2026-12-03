import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Ban, Check, CircleCheck, CircleX, CornerUpLeft, Pencil, Quote, Rocket } from 'lucide-react';
import { Alert, Badge, Button, Card, Dialog, ErrorState, Skeleton, TextAreaField, buttonClasses } from '@/components/ui';
import { RichContent } from '@/components/ui/RichContent';
import { ApiError } from '@/lib/api/problem';
import { useAuth } from '@/lib/auth/AuthContext';
import { BANK, CHECK, decide, publish, reviewKeys, stage, useReviewDetail, type Decision, type ReviewDetail } from './api';

const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });
const pages = (e: { pageFrom: number; pageTo: number }) =>
  e.pageFrom === e.pageTo ? `p. ${e.pageFrom}` : `pp. ${e.pageFrom}–${e.pageTo}`;
const message = (e: unknown) =>
  e instanceof ApiError
    ? (e.problem?.errors?.[0]?.message ?? e.problem?.problems?.[0] ?? e.problem?.detail ?? e.message)
    : 'That didn’t work. Try again.';

/** One AI-written question: what students would see, where it came from, and the review decision. */
export function ReviewQuestionPage() {
  const { questionId = '' } = useParams();
  const detail = useReviewDetail(questionId);
  const queryClient = useQueryClient();
  const { state, hasRole } = useAuth();
  const me = state.status === 'signedIn' ? state.user.id : null;
  const isAdmin = hasRole('ADMIN');
  const [asking, setAsking] = useState<Exclude<Decision, 'APPROVE'> | null>(null);
  const [error, setError] = useState<string>();
  const [notice, setNotice] = useState<string>();
  const done = (d: ReviewDetail, text: string) => {
    queryClient.setQueryData(reviewKeys.detail(questionId), d);
    void queryClient.invalidateQueries({ queryKey: [...reviewKeys.all, 'list'] });
    setError(undefined);
    setNotice(text);
  };
  const approve = useMutation({
    mutationFn: () => decide(questionId, 'APPROVE', null),
    onSuccess: (d) => done(d, 'Approved. An administrator can publish it now.'),
    onError: (e) => setError(message(e)),
  });
  const pub = useMutation({
    mutationFn: () => publish(questionId),
    onSuccess: (d) => done(d, 'Published. Students can get this question now.'),
    onError: (e) => setError(message(e)),
  });

  if (detail.isPending) return <Skeleton className="mx-auto my-8 h-96 max-w-5xl" />;
  if (detail.isError) return <ErrorState onRetry={() => void detail.refetch()} />;
  const { question: q, provenance: p } = detail.data;
  const s = stage(q.status, p.needsChanges);
  const who = (id: string | null) => (id && id === me ? 'you' : 'a team member');

  return (
    <div className="mx-auto flex w-full max-w-5xl flex-col gap-5 px-4 py-8 sm:px-6">
      <div>
        <p className="text-[14px]">
          <Link to="/review">Review AI-written questions</Link>
        </p>
        <h1 className="text-2xl font-extrabold tracking-tight">AI-written question</h1>
        <p className="mt-1 flex flex-wrap items-center gap-2 text-[14px] text-muted">
          <Badge tone={s.tone}>{s.label}</Badge>
          {q.topic.subjectTitle} › {q.topic.topicTitle} · {BANK[q.bank]} · {q.difficulty.toLowerCase()}
        </p>
      </div>
      {notice && <Alert tone="success" title={notice} />}
      {error && <Alert tone="error" title={error} />}
      {p.needsChanges && p.reviewNote && (
        <Alert tone="warning" title="Sent back for changes">
          <p>{p.reviewNote}</p>
          {isAdmin && <p>Edit it in the question bank; it then comes back to the review queue.</p>}
        </Alert>
      )}
      {q.status === 'ARCHIVED' && p.reviewNote && (
        <Alert tone="info" title="Rejected">
          <p>{p.reviewNote}</p>
        </Alert>
      )}

      <div className="grid items-start gap-5 lg:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
        <Card className="flex min-w-0 flex-col gap-4 p-5">
          <h2 className="font-bold">As students will see it</h2>
          <RichContent html={q.stemHtml} className="text-[15.5px]" />
          {q.stemMediaUrl && (
            <img src={q.stemMediaUrl} alt={q.stemMediaAlt ?? ''} className="max-h-96 w-full rounded-md border border-border object-contain" />
          )}
          <ol className="flex flex-col gap-1.5" aria-label="Options">
            {q.options.map((o) => (
              <li
                key={o.label}
                className={`flex gap-2 rounded-md border px-3 py-2 text-[14.5px] ${o.isCorrect ? 'border-success bg-success-soft' : 'border-border'}`}
              >
                <span className="font-bold">{o.label}</span>
                <RichContent html={o.bodyHtml} className="min-w-0" />
                {o.isCorrect && (
                  <span className="ml-auto flex items-center gap-1 text-[12.5px] font-semibold text-success-ink">
                    <Check aria-hidden="true" className="size-3.5" /> Correct
                  </span>
                )}
              </li>
            ))}
          </ol>
          <div>
            <h3 className="text-[14px] font-bold">Explanation</h3>
            <RichContent html={q.explanationHtml} className="text-[14.5px] text-ink-2" />
          </div>
          {q.keyPoints.length > 0 && (
            <div>
              <h3 className="text-[14px] font-bold">Key points</h3>
              <ul className="list-disc pl-5 text-[14.5px] text-ink-2">
                {q.keyPoints.map((k) => (
                  <li key={k}>{k}</li>
                ))}
              </ul>
            </div>
          )}
          {!q.validation.valid && (
            <Alert tone="warning" title="Fix before it can move on">
              <ul className="list-disc pl-5">
                {q.validation.problems.map((x) => (
                  <li key={x}>{x}</li>
                ))}
              </ul>
            </Alert>
          )}
        </Card>

        <div className="flex min-w-0 flex-col gap-5">
          <Card className="flex flex-col gap-2 p-5 text-[14px]">
            <h2 className="text-[15px] font-bold">Where it came from</h2>
            <p>
              <span className="font-semibold">Curriculum:</span> {p.curriculum}
            </p>
            <p>
              <span className="font-semibold">Topic:</span> {p.topicName}
            </p>
            <div>
              <span className="font-semibold">Written from:</span>
              <ul className="list-disc pl-5">
                {p.evidence.map((e) => (
                  <li key={`${e.title}-${e.pageFrom}`}>
                    {e.title}, {pages(e)}
                  </li>
                ))}
              </ul>
            </div>
            <p>
              <span className="font-semibold">Written by:</span> {p.writerModel}{' '}
              <span className="text-muted">({p.writerPrompt})</span>
            </p>
            {p.image && (
              <p>
                <span className="font-semibold">Labels:</span> revision {p.image.revision} of the diagram, approved by an
                administrator. The answer is the label itself.
              </p>
            )}
            <p className="text-muted">
              Sent by {who(p.sentBy)} on {dateTime.format(new Date(p.sentAt))}
            </p>
          </Card>

          <Card className="flex flex-col gap-2 p-5 text-[14px]">
            <h2 className="text-[15px] font-bold">Independent check</h2>
            {p.checkStatus ? (
              <p className="flex flex-wrap items-center gap-2">
                <Badge tone={CHECK[p.checkStatus].tone}>{CHECK[p.checkStatus].label}</Badge>
                {p.checkerModel && (
                  <span className="text-muted">
                    by {p.checkerModel} ({p.checkerPrompt})
                  </span>
                )}
              </p>
            ) : (
              <p className="text-muted">Not checked.</p>
            )}
            {p.checkerAnswer && (
              <p>
                The checker’s own answer: <strong>{p.checkerAnswer}</strong>
              </p>
            )}
            {p.checkReasons.length > 0 && (
              <ul className="list-disc pl-5">
                {p.checkReasons.map((r) => (
                  <li key={r}>{r}</li>
                ))}
              </ul>
            )}
            {p.checkerQuote && (
              <figure className="flex gap-2 text-ink-2">
                <Quote aria-hidden="true" className="mt-0.5 size-4 shrink-0" />
                <div>
                  <blockquote className="italic">{p.checkerQuote}</blockquote>
                  <figcaption className="mt-0.5 flex items-center gap-1 text-[12.5px]">
                    {p.quoteFound ? (
                      <>
                        <CircleCheck aria-hidden="true" className="size-3.5 text-success" /> Found in the cited pages
                      </>
                    ) : (
                      <>
                        <CircleX aria-hidden="true" className="size-3.5 text-danger" /> Not found word for word
                      </>
                    )}
                  </figcaption>
                </div>
              </figure>
            )}
            {p.answerSource === 'ADMIN' && (
              <p>
                <span className="font-semibold">Answer decided by an administrator</span>
                {p.answerNote ? `: ${p.answerNote}` : '.'}
              </p>
            )}
            <p className="text-[13px] text-muted">
              Two AI models agreeing is not proof. Check the answer against the pages before approving.
            </p>
          </Card>

          <Card className="flex flex-col gap-3 p-5">
            <h2 className="text-[15px] font-bold">Your decision</h2>
            {p.reviewedAt && !p.needsChanges && q.status !== 'ARCHIVED' && (
              <p className="text-[13.5px] text-muted">
                Approved by {who(p.reviewedBy)} on {dateTime.format(new Date(p.reviewedAt))}
              </p>
            )}
            <div className="flex flex-wrap gap-2">
              {q.status === 'DRAFT' && !p.needsChanges && (
                <Button loading={approve.isPending} onClick={() => approve.mutate()}>
                  <Check aria-hidden="true" className="size-4" /> Approve
                </Button>
              )}
              {(q.status === 'DRAFT' || q.status === 'REVIEWED') && !p.needsChanges && (
                <Button variant="secondary" onClick={() => setAsking('SEND_BACK')}>
                  <CornerUpLeft aria-hidden="true" className="size-4" /> Send back
                </Button>
              )}
              {q.status !== 'ARCHIVED' && (
                <Button variant="ghost" onClick={() => setAsking('REJECT')}>
                  <Ban aria-hidden="true" className="size-4" /> Reject
                </Button>
              )}
              {isAdmin && q.status === 'REVIEWED' && (
                <Button loading={pub.isPending} onClick={() => pub.mutate()}>
                  <Rocket aria-hidden="true" className="size-4" /> Publish
                </Button>
              )}
              {isAdmin && (
                <Link to={`/admin/questions/${q.id}`} className={buttonClasses('ghost', 'md')}>
                  <Pencil aria-hidden="true" className="size-4" /> Edit in the question bank
                </Link>
              )}
            </div>
            {!isAdmin && q.status === 'REVIEWED' && (
              <p className="text-[13.5px] text-muted">An administrator publishes approved questions.</p>
            )}
          </Card>
        </div>
      </div>

      {asking && (
        <NoteDialog
          decision={asking}
          onClose={() => setAsking(null)}
          onDone={(d) => {
            done(d, asking === 'REJECT' ? 'Rejected.' : 'Sent back. An administrator will change it.');
            setAsking(null);
          }}
          questionId={questionId}
        />
      )}
    </div>
  );
}

function NoteDialog({
  decision,
  questionId,
  onClose,
  onDone,
}: {
  decision: 'SEND_BACK' | 'REJECT';
  questionId: string;
  onClose: () => void;
  onDone: (d: ReviewDetail) => void;
}) {
  const [note, setNote] = useState('');
  const [error, setError] = useState<string>();
  const save = useMutation({
    mutationFn: () => decide(questionId, decision, note.trim()),
    onSuccess: onDone,
    onError: (e) => setError(message(e)),
  });
  const reject = decision === 'REJECT';
  return (
    <Dialog
      open
      onClose={onClose}
      title={reject ? 'Reject this question' : 'Send back for changes'}
      description={
        reject
          ? 'It is archived and never used. Say why, so the writing can be improved.'
          : 'An administrator changes it, then it comes back to you. Say what to change.'
      }
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button
            variant={reject ? 'danger' : 'primary'}
            loading={save.isPending}
            onClick={() => {
              if (!note.trim()) {
                setError('Write a short note.');
                return;
              }
              save.mutate();
            }}
          >
            {reject ? 'Reject' : 'Send back'}
          </Button>
        </>
      }
    >
      <TextAreaField
        label="Note"
        rows={3}
        maxLength={1000}
        value={note}
        error={error}
        onChange={(e) => setNote(e.target.value)}
      />
    </Dialog>
  );
}
