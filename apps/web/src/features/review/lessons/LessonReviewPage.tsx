import { useMemo, useState } from 'react';
import { Link, useParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Alert, Badge, Button, Card, Dialog, ErrorState, Skeleton, TextAreaField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { useAuth } from '@/lib/auth/AuthContext';
import { cn } from '@/lib/cn';
import { LessonReadOnly } from '@/features/admin/learning/studio/LessonEditor';
import { publishVersion, STATUS_NAMES, studioKeys } from '@/features/admin/learning/studio/studioApi';
import { diffLines, lessonLines } from './lessonDiff';
import { decide, lessonReviewKeys, SOURCE_NAMES, useLessonReview, type ReviewAction, type ReviewView } from './lessonReviewApi';
import { PublishDialog } from '@/features/admin/learning/studio/PublishDialog';

const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

const message = (e: unknown) => (e instanceof ApiError ? e.message : 'Please try again.');

const ACTIONS: Record<ReviewAction, { title: string; button: string; noteLabel: string; required: boolean }> = {
  approve: { title: 'Approve this lesson?', button: 'Approve', noteLabel: 'Note (optional)', required: false },
  'send-back': {
    title: 'Send it back for changes?',
    button: 'Send back',
    noteLabel: 'What should change',
    required: true,
  },
  reject: {
    title: 'Reject this version?',
    button: 'Reject',
    noteLabel: 'Why it is rejected',
    required: true,
  },
};

/** One lesson version under review: the lesson, what changed, its sources, and the decision (Learning Phase 9). */
export function LessonReviewPage() {
  const { documentId = '', number = '0' } = useParams();
  const view = useLessonReview(documentId, Number(number));
  if (view.isPending) {
    return (
      <div className="mx-auto w-full max-w-5xl px-4 py-8 sm:px-6">
        <Skeleton className="h-96" />
      </div>
    );
  }
  if (view.isError) {
    return (
      <div className="mx-auto w-full max-w-5xl px-4 py-8 sm:px-6">
        <ErrorState title="We couldn’t load this lesson" onRetry={() => void view.refetch()}>
          <p>{message(view.error)}</p>
        </ErrorState>
      </div>
    );
  }
  return <Review data={view.data} />;
}

function Review({ data }: { data: ReviewView }) {
  const queryClient = useQueryClient();
  const { hasRole } = useAuth();
  const v = data.version;
  const [tab, setTab] = useState<'lesson' | 'changes'>('lesson');
  const [action, setAction] = useState<ReviewAction | null>(null);
  const [note, setNote] = useState('');
  const [publishing, setPublishing] = useState(false);
  const refresh = (next: ReviewView) => {
    queryClient.setQueryData(lessonReviewKeys.view(data.documentId, v.number), next);
    void queryClient.invalidateQueries({ queryKey: lessonReviewKeys.all });
    void queryClient.invalidateQueries({ queryKey: studioKeys.all });
  };
  const act = useMutation({
    mutationFn: (a: ReviewAction) => decide(data.documentId, v.number, a, note),
    onSuccess: (next) => {
      setAction(null);
      setNote('');
      refresh(next);
    },
  });
  const publish = useMutation({
    mutationFn: () => publishVersion(data.documentId, v.number),
    onSuccess: () => {
      setPublishing(false);
      void queryClient.invalidateQueries({ queryKey: lessonReviewKeys.all });
      void queryClient.invalidateQueries({ queryKey: studioKeys.all });
    },
  });
  const diff = useMemo(() => diffLines(lessonLines(data.published?.body), lessonLines(v.body)), [data.published?.body, v.body]);
  const changed = diff.filter((d) => d.kind !== 'same').length;
  const t = data.topic;
  const warnings = v.validationReport.filter((c) => c.level === 'WARNING');

  return (
    <div className="mx-auto flex w-full max-w-6xl flex-col gap-5 px-4 py-8 sm:px-6">
      <title>{`Review · ${t.title} · Leenex Labs`}</title>
      <nav aria-label="Breadcrumb" className="text-sm text-muted">
        <Link to="/review/lessons">Review lessons</Link> <span aria-hidden="true">/</span> {t.title}
      </nav>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <p className="text-[13px] text-muted">
            {t.nodeExternalId && <span className="font-mono">{t.nodeExternalId} · </span>}
            {t.nodeTitle} · {t.sectionName}
          </p>
          <h1 className="text-2xl font-extrabold tracking-tight">{t.title}</h1>
          <p className="mt-1 flex flex-wrap items-center gap-2 text-[13px] text-muted">
            <Badge tone={v.status === 'APPROVED' ? 'free' : v.status === 'IN_REVIEW' ? 'primary' : 'neutral'}>
              {STATUS_NAMES[v.status]}
            </Badge>
            <span>
              Version {v.number} · {SOURCE_NAMES[v.sourceType]} · {v.words} words
              {data.published ? ` · replaces version ${data.published.number}` : ' · first version'}
            </span>
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          {v.status === 'IN_REVIEW' && (
            <>
              <Button onClick={() => setAction('approve')}>Approve</Button>
              <Button variant="secondary" onClick={() => setAction('send-back')}>
                Send back
              </Button>
              <Button variant="danger" onClick={() => setAction('reject')}>
                Reject
              </Button>
            </>
          )}
          {v.status === 'APPROVED' && hasRole('ADMIN') && <Button onClick={() => setPublishing(true)}>Publish</Button>}
        </div>
      </div>

      {v.status === 'APPROVED' && !hasRole('ADMIN') && (
        <Alert tone="success" title="Approved">
          <p>An administrator will publish it.</p>
        </Alert>
      )}
      {publish.isSuccess && (
        <Alert tone="success" title="Published">
          <p>Students now see version {v.number}.</p>
        </Alert>
      )}

      <div className="grid gap-5 lg:grid-cols-[minmax(0,1fr)_300px]">
        <div className="flex min-w-0 flex-col gap-3">
          <div role="tablist" aria-label="View" className="flex gap-1 border-b border-border">
            {(['lesson', 'changes'] as const).map((k) => (
              <button
                key={k}
                type="button"
                role="tab"
                aria-selected={tab === k}
                onClick={() => setTab(k)}
                className={cn(
                  '-mb-px border-b-2 px-3 py-2 text-[14px] font-semibold',
                  tab === k ? 'border-primary text-primary' : 'border-transparent text-ink-2 hover:text-ink',
                )}
              >
                {k === 'lesson'
                  ? 'The lesson'
                  : data.published
                    ? `Changes from version ${data.published.number} (${changed})`
                    : 'Changes'}
              </button>
            ))}
          </div>
          {tab === 'lesson' ? (
            <Card className="p-0">
              <LessonReadOnly body={v.body} media={data.media} label={`Lesson for ${t.title}, version ${v.number}`} />
            </Card>
          ) : !data.published ? (
            <p className="text-muted">Nothing is published yet, so the whole lesson is new.</p>
          ) : changed === 0 ? (
            <p className="text-muted">No changes from version {data.published.number}.</p>
          ) : (
            <ol
              aria-label="Changes"
              className="flex flex-col gap-0.5 rounded-md border border-border bg-surface p-2 font-mono text-[13px]"
            >
              {diff.map((d, i) => (
                <li
                  key={i}
                  className={cn(
                    'rounded px-2 py-0.5 whitespace-pre-wrap',
                    d.kind === 'added' && 'bg-success-soft text-success-ink',
                    d.kind === 'removed' && 'bg-danger-soft text-danger-ink line-through',
                    d.kind === 'same' && 'text-muted',
                  )}
                >
                  <span className="sr-only">
                    {d.kind === 'added' ? 'Added: ' : d.kind === 'removed' ? 'Removed: ' : 'Unchanged: '}
                  </span>
                  <span aria-hidden="true">{d.kind === 'added' ? '+ ' : d.kind === 'removed' ? '− ' : '  '}</span>
                  {d.text}
                </li>
              ))}
            </ol>
          )}
        </div>
        <aside aria-label="About this version" className="flex flex-col gap-4">
          {warnings.length > 0 && (
            <Card className="flex flex-col gap-2 p-4">
              <h2 className="font-bold">Warnings</h2>
              <ul className="flex flex-col gap-1 text-[13px] text-warning-ink">
                {warnings.map((c, i) => (
                  <li key={i}>{c.message}</li>
                ))}
              </ul>
            </Card>
          )}
          {(v.promptRefs.length > 0 || v.knowledgeIds.length > 0) && (
            <Card className="flex flex-col gap-2 p-4">
              <h2 className="font-bold">Where it came from</h2>
              {v.promptRefs.length > 0 && (
                <p className="text-[13px]">
                  AI prompts: {[...new Set(v.promptRefs.map((p) => `${p.promptName} (version ${p.promptVersion})`))].join(', ')}
                  {v.modelRefs.some((m) => m.model) &&
                    ` · model ${v.modelRefs
                      .map((m) => m.model)
                      .filter(Boolean)
                      .join(', ')}`}
                </p>
              )}
              {v.promptRefs
                .filter((p) => p.editorialNote)
                .map((p) => (
                  <details key={p.requestId} className="text-[13px]">
                    <summary className="cursor-pointer font-semibold">AI’s note to the reviewer ({p.promptName})</summary>
                    <p className="mt-1 whitespace-pre-wrap">{p.editorialNote}</p>
                  </details>
                ))}
              {v.packageVersion && <p className="text-[13px] text-muted">Package {v.packageVersion}</p>}
              {v.knowledgeIds.length > 0 && (
                <p className="text-[13px]">
                  Knowledge records cited: <span className="font-mono">{v.knowledgeIds.join(', ')}</span>
                </p>
              )}
            </Card>
          )}
          <Card className="flex flex-col gap-2 p-4">
            <h2 className="font-bold">History</h2>
            <ul className="flex flex-col gap-1 text-[13px] text-muted">
              {data.events.map((e) => (
                <li key={e.id}>
                  {dateFormat.format(new Date(e.createdAt))}: version {e.versionNumber}{' '}
                  {e.action.toLowerCase().replace(/_/g, ' ')}
                  {e.note && <span className="text-ink-2"> — {e.note}</span>}
                </li>
              ))}
            </ul>
          </Card>
        </aside>
      </div>

      {action && (
        <Dialog
          open
          onClose={() => setAction(null)}
          title={ACTIONS[action].title}
          description={
            action === 'approve'
              ? 'An administrator then publishes it to students.'
              : action === 'send-back'
                ? 'It becomes a draft again for the author to change and send back.'
                : 'Rejecting is final for this version; the author can start a new draft.'
          }
          footer={
            <>
              <Button variant="secondary" onClick={() => setAction(null)}>
                Cancel
              </Button>
              <Button
                variant={action === 'reject' ? 'danger' : 'primary'}
                loading={act.isPending}
                disabled={ACTIONS[action].required && !note.trim()}
                onClick={() => act.mutate(action)}
              >
                {ACTIONS[action].button}
              </Button>
            </>
          }
        >
          <TextAreaField
            label={ACTIONS[action].noteLabel}
            value={note}
            maxLength={2000}
            rows={4}
            onChange={(e) => setNote(e.target.value)}
          />
          {act.isError && (
            <Alert tone="error" title="That didn’t work" className="mt-3">
              <p>{message(act.error)}</p>
            </Alert>
          )}
        </Dialog>
      )}
      {publishing && (
        <PublishDialog
          version={v.number}
          replaces={data.published?.number ?? null}
          pending={publish.isPending}
          error={publish.error}
          onCancel={() => setPublishing(false)}
          onPublish={() => publish.mutate()}
        />
      )}
    </div>
  );
}
