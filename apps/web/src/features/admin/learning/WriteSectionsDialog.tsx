import { useEffect, useRef, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Sparkles } from 'lucide-react';
import { Alert, Badge, Button, CheckboxField, Dialog, SelectField, Skeleton } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { learningAdminKeys } from './api';
import { applyGeneratedOutput, studioKeys, type GenerationRequest, type Qualification } from './studio/studioApi';
import { startNodeGeneration, syllabusKeys, useBatch, useNodePlan, type NodeBatch, type NodeItem } from './syllabusApi';

function message(error: unknown) {
  return error instanceof ApiError ? error.message : 'Please try again.';
}

const usd = (n: number) => `$${n.toFixed(n < 0.01 && n > 0 ? 4 : 2)}`;

type Saved = { state: 'saved' } | { state: 'failed'; message: string };

/**
 * Writes every section of every subtopic in a tree item with AI, each with the prompt that applies to it there. First
 * it shows what would be written, what is skipped and why, and the cost; then it queues the writing and, while open,
 * saves each lesson that passes its checks as a draft of its topic. Nothing is published: drafts are reviewed and
 * published in Topics as usual.
 */
export function WriteSectionsDialog({
  categoryId,
  nodeId,
  title,
  onClose,
}: {
  categoryId: string;
  nodeId: string;
  title: string;
  onClose: () => void;
}) {
  const queryClient = useQueryClient();
  const [qualification, setQualification] = useState<Qualification | ''>('');
  const [rewrite, setRewrite] = useState(false);
  const [batch, setBatch] = useState<NodeBatch | null>(null);
  const input = { categoryId, nodeId, qualification, rewrite };
  const plan = useNodePlan(input);
  const start = useMutation({
    mutationFn: () => startNodeGeneration(input),
    onSuccess: (b) => {
      setBatch(b);
      void queryClient.invalidateQueries({ queryKey: learningAdminKeys.all });
      void queryClient.invalidateQueries({ queryKey: syllabusKeys.all });
    },
  });

  return (
    <Dialog
      open
      onClose={onClose}
      title={`Write with AI: ${title}`}
      description="Every section of every subtopic in it, each from its own prompt. The lessons become drafts for you to review."
      className="max-w-3xl"
      footer={
        batch ? (
          <Button onClick={onClose}>Close</Button>
        ) : (
          <>
            <Button variant="ghost" onClick={onClose}>
              Cancel
            </Button>
            <Button
              disabled={!plan.data || plan.data.blockedReason !== null}
              loading={start.isPending}
              onClick={() => start.mutate()}
            >
              <Sparkles aria-hidden="true" className="size-4" />
              {plan.data && plan.data.requests > 0
                ? `Write ${plan.data.requests} ${plan.data.requests === 1 ? 'lesson' : 'lessons'}`
                : 'Write'}
            </Button>
          </>
        )
      }
    >
      {batch ? (
        <Progress batch={batch} />
      ) : (
        <div className="flex flex-col gap-4">
          <div className="flex flex-wrap items-end gap-4">
            <SelectField
              label="Level"
              value={qualification}
              onChange={(e) => setQualification(e.target.value as Qualification | '')}
            >
              <option value="">As each prompt says</option>
              <option value="AS">AS</option>
              <option value="A_LEVEL">A Level</option>
            </SelectField>
            <CheckboxField
              label="Write again what is written already"
              help="Off: topics with a lesson are left alone."
              checked={rewrite}
              onChange={(e) => setRewrite(e.target.checked)}
            />
          </div>
          {plan.isPending ? (
            <Skeleton className="h-40" />
          ) : plan.isError ? (
            <Alert tone="error" title="We couldn’t work out what to write">
              <p>{message(plan.error)}</p>
            </Alert>
          ) : (
            <>
              <Alert tone={plan.data.blockedReason ? 'warning' : 'info'} title={summary(plan.data.requests, plan.data.subtopics)}>
                <p>
                  {plan.data.model ? `On ${plan.data.model}: ` : ''}
                  {plan.data.free ? 'free' : `about ${usd(plan.data.costUsd)}`}
                  {!plan.data.free && ` (this month ${usd(plan.data.monthLeftUsd)} left)`}.
                </p>
                {plan.data.blockedReason && <p className="mt-1 font-semibold">{plan.data.blockedReason}</p>}
              </Alert>
              <PlanTable items={plan.data.items} />
            </>
          )}
          {start.isError && (
            <Alert tone="error" title="Nothing was started">
              <p>{message(start.error)}</p>
            </Alert>
          )}
        </div>
      )}
    </Dialog>
  );
}

function summary(requests: number, subtopics: number) {
  return `${requests} ${requests === 1 ? 'lesson' : 'lessons'} to write in ${subtopics} ${subtopics === 1 ? 'subtopic' : 'subtopics'}`;
}

function itemState(i: NodeItem): { label: string; tone: 'neutral' | 'free' | 'warning' | 'primary' } {
  if (i.written) return { label: 'Written already', tone: 'neutral' };
  if (i.blockedReason) return { label: 'Skipped', tone: 'warning' };
  if (i.newTopic) return { label: 'New topic', tone: 'primary' };
  return { label: 'Ready', tone: 'free' };
}

