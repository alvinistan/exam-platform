import { Link } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Bookmark, BookmarkCheck, CheckCircle2, Circle, Dumbbell } from 'lucide-react';
import { buttonClasses } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { cn } from '@/lib/cn';
import { startPath } from '@/features/attempts/modes';
import {
  learningKeys,
  markDone,
  markNotDone,
  removeBookmark,
  saveBookmark,
  updatedSinceRead as updated,
  useBookmarks,
  usePractice,
  type SubtopicPage,
  type TopicLesson,
} from './api';
import { plainTitle } from './courses';

/** After a change, the page's counts, the section, the chapter and the saved list are read again. */
function useRefresh() {
  const queryClient = useQueryClient();
  return () => void queryClient.invalidateQueries({ queryKey: learningKeys.all });
}

/** The page's progress and its Save button (Learning Phase 10). */
export function PageProgress({ page }: { page: SubtopicPage }) {
  const { completed, total } = page.progress;
  const percent = total === 0 ? 0 : Math.round((completed / total) * 100);
  return (
    <div className="flex flex-wrap items-center gap-x-5 gap-y-2">
      {total > 0 && (
        <div className="flex min-w-[min(12rem,100%)] flex-1 items-center gap-3">
          <div
            role="progressbar"
            aria-label="Published lessons completed"
            aria-valuemin={0}
            aria-valuemax={total}
            aria-valuenow={completed}
            aria-valuetext={`${completed} of ${total} published lessons completed`}
            className="h-2 max-w-64 flex-1 overflow-hidden rounded-full bg-surface-2"
          >
            <div className="h-full rounded-full bg-success" style={{ width: `${percent}%` }} />
          </div>
          <span className="text-sm text-muted">
            {completed} of {total} published lessons completed
          </span>
        </div>
      )}
      <SaveButton nodeId={page.subtopic.id} topicId={null} label={plainTitle(page.subtopic.title)} />
    </div>
  );
}

/** Save or unsave a page (topicId null) or one topic; the saved list says which bookmark to remove. */
function SaveButton({ nodeId, topicId, label }: { nodeId: string; topicId: string | null; label: string }) {
  const bookmarks = useBookmarks();
  const refresh = useRefresh();
  const saved = bookmarks.data?.find((b) => b.nodeId === nodeId && b.topicId === topicId);
  const toggle = useMutation({
    mutationFn: async () => {
      await (saved ? removeBookmark(saved.id) : saveBookmark(nodeId, topicId));
    },
    onSuccess: refresh,
  });
  const Icon = saved ? BookmarkCheck : Bookmark;
  return (
    <button
      type="button"
      aria-pressed={!!saved}
      aria-label={saved ? `Saved for revision: ${label}` : `Save for revision: ${label}`}
      disabled={bookmarks.isPending || toggle.isPending}
      onClick={() => toggle.mutate()}
      className={buttonClasses(saved ? 'secondary' : 'ghost', 'sm')}
      title={toggle.isError && toggle.error instanceof ApiError ? toggle.error.message : undefined}
    >
      <Icon aria-hidden="true" className={cn('size-4', saved && 'text-primary')} />
      {saved ? 'Saved for revision' : 'Save for revision'}
    </button>
  );
}

/** Done / not done for a topic with a published lesson, and saving it. */
export function TopicActions({ nodeId, topic }: { nodeId: string; topic: TopicLesson }) {
  const refresh = useRefresh();
  const done = topic.completedVersion !== null;
  const toggle = useMutation({
    mutationFn: async () => {
      await (done && !updated(topic) ? markNotDone(topic.id) : markDone(topic.id));
    },
    onSuccess: refresh,
  });
  return (
    <div className="flex flex-wrap items-center gap-2 border-t border-border pt-3">
      <button
        type="button"
        aria-pressed={done && !updated(topic)}
        disabled={toggle.isPending}
        onClick={() => toggle.mutate()}
        className={buttonClasses(done && !updated(topic) ? 'secondary' : 'primary', 'sm')}
      >
        {done && !updated(topic) ? (
          <CheckCircle2 aria-hidden="true" className="size-4 text-success" />
        ) : (
          <Circle aria-hidden="true" className="size-4" />
        )}
        {done && !updated(topic) ? 'Completed' : updated(topic) ? 'Mark updated lesson complete' : 'Mark as complete'}
      </button>
      <SaveButton nodeId={nodeId} topicId={topic.id} label={topic.title} />
      {toggle.isError && (
        <span role="alert" className="text-sm text-danger-ink">
          {toggle.error instanceof ApiError ? toggle.error.message : 'We couldn’t save your change. Try again.'}
        </span>
      )}
    </div>
  );
}

/** Exams to practise this page's topics in (decision D3); nothing when none are linked. */
export function PracticePanel({ nodeId }: { nodeId: string }) {
  const practice = usePractice(nodeId, true);
  if (!practice.data || practice.data.length === 0) return null;
  return (
    <section aria-labelledby="practice-title" className="flex flex-col gap-3 rounded-lg border border-border bg-surface p-5">
      <h2 id="practice-title" className="flex items-center gap-2 text-lg font-bold">
        <Dumbbell aria-hidden="true" className="size-5 text-primary" /> Apply what you’ve learnt
      </h2>
      <ul className="flex flex-col gap-3">
        {practice.data.map((e) => (
          <li key={e.examId} className="flex flex-wrap items-center justify-between gap-3">
            <span>
              <span className="block font-semibold">{e.title}</span>
              <span className="text-sm text-muted">{e.topics.map((t) => t.title).join(' · ')}</span>
            </span>
            <Link
              to={
                e.practice
                  ? `${startPath(e.slug, 'PRACTICE')}?topics=${e.topics.map((t) => t.topicId).join(',')}`
                  : `/exams/${e.slug}`
              }
              className={buttonClasses('secondary', 'sm')}
            >
              {!e.practice ? 'Open the exam' : e.topics.length === 1 ? 'Practise this topic' : 'Practise these topics'}
            </Link>
          </li>
        ))}
      </ul>
    </section>
  );
}
