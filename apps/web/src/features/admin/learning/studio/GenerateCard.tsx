import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Sparkles } from 'lucide-react';
import type { Editor } from '@tiptap/react';
import { Alert, Badge, Button, Card, Dialog, SelectField, Skeleton } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { LessonReadOnly } from './LessonEditor';
import {
  applyGeneratedOutput,
  cancelGeneration,
  generationKeys,
  startGeneration,
  studioKeys,
  useGenerationPlan,
  useTopicGenerations,
  type GenerationRequest,
  type GenerationStatus,
  type Qualification,
} from './studioApi';

function message(error: unknown) {
  return error instanceof ApiError ? error.message : 'Please try again.';
}

const STATUS: Record<GenerationStatus, { label: string; tone: 'neutral' | 'primary' | 'free' | 'warning' }> = {
  QUEUED: { label: 'Waiting', tone: 'neutral' },
  RUNNING: { label: 'Writing…', tone: 'primary' },
  SUCCEEDED: { label: 'Ready', tone: 'free' },
  FAILED_VALIDATION: { label: 'Failed its checks', tone: 'warning' },
  FAILED: { label: 'Failed', tone: 'warning' },
  CANCELLED: { label: 'Cancelled', tone: 'neutral' },
};

function money(n: number) {
  return n === 0 ? '$0' : n < 0.01 ? '< $0.01' : `$${n.toFixed(2)}`;
}

/**
 * Admin → Content Studio → Generate (Learning Phase 8, DESIGN §5.3): what writing this topic with AI would use and
 * cost, the requests made for it, and their output. Output only ever goes into a draft; publishing needs review.
 */
