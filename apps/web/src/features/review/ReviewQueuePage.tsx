import { useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { ClipboardCheck } from 'lucide-react';
import { Badge, Button, EmptyState, ErrorState, Skeleton } from '@/components/ui';
import { BANK, CHECK, STATES, stage, useReviewList, type ReviewState } from './api';

const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' });

/** AI-written questions in the question bank, waiting for (or after) a person's review. */
export function ReviewQueuePage() {
  const [params] = useSearchParams();
  const raw = params.get('state');
  const state: ReviewState = STATES.some((s) => s.value === raw) ? (raw as ReviewState) : 'TO_REVIEW';
  const [pageState, setPageState] = useState({ state, page: 0 });
  const page = pageState.state === state ? pageState.page : 0;
  const list = useReviewList(state, page);

  return (
    <div className="mx-auto flex w-full max-w-5xl flex-col gap-5 px-4 py-8 sm:px-6">
      <div>
        <h1 className="text-2xl font-extrabold tracking-tight">Review AI-written questions</h1>
        <p className="max-w-3xl text-muted">
          Each question was written by AI from approved material and checked by a second AI model. Read it against the pages it
          cites, then approve it, send it back for changes, or reject it. An administrator publishes approved questions; nothing
          reaches students before a person has reviewed it.
        </p>
      </div>

      <nav aria-label="Review states" className="-mx-1 overflow-x-auto">
        <ul className="flex min-w-max gap-0.5 border-b border-border px-1">
          {STATES.map((s) => (
            <li key={s.value}>
              <Link
                to={s.value === 'TO_REVIEW' ? '?' : `?state=${s.value}`}
                aria-current={state === s.value ? 'page' : undefined}
                className={`-mb-px block border-b-2 px-3 py-2.5 text-[14px] font-semibold no-underline ${
                  state === s.value ? 'border-primary text-primary' : 'border-transparent text-ink-2 hover:text-ink'
                }`}
              >
                {s.label}
              </Link>
            </li>
          ))}
        </ul>
      </nav>

      {list.isPending ? (
        <Skeleton className="h-64" />
      ) : list.isError ? (
        <ErrorState onRetry={() => void list.refetch()} />
      ) : list.data.items.length === 0 ? (
        <EmptyState icon={ClipboardCheck} title={state === 'TO_REVIEW' ? 'Nothing to review' : 'None here'}>
          {state === 'TO_REVIEW' ? 'New AI-written questions appear here when an administrator sends them.' : ''}
        </EmptyState>
      ) : (
        <>
          <ul className="flex flex-col divide-y divide-border rounded-lg border border-border bg-surface">
            {list.data.items.map((q) => {
              const s = stage(q.status, q.needsChanges);
              return (
                <li key={q.questionId} className="flex flex-col gap-1.5 px-4 py-3.5">
                  <Link to={`/review/${q.questionId}`} className="line-clamp-2 font-semibold">
                    {q.stemText}
                  </Link>
                  <p className="flex flex-wrap items-center gap-2 text-[13px] text-muted">
                    <Badge tone={s.tone}>{s.label}</Badge>
                    {q.checkStatus && <Badge tone={CHECK[q.checkStatus].tone}>{CHECK[q.checkStatus].label}</Badge>}
                    {q.answerSource === 'ADMIN' && <Badge tone="neutral">Answer set by an admin</Badge>}
                    <span>
                      {q.subjectTitle} › {q.topicTitle} · {BANK[q.bank]} · {q.difficulty.toLowerCase()} · sent{' '}
                      {dateFormat.format(new Date(q.sentAt))}
                    </span>
                  </p>
                  {q.reviewNote && (q.needsChanges || q.status === 'ARCHIVED') && (
                    <p className="text-[13px] text-ink-2">Note: {q.reviewNote}</p>
                  )}
                </li>
              );
            })}
          </ul>
          {list.data.page.totalPages > 1 && (
            <div className="flex items-center justify-end gap-2 text-[14px]">
              <Button size="sm" variant="secondary" disabled={page === 0} onClick={() => setPageState({ state, page: page - 1 })}>
                Previous
              </Button>
              <span>
                Page {page + 1} of {list.data.page.totalPages}
              </span>
              <Button
                size="sm"
                variant="secondary"
                disabled={page + 1 >= list.data.page.totalPages}
                onClick={() => setPageState({ state, page: page + 1 })}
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
