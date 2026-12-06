import { useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Alert, Button, Dialog, Skeleton, TextField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { catalogKeys, deleteCategory, fetchCategoryDeletion, type AdminCategory, type CategoryDeleted } from './api';

const STATUS: Record<string, string> = { DRAFT: 'Draft', PUBLISHED: 'Published', ARCHIVED: 'Archived' };

function plural(n: number, word: string) {
  return `${n} ${word}${n === 1 ? '' : 's'}`;
}

/**
 * Deletes a category with everything in it, for good. Only when nothing was used: exams students used or bought, and
 * published exams, stop it (archive those instead). The name must be typed to confirm.
 */
export function DeleteCategoryDialog({
  category,
  onClose,
  onDeleted,
}: {
  category: AdminCategory;
  onClose: () => void;
  onDeleted: (d: CategoryDeleted) => void;
}) {
  const [typed, setTyped] = useState('');
  const preview = useQuery({
    queryKey: [...catalogKeys.categories(), category.id, 'deletion'],
    queryFn: ({ signal }) => fetchCategoryDeletion(category.id, signal),
    staleTime: 0,
  });
  const remove = useMutation({ mutationFn: () => deleteCategory(category.id, typed), onSuccess: onDeleted });
  const p = preview.data;
  const blocked = p !== undefined && p.blockers.length > 0;
  const blockers = remove.error instanceof ApiError ? (remove.error.problem?.blockers ?? []) : [];

  return (
    <Dialog open onClose={onClose} title={`Delete ${category.name}?`}>
      <div className="flex flex-col gap-4">
        {preview.isPending ? (
          <div aria-busy="true" className="flex flex-col gap-2">
            <p role="status" className="sr-only">
              Checking what is in this category…
            </p>
            <Skeleton className="h-5 w-3/4" />
            <Skeleton className="h-5 w-1/2" />
          </div>
        ) : preview.isError ? (
          <Alert tone="error" title="We couldn’t check this category">
            <p>{preview.error instanceof ApiError ? preview.error.message : 'Try again in a minute.'}</p>
          </Alert>
        ) : p ? (
          <>
            {blocked ? (
              <Alert tone="warning" title="This category can’t be deleted yet">
                <ul className="ml-5 list-disc">
                  {p.blockers.map((b) => (
                    <li key={b}>{b}</li>
                  ))}
                </ul>
              </Alert>
            ) : (
              <p>
                This deletes the category <strong>for good</strong>, with everything below. It can’t be undone. If you might
                need it again, archive it instead.
              </p>
            )}
            <section aria-label="What would be deleted" className="rounded-lg border border-border bg-[#fafbfc] p-3 text-[14.5px]">
              <p className="font-semibold">{blocked ? 'In this category' : 'Deleted'}</p>
              <ul className="ml-5 list-disc text-ink-2">
                <li>
                  {plural(p.exams.length, 'exam')}
                  {p.exams.length > 0 && ': '}
                  {p.exams.map((e) => `${e.title} (${STATUS[e.status] ?? e.status})`).join(', ')}
                </li>
                <li>
                  {plural(p.subjects, 'subject')}, {plural(p.topics, 'topic')}, {plural(p.questions, 'question')} in both
                  banks, {plural(p.pictures, 'picture')}
                </li>
                {p.lessons && p.lessons.nodes > 0 && <li>{plural(p.lessons.nodes, 'lesson tree item')} in Learning</li>}
              </ul>
              {(p.keptSubjects.length > 0 || p.library.curricula > 0) && (
                <>
                  <p className="mt-2 font-semibold">Kept</p>
                  <ul className="ml-5 list-disc text-ink-2">
                    {p.keptSubjects.map((s) => (
                      <li key={s}>{s}</li>
                    ))}
                    {p.library.curricula > 0 && (
                      <li>
                        {plural(p.library.curricula, 'curriculum')} with {plural(p.library.books, 'book')} and{' '}
                        {plural(p.library.papers, 'past paper')} stay in the AI library, without a category
                      </li>
                    )}
                  </ul>
                </>
              )}
            </section>
            {!blocked && (
              <TextField
                label={`Type “${p.name}” to confirm`}
                value={typed}
                autoComplete="off"
                onChange={(e) => setTyped(e.target.value)}
              />
            )}
          </>
        ) : null}
        {remove.error instanceof ApiError && (
          <Alert tone="error" title="The category wasn’t deleted">
            <p>{remove.error.message}</p>
            {blockers.length > 1 && (
              <ul className="ml-5 list-disc">
                {blockers.slice(1).map((b) => (
                  <li key={b}>{b}</li>
                ))}
              </ul>
            )}
          </Alert>
        )}
        <div className="flex flex-wrap justify-end gap-3">
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          {p && !blocked && (
            <Button
              variant="danger"
              loading={remove.isPending}
              disabled={typed.trim() !== p.name.trim()}
              onClick={() => remove.mutate()}
            >
              Delete for good
            </Button>
          )}
        </div>
      </div>
    </Dialog>
  );
}
