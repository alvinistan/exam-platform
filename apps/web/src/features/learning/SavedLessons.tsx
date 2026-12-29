import { Link } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Alert, Button } from '@/components/ui';
import { useCategories } from '@/features/exams/api';
import { learningKeys, removeBookmark, type Bookmark } from './api';
import { plainTitle } from './courses';

/** Saved lessons as links, each with its chapter; with `removable`, a button to take it off the list. */
export function SavedLessons({ items, removable = false }: { items: Bookmark[]; removable?: boolean }) {
  const categories = useCategories();
  const queryClient = useQueryClient();
  const remove = useMutation({
    mutationFn: removeBookmark,
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: learningKeys.all }),
  });
  return (
    <div className="flex flex-col gap-3">
      {remove.isError && (
        <Alert tone="error" title="The lesson wasn’t removed">
          Please try again.
        </Alert>
      )}
      <ul className="flex flex-col divide-y divide-border rounded-lg border border-border bg-surface">
        {items.map((b) => {
          const slug = categories.data?.find((c) => c.id === b.categoryId)?.slug;
          const title = b.topicTitle ?? plainTitle(b.nodeTitle);
          return (
            <li key={b.id} className="flex items-center justify-between gap-3 px-4 py-3">
              <span className="min-w-0">
                {slug ? (
                  <Link
                    to={`/learn/${slug}/chapters/${b.chapterId}/subtopics/${b.nodeId}${b.topicId ? `#topic-${b.topicId}` : ''}`}
                    className="font-semibold"
                  >
                    {title}
                  </Link>
                ) : (
                  <span className="font-semibold">{title}</span>
                )}
                <span className="block text-sm text-muted">
                  {plainTitle(b.chapterTitle)}
                  {b.topicTitle && ` › ${plainTitle(b.nodeTitle)}`}
                </span>
              </span>
              {removable && (
                <Button
                  size="sm"
                  variant="ghost"
                  aria-label={`Remove ${title}`}
                  loading={remove.isPending && remove.variables === b.id}
                  onClick={() => remove.mutate(b.id)}
                >
                  Remove
                </Button>
              )}
            </li>
          );
        })}
      </ul>
    </div>
  );
}
