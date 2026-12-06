import { useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { BookOpenCheck } from 'lucide-react';
import { Badge, Button, EmptyState, ErrorState, Skeleton } from '@/components/ui';
import { SOURCE_NAMES, useLessonQueue, type QueueStatus } from './lessonReviewApi';

const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

const TABS: { value: QueueStatus; label: string }[] = [
  { value: 'IN_REVIEW', label: 'To review' },
  { value: 'APPROVED', label: 'Approved, not yet published' },
];

/** Lesson versions waiting for a person's review (Learning Phase 9). REVIEWER or ADMIN. */
export function LessonReviewQueuePage() {
  const [params] = useSearchParams();
  const status: QueueStatus = params.get('status') === 'APPROVED' ? 'APPROVED' : 'IN_REVIEW';
  const [pageState, setPageState] = useState({ status, page: 0 });
  const page = pageState.status === status ? pageState.page : 0;
  const queue = useLessonQueue(status, page);
  const pages = queue.data ? Math.max(1, Math.ceil(queue.data.total / 25)) : 1;

  return (
    <div className="mx-auto flex w-full max-w-5xl flex-col gap-5 px-4 py-8 sm:px-6">
      <title>Review lessons · Leenex Labs</title>
      <div>
        <h1 className="text-2xl font-extrabold tracking-tight">Review lessons</h1>
        <p className="max-w-3xl text-muted">
          Read each lesson as a student would, compare it with the version students see now, then approve it, send it back with a
          note, or reject it. An administrator publishes approved lessons; nothing reaches students before a person has reviewed
          it.
        </p>
        <p className="mt-1 text-sm">
          <Link to="/review">Review AI-written questions</Link>
        </p>
      </div>

      <nav aria-label="Review states" className="-mx-1 overflow-x-auto">
        <ul className="flex min-w-max gap-0.5 border-b border-border px-1">
          {TABS.map((t) => (
            <li key={t.value}>
              <Link
                to={t.value === 'IN_REVIEW' ? '?' : `?status=${t.value}`}
                aria-current={status === t.value ? 'page' : undefined}
                className={`-mb-px block border-b-2 px-3 py-2.5 text-[14px] font-semibold no-underline ${
                  status === t.value ? 'border-primary text-primary' : 'border-transparent text-ink-2 hover:text-ink'
                }`}
              >
                {t.label}
              </Link>
            </li>
          ))}
        </ul>
      </nav>

      {queue.isPending ? (
        <Skeleton className="h-64" />
      ) : queue.isError ? (
        <ErrorState onRetry={() => void queue.refetch()} />
      ) : queue.data.items.length === 0 ? (
        <EmptyState icon={BookOpenCheck} title={status === 'IN_REVIEW' ? 'Nothing to review' : 'Nothing waiting to be published'}>
          {status === 'IN_REVIEW' ? 'Lessons appear here when an administrator sends them for review.' : ''}
        </EmptyState>
      ) : (
        <>
          <ul className="flex flex-col divide-y divide-border rounded-lg border border-border bg-surface">
            {queue.data.items.map((q) => (
              <li key={q.versionId} className="flex flex-col gap-1.5 px-4 py-3.5">
                <Link to={`/review/lessons/${q.documentId}/${q.number}`} className="font-semibold">
                  {q.topicTitle}
                </Link>
                <p className="flex flex-wrap items-center gap-2 text-[13px] text-muted">
                  <Badge tone={q.sourceType === 'MANUAL' ? 'neutral' : 'primary'}>{SOURCE_NAMES[q.sourceType]}</Badge>
                  {q.validationStatus === 'WARNINGS' && <Badge tone="warning">Has warnings</Badge>}
                  <span>
                    {q.nodeExternalId && <span className="font-mono">{q.nodeExternalId} </span>}
                    {q.nodeTitle} › {q.sectionName} · version {q.number}
                    {q.publishedNumber !== null ? `, replaces version ${q.publishedNumber}` : ', first version'}
                    {q.submittedAt && ` · sent ${dateFormat.format(new Date(q.submittedAt))}`}
                  </span>
                </p>
              </li>
            ))}
          </ul>
          {pages > 1 && (
            <div className="flex items-center justify-end gap-2 text-[14px]">
              <Button
                size="sm"
                variant="secondary"
                disabled={page === 0}
                onClick={() => setPageState({ status, page: page - 1 })}
              >
                Previous
              </Button>
              <span>
                Page {page + 1} of {pages}
              </span>
              <Button
                size="sm"
                variant="secondary"
                disabled={page + 1 >= pages}
                onClick={() => setPageState({ status, page: page + 1 })}
              >
                Next
              </Button>
            </div>
          )}
        </>
      )}
    </div>
  );
}
