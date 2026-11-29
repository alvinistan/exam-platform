import { useState } from 'react';
import { Link } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Network, RefreshCw, Sparkles } from 'lucide-react';
import { Alert, Button, Card, Skeleton } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { aiKeys, embedNow, reindex, suggestConcepts, useIndexStatus } from './api';

const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

/** How much of an approved material can be searched (AI extension Phase 5). */
export function IndexCard({ materialId, approved }: { materialId: string; approved: boolean }) {
  const queryClient = useQueryClient();
  const status = useIndexStatus(materialId, approved);
  const [notice, setNotice] = useState<string>();
  const [error, setError] = useState<string>();
  const onError = (e: unknown) => setError(e instanceof ApiError ? e.message : 'That didn’t work. Try again.');
  const refresh = () => void queryClient.invalidateQueries({ queryKey: aiKeys.index(materialId) });
  const index = useMutation({
    mutationFn: () => reindex(materialId),
    onSuccess: () => {
      setError(undefined);
      setNotice('Indexing queued. Refresh in a minute to see the result.');
      refresh();
    },
    onError,
  });
  const embed = useMutation({
    mutationFn: () => embedNow(materialId),
    onSuccess: () => {
      setError(undefined);
      setNotice('Embeddings queued. Progress shows under background jobs.');
      refresh();
    },
    onError,
  });
  const concepts = useMutation({
    mutationFn: () => suggestConcepts(materialId),
    onSuccess: () => {
      setError(undefined);
      setNotice('Concept suggestions queued. They appear on the knowledge map for you to review.');
    },
    onError,
  });
  if (!approved) return null;
  const s = status.data;
  return (
    <Card className="flex flex-col gap-4 p-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-lg font-bold">Search index</h2>
        <div className="flex flex-wrap gap-2">
          <Button variant="secondary" size="sm" loading={index.isPending} onClick={() => index.mutate()}>
            <RefreshCw aria-hidden="true" className="size-4" /> Index again
          </Button>
          {s?.canEmbed && s.embedded < s.chunks && (
            <Button variant="secondary" size="sm" loading={embed.isPending} onClick={() => embed.mutate()}>
              <Sparkles aria-hidden="true" className="size-4" /> Make embeddings
            </Button>
          )}
          {s?.chunkedAt && (
            <Button variant="secondary" size="sm" loading={concepts.isPending} onClick={() => concepts.mutate()}>
              <Network aria-hidden="true" className="size-4" /> Suggest concepts
            </Button>
          )}
        </div>
      </div>
      {notice && <Alert tone="success" title={notice} />}
      {error && <Alert tone="error" title={error} />}
      {status.isPending ? (
        <Skeleton className="h-16" />
      ) : !s ? (
        <p className="text-ink-2">The search index couldn’t be loaded.</p>
      ) : s.chunkedAt === null ? (
        <p role="status" className="text-ink-2">
          Not indexed yet. Approved material is indexed in the background within a minute or so.
        </p>
      ) : (
        <>
          <p className="text-ink-2">
            {s.chunks} searchable pieces, indexed {dateTime.format(new Date(s.chunkedAt))}.{' '}
            {s.embeddingModel
              ? `${s.embedded} of ${s.chunks} have embeddings from ${s.embeddingModel}, for meaning search.`
              : 'Keyword search only: no embedding model is set up.'}
          </p>
          {!s.embeddingModel && (
            <p className="text-[14px] text-muted">
              Choose an embedding model in <Link to="/admin/ai">AI settings</Link> to search by meaning as well.
            </p>
          )}
          <p className="flex flex-wrap gap-4 text-[14px]">
            <Link to="/admin/ai/search">Try a search</Link>
            <Link to="/admin/ai/map">Open the knowledge map</Link>
          </p>
          <p className="text-[13px] text-muted">
            Suggest concepts uses the model chosen for reading in AI settings (it may cost money). Suggestions wait for your
            approval on the knowledge map.
          </p>
        </>
      )}
    </Card>
  );
}