function PlanTable({ items }: { items: NodeItem[] }) {
  const subtopics = [...new Map(items.map((i) => [i.subtopicId, i.subtopicTitle])).entries()];
  return (
    <div className="max-h-[45vh] overflow-auto rounded-md border border-border">
      <table className="w-full text-left text-[14px]">
        <thead className="sticky top-0 bg-surface-2">
          <tr>
            <th className="px-3 py-2">Section</th>
            <th className="px-3 py-2">Topic</th>
            <th className="px-3 py-2">What happens</th>
          </tr>
        </thead>
        {subtopics.map(([id, name]) => (
          <tbody key={id}>
            <tr>
              <th colSpan={3} className="bg-surface px-3 pt-3 pb-1 font-bold">
                {name}
              </th>
            </tr>
            {items
              .filter((i) => i.subtopicId === id)
              .map((i) => {
                const s = itemState(i);
                return (
                  <tr key={`${i.sectionKey}-${i.topicId ?? 'new'}`} className="border-t border-border align-top">
                    <td className="px-3 py-2">{i.sectionName}</td>
                    <td className="px-3 py-2">{i.topicTitle}</td>
                    <td className="px-3 py-2">
                      <Badge tone={s.tone}>{s.label}</Badge>
                      {i.blockedReason && <p className="mt-1 text-[13px] text-muted">{i.blockedReason}</p>}
                      {!i.blockedReason && !i.written && i.prompts > 1 && (
                        <p className="mt-1 text-[13px] text-muted">{i.prompts} prompts</p>
                      )}
                    </td>
                  </tr>
                );
              })}
          </tbody>
        ))}
      </table>
    </div>
  );
}

const STATUS: Record<GenerationRequest['status'], string> = {
  QUEUED: 'Waiting',
  RUNNING: 'Writing…',
  SUCCEEDED: 'Written',
  FAILED_VALIDATION: 'Failed its checks',
  FAILED: 'Failed',
  CANCELLED: 'Cancelled',
};

/** Follows the batch and saves each lesson that passed its checks as a draft, one at a time. */
function Progress({ batch }: { batch: NodeBatch }) {
  const queryClient = useQueryClient();
  const requests = useBatch(batch.batchId);
  const [saved, setSaved] = useState<Record<string, Saved>>({});
  const busy = useRef(false);
  const editVersions = useRef<Record<string, number>>({});

  useEffect(() => {
    if (busy.current || !requests.data) return;
    const next = requests.data.find(
      (r) => r.status === 'SUCCEEDED' && r.outputFormat === 'LESSON_BLOCKS' && saved[r.id] === undefined,
    );
    if (!next) return;
    busy.current = true;
    const topic = next.sectionTopicId;
    const known = editVersions.current[topic];
    applyGeneratedOutput(topic, next.id, known === undefined ? 'NEW_DRAFT' : 'APPEND', known ?? null)
      .then((doc) => {
        const v = doc.document?.draft?.editVersion;
        if (v !== undefined) editVersions.current[topic] = v;
        setSaved((s) => ({ ...s, [next.id]: { state: 'saved' } }));
        void queryClient.invalidateQueries({ queryKey: studioKeys.all });
      })
      .catch((e: unknown) => setSaved((s) => ({ ...s, [next.id]: { state: 'failed', message: message(e) } })))
      .finally(() => {
        busy.current = false;
      });
  }, [requests.data, saved, queryClient]);

  const list = requests.data ?? batch.queued;
  const done = list.filter((r) => r.status !== 'QUEUED' && r.status !== 'RUNNING').length;
  const drafts = Object.values(saved).filter((s) => s.state === 'saved').length;
  const failed = list.filter((r) => r.status === 'FAILED' || r.status === 'FAILED_VALIDATION').length;
  return (
    <div className="flex flex-col gap-3">
      <Alert
        tone={done === list.length ? 'success' : 'info'}
        title={`${done} of ${list.length} written · ${drafts} saved as drafts`}
      >
        <p>
          {batch.topicsCreated > 0 && `${batch.topicsCreated} new topics added. `}
          Keep this open to save each lesson as a draft as it is written. If you close it, the writing goes on and you can add
          each lesson from its topic in the Content Studio.
          {failed > 0 && ` ${failed} failed; open their topics to see why and write them again.`}
        </p>
      </Alert>
      <div role="status" aria-live="polite" className="sr-only">
        {done} of {list.length} written, {drafts} saved as drafts
      </div>
      <ul aria-label="Lessons being written" className="flex max-h-[45vh] flex-col gap-1 overflow-auto">
        {list.map((r) => {
          const s = saved[r.id];
          return (
            <li key={r.id} className="flex flex-wrap items-center gap-2 rounded-md border border-border px-3 py-2 text-[14px]">
              <span className="font-semibold">{r.topicTitle}</span>
              <span className="text-muted">{r.sectionKey}</span>
              <Badge tone={r.status === 'SUCCEEDED' ? 'free' : r.status.startsWith('FAILED') ? 'warning' : 'neutral'}>
                {STATUS[r.status]}
              </Badge>
              {s === undefined && r.status === 'SUCCEEDED' && <Badge tone="primary">Saving draft…</Badge>}
              {s?.state === 'saved' && <Badge tone="free">Draft saved</Badge>}
              {s?.state === 'failed' && <span className="text-[13px] text-danger">{s.message}</span>}
              {r.status === 'FAILED_VALIDATION' && r.validation[0] && (
                <span className="text-[13px] text-muted">{r.validation[0].message}</span>
              )}
              {r.error && <span className="text-[13px] text-muted">{r.error}</span>}
            </li>
          );
        })}
      </ul>
    </div>
  );
}
