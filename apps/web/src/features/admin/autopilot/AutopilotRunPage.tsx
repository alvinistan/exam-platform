import { Link, useParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft } from 'lucide-react';
import { Alert, Badge, Button, Card, ErrorState, Skeleton, type BadgeTone } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { RUN_LABEL, STAGE_LABEL, autopilotKeys, cancelAutopilot, useAutopilotRun, type Stage } from './api';

const STAGE_TONE: Record<Stage, BadgeTone> = {
  WAITING: 'neutral',
  WRITING: 'primary',
  CHECKING: 'primary',
  SENDING: 'primary',
  DONE: 'free',
  SKIPPED: 'neutral',
  FAILED: 'danger',
};

/** One book autopilot run: progress, what each topic got, and where to review the questions. */
export function AutopilotRunPage() {
  const { runId } = useParams();
  const queryClient = useQueryClient();
  const detail = useAutopilotRun(runId);
  const cancel = useMutation({
    mutationFn: () => cancelAutopilot(runId ?? ''),
    onSuccess: (d) => queryClient.setQueryData(autopilotKeys.run(d.run.id), d),
  });

  if (detail.isPending) {
    return (
      <div className="flex flex-col gap-3" aria-busy="true">
        <p role="status" className="sr-only">
          Loading the run…
        </p>
        <Skeleton className="h-10 w-2/3" />
        <Skeleton className="h-64 w-full" />
      </div>
    );
  }
  if (detail.isError) {
    return detail.error instanceof ApiError && detail.error.isNotFound ? (
      <ErrorState title="This run doesn’t exist" />
    ) : (
      <ErrorState title="We couldn’t load this run" onRetry={() => void detail.refetch()} />
    );
  }

  const { run, totals, topics } = detail.data;
  const finished = totals.done + totals.failed + totals.skipped;
  const percent = totals.topics === 0 ? 100 : Math.round((finished * 100) / totals.topics);
  return (
    <div className="flex flex-col gap-5">
      <Link to={`/admin/library/${run.materialId}`} className="flex w-fit items-center gap-1.5 text-sm font-semibold">
        <ArrowLeft aria-hidden="true" className="size-4" /> The book
      </Link>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="text-2xl font-extrabold tracking-tight">{run.examTitle}</h1>
          <p className="mt-1 text-[13.5px] text-muted">
            Book autopilot · {run.perTopic} questions per topic ({run.mixSimple}% Simple, {run.mixMedium}% Medium, {run.mixHard}%
            Hard) · {run.publicPercent}% to the Free Public bank
            {run.figuresPerTopic > 0 && ` · up to ${run.figuresPerTopic} picture questions per topic from the book’s figures`}
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <Badge tone={run.status === 'FAILED' ? 'danger' : run.status === 'RUNNING' ? 'primary' : 'neutral'}>
            {RUN_LABEL[run.status]}
          </Badge>
          {run.status === 'RUNNING' && (
            <Button variant="secondary" loading={cancel.isPending} onClick={() => cancel.mutate()}>
              Stop
            </Button>
          )}
        </div>
      </div>

      {run.error && <Alert tone={run.status === 'COMPLETED' ? 'warning' : 'error'} title={run.error} />}

      <Card className="flex flex-col gap-4 p-6">
        <div>
          <div className="flex justify-between text-[13.5px]">
            <span className="font-semibold">
              {finished} of {totals.topics} topics finished
            </span>
            <span>{percent}%</span>
          </div>
          <div
            className="mt-2 h-2.5 overflow-hidden rounded-full bg-surface-2"
            role="progressbar"
            aria-label="Topics finished"
            aria-valuemin={0}
            aria-valuemax={100}
            aria-valuenow={percent}
          >
            <div className="h-full rounded-full bg-primary" style={{ width: `${percent}%` }} />
          </div>
        </div>
        <dl className="grid grid-cols-2 gap-3 sm:grid-cols-4">
          {(
            [
              ['Written', totals.written],
              ['Free Public bank', totals.sentPublic],
              ['Main bank', totals.sentMain],
              ['Waiting for you to decide', totals.notSent],
            ] as const
          ).map(([label, value]) => (
            <div key={label}>
              <dt className="text-[13px] font-semibold text-muted">{label}</dt>
              <dd className="text-xl font-bold">{value}</dd>
            </div>
          ))}
        </dl>
        <p className="flex flex-wrap gap-x-4 gap-y-1 text-[13.5px]">
          <Link to="/review">Review the questions</Link>
          <Link to={`/admin/exams/${run.examId}`}>Open the exam (draft)</Link>
        </p>
      </Card>

      <Card className="overflow-x-auto p-0">
        <table className="w-full text-left text-[13.5px]">
          <caption className="sr-only">Topics of this run</caption>
          <thead className="border-b border-line text-[13px] text-muted">
            <tr>
              <th scope="col" className="px-4 py-3 font-semibold">
                Topic
              </th>
              <th scope="col" className="px-4 py-3 font-semibold">
                Stage
              </th>
              <th scope="col" className="px-4 py-3 text-right font-semibold">
                Written
              </th>
              <th scope="col" className="px-4 py-3 text-right font-semibold">
                Public
              </th>
              <th scope="col" className="px-4 py-3 text-right font-semibold">
                Main
              </th>
              <th scope="col" className="px-4 py-3 font-semibold">
                Note
              </th>
            </tr>
          </thead>
          <tbody className="divide-y divide-line">
            {topics.map((t) => (
              <tr key={t.id}>
                <td className="px-4 py-3">
                  <span className="block text-[12.5px] text-muted">{t.moduleTitle}</span>
                  {t.requestIds[0] ? <Link to={`/admin/ai/writing/${t.requestIds[0]}`}>{t.topicTitle}</Link> : t.topicTitle}
                </td>
                <td className="px-4 py-3">
                  <Badge tone={STAGE_TONE[t.stage]}>{STAGE_LABEL[t.stage]}</Badge>
                </td>
                <td className="px-4 py-3 text-right tabular-nums">{t.written}</td>
                <td className="px-4 py-3 text-right tabular-nums">{t.sentPublic}</td>
                <td className="px-4 py-3 text-right tabular-nums">{t.sentMain}</td>
                <td className="max-w-md px-4 py-3 text-muted">{t.note}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </Card>
    </div>
  );
}