export function GenerateCard({
  topicId,
  draft,
}: {
  topicId: string;
  /** With an open draft: the editor, its save state and edit version. Without one: null. */
  draft: {
    editor: Editor | null;
    saved: boolean;
    editVersion: () => number;
    onInserted: (requestId: string) => void;
  } | null;
}) {
  const queryClient = useQueryClient();
  const [qualification, setQualification] = useState<Qualification | ''>('');
  const [confirmReuse, setConfirmReuse] = useState<{ versionNumber: number; status: string }[] | null>(null);
  const [selected, setSelected] = useState<string | null>(null);
  const plan = useGenerationPlan(topicId, qualification);
  const requests = useTopicGenerations(topicId);
  const start = useMutation({
    mutationFn: (confirm: boolean) => startGeneration(topicId, qualification, confirm),
    onSuccess: (batch) => {
      setConfirmReuse(null);
      setSelected(batch.requests[0]?.id ?? null);
      void queryClient.invalidateQueries({ queryKey: generationKeys.all });
    },
    onError: (e) => {
      const reuse =
        e instanceof ApiError
          ? (e.problem as { reuse?: { versionNumber: number; status: string }[] } | undefined)?.reuse
          : undefined;
      if (reuse?.length) setConfirmReuse(reuse);
    },
  });
  const p = plan.data;
  const shown = requests.data?.find((r) => r.id === selected) ?? requests.data?.[0] ?? null;

  return (
    <Card className="flex flex-col gap-3 p-4">
      <h3 className="flex items-center gap-1.5 font-bold">
        <Sparkles aria-hidden="true" className="size-4 text-primary" /> Write with AI
      </h3>
      <SelectField
        label="Qualification"
        value={qualification}
        onChange={(e) => setQualification(e.target.value as Qualification | '')}
      >
        <option value="">As the prompt says</option>
        <option value="AS">AS</option>
        <option value="A_LEVEL">A Level</option>
      </SelectField>
      {plan.isPending ? (
        <Skeleton className="h-16 w-full" />
      ) : plan.isError ? (
        <Alert tone="error" title="We couldn’t check this topic">
          <p>{message(plan.error)}</p>
        </Alert>
      ) : (
        <>
          {p?.items.map((i) => (
            <div key={i.promptId} className="text-[13px]">
              <p className="font-semibold">
                {i.promptName} <span className="font-normal text-muted">(version {i.versionNumber})</span>
              </p>
              <p className="text-muted">
                {i.evidence.length} approved {i.evidence.length === 1 ? 'record' : 'records'}
                {i.packageLabel && ` from ${i.packageLabel}`}
                {i.qualification && `, ${i.qualification === 'AS' ? 'AS only' : 'AS and A Level'}`}
              </p>
              {i.evidence.length > 0 && (
                <details>
                  <summary className="cursor-pointer">Which records</summary>
                  <ul className="mt-1" aria-label={`Evidence for ${i.promptName}`}>
                    {i.evidence.map((e) => (
                      <li key={e.id}>
                        <span className="font-mono">{e.id}</span> {e.title}
                      </li>
                    ))}
                  </ul>
                </details>
              )}
            </div>
          ))}
          {p && (
            <p className="text-[13px] text-muted">
              {p.model ? `${p.model}: ${p.free ? 'free' : `about ${money(p.costUsd)}`}` : 'No writing model chosen.'}
            </p>
          )}
          {p?.blockedReason && (
            <Alert tone="warning" title="Can’t write this topic yet">
              <p>{p.blockedReason}</p>
            </Alert>
          )}
          {start.isError && !confirmReuse && (
            <Alert tone="error" title="Nothing was started">
              <p>{message(start.error)}</p>
            </Alert>
          )}
          <div>
            <Button loading={start.isPending} disabled={!p || p.blockedReason !== null} onClick={() => start.mutate(false)}>
              Generate
            </Button>
          </div>
        </>
      )}

      {requests.data && requests.data.length > 0 && (
        <div className="flex flex-col gap-2 border-t border-border pt-3">
          <ul className="flex flex-col gap-1 text-[13px]" aria-label="AI requests">
            {requests.data.slice(0, 5).map((r) => (
              <li key={r.id}>
                <button
                  type="button"
                  aria-pressed={shown?.id === r.id}
                  onClick={() => setSelected(r.id)}
                  className="flex w-full flex-wrap items-center gap-1 rounded px-1 py-0.5 text-left hover:bg-surface-2"
                >
                  <span className="mr-auto">
                    {new Date(r.createdAt).toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' })} · {r.promptName}
                  </span>
                  <Badge tone={STATUS[r.status].tone}>{STATUS[r.status].label}</Badge>
                </button>
              </li>
            ))}
          </ul>
          {shown && <RequestView key={shown.id} topicId={topicId} request={shown} draft={draft} />}
        </div>
      )}

      {confirmReuse && (
        <Dialog
          open
          onClose={() => setConfirmReuse(null)}
          title="This prompt already wrote a version of this topic"
          description={`Version ${confirmReuse[0]?.versionNumber} (${confirmReuse[0]?.status.toLowerCase()}) came from the same prompt version. You can keep using it, or write a new one.`}
          footer={
            <>
              <Button variant="secondary" onClick={() => setConfirmReuse(null)}>
                Keep the existing version
              </Button>
              <Button loading={start.isPending} onClick={() => start.mutate(true)}>
                Generate anyway
              </Button>
            </>
          }
        >
          {null}
        </Dialog>
      )}
    </Card>
  );
}

function RequestView({
  topicId,
  request,
  draft,
}: {
  topicId: string;
  request: GenerationRequest;
  draft: {
    editor: Editor | null;
    saved: boolean;
    editVersion: () => number;
    onInserted: (requestId: string) => void;
  } | null;
}) {
  const queryClient = useQueryClient();
  const [notice, setNotice] = useState<string | null>(null);
  const cancel = useMutation({
    mutationFn: () => cancelGeneration(request.id),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: generationKeys.all }),
  });
  const apply = useMutation({
    mutationFn: (mode: 'NEW_DRAFT' | 'APPEND') =>
      applyGeneratedOutput(topicId, request.id, mode, mode === 'APPEND' && draft ? draft.editVersion() : null),
    onSuccess: (d) => {
      queryClient.setQueryData(studioKeys.topic(topicId), d);
      void queryClient.invalidateQueries({ queryKey: [...studioKeys.all, 'states'] });
    },
  });
  const doc = request.output?.doc;
  const insert = (replace: boolean) => {
    const editor = draft?.editor;
    if (!editor || !doc?.content) return;
    const chain = editor.chain().focus();
    if (replace) {
      const { from, to } = editor.state.selection;
      chain.insertContentAt({ from, to }, doc.content).run();
    } else {
      chain.insertContent(doc.content).run();
    }
    draft.onInserted(request.id);
    setNotice(replace ? 'Output put in place of the selection.' : 'Output inserted at the cursor.');
  };

  return (
    <section aria-label="AI output" className="flex flex-col gap-2">
      {(request.status === 'QUEUED' || request.status === 'RUNNING') && (
        <div className="flex items-center justify-between gap-2 text-[13px]">
          <span role="status">{request.status === 'QUEUED' ? 'Waiting to start…' : 'Writing…'}</span>
          <Button size="sm" variant="ghost" loading={cancel.isPending} onClick={() => cancel.mutate()}>
            Cancel
          </Button>
        </div>
      )}
      {request.status === 'FAILED' && (
        <Alert tone="error" title="The AI call failed">
          <p>{request.error}</p>
        </Alert>
      )}
      {request.status === 'FAILED_VALIDATION' && (
        <Alert tone="warning" title="The output failed its checks, so it can’t be used">
          <ul className="list-disc pl-5 text-[13px]">
            {request.validation.slice(0, 8).map((v, i) => (
              <li key={i}>{v.message}</li>
            ))}
          </ul>
          {request.output?.raw && (
            <details className="mt-1 text-[13px]">
              <summary className="cursor-pointer">What came back</summary>
              <pre className="mt-1 max-h-48 overflow-auto whitespace-pre-wrap">{request.output.raw}</pre>
            </details>
          )}
        </Alert>
      )}
      {request.status === 'SUCCEEDED' && request.outputFormat === 'JSON' && (
        <pre className="max-h-48 overflow-auto rounded bg-surface-2 p-2 text-[12px] whitespace-pre-wrap">
          {JSON.stringify(request.output?.json, null, 2)}
        </pre>
      )}
      {request.status === 'SUCCEEDED' && doc && (
        <>
          <div className="max-h-80 overflow-y-auto rounded-md border border-border">
            <LessonReadOnly body={doc} media={{}} label="AI output" />
          </div>
          <p className="text-[13px] text-muted">
            Cites {request.output?.citations?.join(', ') || 'nothing'} · {request.model ?? 'model'} · {money(request.costUsd)}
          </p>
          {request.output?.editorialNote && (
            <details className="rounded-md border border-border px-3 py-2 text-[13px]">
              <summary className="cursor-pointer font-semibold">The AI’s note to the reviewer</summary>
              <p className="mt-1 whitespace-pre-wrap">{request.output.editorialNote}</p>
            </details>
          )}
          <p className="text-[13px] text-muted">Check it before use: it becomes part of a draft, which still needs review.</p>
          {draft ? (
            <div className="flex flex-wrap gap-1">
              <Button size="sm" variant="secondary" disabled={!draft.editor} onClick={() => insert(false)}>
                Insert at cursor
              </Button>
              <Button size="sm" variant="secondary" disabled={!draft.editor} onClick={() => insert(true)}>
                Replace selection
              </Button>
              <Button
                size="sm"
                variant="secondary"
                disabled={!draft.saved}
                loading={apply.isPending}
                onClick={() => apply.mutate('APPEND')}
              >
                Add to end of draft
              </Button>
            </div>
          ) : (
            <div>
              <Button size="sm" loading={apply.isPending} onClick={() => apply.mutate('NEW_DRAFT')}>
                Start a draft with it
              </Button>
            </div>
          )}
          {draft && !draft.saved && <p className="text-[12px] text-muted">“Add to end” waits until the draft is saved.</p>}
          {notice && (
            <p role="status" className="text-[13px] text-success-ink">
              {notice}
            </p>
          )}
          {apply.isError && (
            <Alert tone="error" title="The output wasn’t added">
              <p>{message(apply.error)}</p>
            </Alert>
          )}
        </>
      )}
    </section>
  );
}
