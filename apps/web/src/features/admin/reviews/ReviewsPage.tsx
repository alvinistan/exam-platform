import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Plus } from 'lucide-react';
import { Alert, Badge, Button, Card, CheckboxField, Dialog, EmptyState, ErrorState, SelectField, Skeleton, TextAreaField, TextField } from '@/components/ui';
import { siteReviewsKey, type SiteReview } from '@/features/home/api';
import { apiFetch } from '@/lib/api/client';
import { ApiError } from '@/lib/api/problem';

interface AdminReview extends SiteReview {
  published: boolean;
  version: number;
}

const key = ['admin', 'site-reviews'];

/** Admin → Student reviews: what real people said, for the home page. */
export function ReviewsPage() {
  const reviews = useQuery({ queryKey: key, queryFn: () => apiFetch<AdminReview[]>('/admin/catalog/reviews') });
  const [editing, setEditing] = useState<AdminReview | 'new' | null>(null);
  return (
    <div className="flex flex-col gap-5">
      <title>Student reviews · Edubito</title>
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <h1 className="text-2xl font-extrabold tracking-tight">Student reviews</h1>
          <p className="max-w-2xl text-muted">
            The home page shows the six newest published reviews. Add only words from real students or parents who agreed to it. The
            section stays hidden while there are none.
          </p>
        </div>
        <Button onClick={() => setEditing('new')}>
          <Plus aria-hidden="true" className="size-4" /> Add a review
        </Button>
      </div>
      {reviews.isPending ? (
        <Skeleton className="h-40" />
      ) : reviews.isError ? (
        <ErrorState title="We couldn’t load the reviews" onRetry={() => void reviews.refetch()} />
      ) : reviews.data.length === 0 ? (
        <Card>
          <EmptyState title="No reviews yet">
            <p>Ask students for a sentence or two, and for permission to show it with their first name.</p>
          </EmptyState>
        </Card>
      ) : (
        <ul className="flex flex-col gap-3" aria-label="Reviews">
          {reviews.data.map((r) => (
            <li key={r.id}>
              <Card className="flex flex-wrap items-start justify-between gap-4 p-5">
                <div className="max-w-2xl min-w-0">
                  <p className="flex flex-wrap items-center gap-2 font-bold">
                    {r.name}
                    {r.about && <span className="font-normal text-muted">{r.about}</span>}
                    <Badge tone={r.published ? 'free' : 'neutral'}>{r.published ? 'Shown' : 'Hidden'}</Badge>
                    {r.rating !== null && <span className="font-normal text-muted">{r.rating} of 5 stars</span>}
                  </p>
                  <p className="mt-1 break-words text-ink-2">{r.body}</p>
                </div>
                <Button size="sm" variant="secondary" aria-label={`Edit the review by ${r.name}`} onClick={() => setEditing(r)}>
                  Edit
                </Button>
              </Card>
            </li>
          ))}
        </ul>
      )}
      {editing && <ReviewDialog review={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
    </div>
  );
}

function ReviewDialog({ review, onClose }: { review: AdminReview | null; onClose: () => void }) {
  const queryClient = useQueryClient();
  const [name, setName] = useState(review?.name ?? '');
  const [about, setAbout] = useState(review?.about ?? '');
  const [body, setBody] = useState(review?.body ?? '');
  const [rating, setRating] = useState(review?.rating ? String(review.rating) : '');
  const [published, setPublished] = useState(review?.published ?? true);
  const [confirmed, setConfirmed] = useState(false);
  const done = () => {
    void queryClient.invalidateQueries({ queryKey: key });
    void queryClient.invalidateQueries({ queryKey: siteReviewsKey });
    onClose();
  };
  const save = useMutation({
    mutationFn: () => {
      const json = { name, about, body, rating: rating ? Number(rating) : null, published, confirmed };
      return review
        ? apiFetch(`/admin/catalog/reviews/${review.id}`, { method: 'PUT', json, headers: { 'If-Match': `"${review.version}"` } })
        : apiFetch('/admin/catalog/reviews', { method: 'POST', json });
    },
    onSuccess: done,
  });
  const remove = useMutation({
    mutationFn: () => apiFetch(`/admin/catalog/reviews/${review?.id}`, { method: 'DELETE' }),
    onSuccess: done,
  });
  const failure = save.error ?? remove.error;
  const errors = failure instanceof ApiError ? (failure.problem?.errors ?? []) : [];
  const about_ = (field: string) => errors.find((e) => e.field === field)?.message;
  return (
    <Dialog
      open
      onClose={onClose}
      title={review ? 'Edit the review' : 'Add a review'}
      footer={
        <>
          {review && (
            <Button variant="ghost" className="mr-auto" loading={remove.isPending} onClick={() => remove.mutate()}>
              Remove
            </Button>
          )}
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" form="review-form" loading={save.isPending} disabled={!confirmed}>
            Save
          </Button>
        </>
      }
    >
      <form
        id="review-form"
        noValidate
        className="flex flex-col gap-4"
        onSubmit={(e) => {
          e.preventDefault();
          if (confirmed) save.mutate();
        }}
      >
        <TextField label="Name" help="A first name is enough, above all for anyone under 18." maxLength={60} value={name} error={about_('name')} onChange={(e) => setName(e.target.value)} />
        <TextField label="Who they are (optional)" help="For example AS Biology student, or Parent." maxLength={80} value={about} error={about_('about')} onChange={(e) => setAbout(e.target.value)} />
        <TextAreaField label="What they said" help="Their own words, 10 to 400 characters." maxLength={400} value={body} error={about_('body')} onChange={(e) => setBody(e.target.value)} />
        <SelectField label="Stars" value={rating} onChange={(e) => setRating(e.target.value)}>
          <option value="">None given</option>
          {[5, 4, 3, 2, 1].map((n) => (
            <option key={n} value={n}>
              {n}
            </option>
          ))}
        </SelectField>
        <CheckboxField label="Show it on the home page" checked={published} onChange={(e) => setPublished(e.target.checked)} />
        <CheckboxField
          label="A real person wrote this and agreed to its use here"
          help="For someone under 18, a parent or guardian agreed too."
          checked={confirmed}
          onChange={(e) => setConfirmed(e.target.checked)}
        />
        {failure && (
          <Alert tone="error" title="Nothing was changed">
            <p>{errors[0]?.message ?? (failure instanceof ApiError ? failure.message : 'Try again.')}</p>
          </Alert>
        )}
      </form>
    </Dialog>
  );
}
