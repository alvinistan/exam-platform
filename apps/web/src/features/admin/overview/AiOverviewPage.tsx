import { useState } from 'react';
import { Link } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { RotateCcw } from 'lucide-react';
import { Alert, Badge, Button, Card, ErrorState, SelectField, Skeleton } from '@/components/ui';
import { money, taskLabel, type AiTask } from '@/features/admin/ai/api';
import { JOB_LABEL, overviewKeys, retryJob, useOverview, type Budget, type Day, type Group, type Overview } from './api';

const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });
const shortDay = new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'short', timeZone: 'UTC' });
const number = new Intl.NumberFormat();

const duration = (s: number | null) =>
  s === null ? '—' : s < 90 ? `${s} s` : s < 5400 ? `${Math.round(s / 60)} min` : `${Math.round(s / 3600)} h`;

/**
 * AI overview (AI extension Phase 13): spending against the budgets, day by day and by task and model, what the cache
 * saved, the health of background jobs, and work waiting for a person. Refreshes every minute.
 */
export function AiOverviewPage() {
  const [days, setDays] = useState(30);
  const overview = useOverview(days);
  return (
    <div className="flex flex-col gap-6">
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h1 className="text-2xl font-extrabold tracking-tight">AI overview</h1>
          <p className="mt-1 max-w-3xl text-[15px] text-muted">
            What AI costs, what it saved, and whether the background work is healthy. Days and budgets are in UTC.
          </p>
        </div>
        <div className="w-44">
          <SelectField label="Show" value={String(days)} onChange={(e) => setDays(Number(e.target.value))}>
            <option value="7">Last 7 days</option>
            <option value="30">Last 30 days</option>
            <option value="90">Last 90 days</option>
          </SelectField>
        </div>
      </div>
      {overview.isPending ? (
        <Skeleton className="h-96" />
      ) : overview.isError ? (
        <ErrorState title="Couldn’t load the overview" onRetry={() => void overview.refetch()} />
      ) : (
        <Content o={overview.data} />
      )}
    </div>
  );
}

function Content({ o }: { o: Overview }) {
  const w = o.waiting;
  const waiting = [
    { n: w.materialsToApprove, one: 'material to approve', many: 'materials to approve', to: '/admin/library' },
    { n: w.draftsToCheck, one: 'AI draft not checked yet', many: 'AI drafts not checked yet', to: '/admin/ai/writing' },
    {
      n: w.draftsToDecide,
      one: 'AI draft where you decide the answer',
      many: 'AI drafts where you decide the answer',
      to: '/admin/ai/writing',
    },
    {
      n: w.draftsToSend,
      one: 'AI draft ready to send to the question bank',
      many: 'AI drafts ready to send to the question bank',
      to: '/admin/ai/writing',
    },
    {
      n: w.labelsToApprove,
      one: 'diagram with labels to approve',
      many: 'diagrams with labels to approve',
      to: '/admin/categories',
    },
  ]
    .map((x) => ({ n: x.n, to: x.to, text: x.n === 1 ? x.one : x.many }))
    .filter((x) => x.n > 0);
  return (
    <>
      {o.warnings.length > 0 && (
        <ul className="flex flex-col gap-2" aria-label="Warnings">
          {o.warnings.map((x) => (
            <li key={x.message}>
              <Alert tone={x.level === 'DANGER' ? 'error' : 'warning'} title={x.message} />
            </li>
          ))}
        </ul>
      )}

      <div className="grid gap-4 md:grid-cols-3">
        <BudgetCard title="This month" budget={o.month} />
        <BudgetCard title="Today" budget={o.today} />
        <Card className="flex flex-col gap-1 p-5">
          <h2 className="text-[14px] font-semibold text-muted">Saved by the cache this month</h2>
          <p className="text-2xl font-extrabold">{money(o.monthSavedUsd)}</p>
          <p className="text-[14px] text-ink-2">
            {number.format(o.monthCachedCalls)} {o.monthCachedCalls === 1 ? 'request' : 'requests'} answered from{' '}
            {number.format(o.cachedEmbeddings)} saved embeddings, at no cost.
          </p>
        </Card>
      </div>

      <Card className="flex flex-col gap-3 p-5">
        <h2 className="font-bold">Spending per day</h2>
        <DailyChart days={o.days} />
      </Card>

      <div className="grid items-start gap-4 lg:grid-cols-2">
        <GroupTable title="This month by task" groups={o.byTask} label={(g) => taskLabel(g.key as AiTask)} />
        <GroupTable title="This month by model" groups={o.byModel} label={(g) => g.label} />
      </div>

      <Jobs o={o} />

      <Card className="flex flex-col gap-2 p-5">
        <h2 className="font-bold">Waiting for you</h2>
        {waiting.length === 0 ? (
          <p className="text-[14.5px] text-ink-2">Nothing is waiting.</p>
        ) : (
          <ul className="flex flex-col gap-1 text-[14.5px]">
            {waiting.map((x) => (
              <li key={x.text}>
                <Link to={x.to}>
                  <strong>{x.n}</strong> {x.text}
                </Link>
              </li>
            ))}
          </ul>
        )}
      </Card>
      <p className="text-[13px] text-muted">Updated {dateTime.format(new Date(o.generatedAt))}.</p>
    </>
  );
}

function BudgetCard({ title, budget: b }: { title: string; budget: Budget }) {
  const pct = b.percent;
  const tone = pct === null ? 'bg-border' : pct >= 100 ? 'bg-danger' : pct >= 80 ? 'bg-warning' : 'bg-primary';
  return (
    <Card className="flex flex-col gap-2 p-5">
      <h2 className="text-[14px] font-semibold text-muted">{title}</h2>
      <p className="text-2xl font-extrabold">
        {money(b.spentUsd)} <span className="text-[15px] font-semibold text-muted">of {money(b.limitUsd)}</span>
      </p>
      {pct === null ? (
        <p className="text-[14px] text-ink-2">
          The budget is $0: paid models are blocked. Set it in <Link to="/admin/ai">AI settings</Link>.
        </p>
      ) : (
        <>
          <div
            className="h-2 overflow-hidden rounded-full bg-surface-2"
            role="meter"
            aria-label={`${title}: ${pct}% of the budget used`}
            aria-valuemin={0}
            aria-valuemax={100}
            aria-valuenow={Math.min(pct, 100)}
          >
            <div className={`h-full rounded-full ${tone}`} style={{ width: `${Math.min(pct, 100)}%` }} />
          </div>
          <p className="text-[14px] text-ink-2">{pct}% used</p>
        </>
      )}
    </Card>
  );
}

/** One bar per UTC day; hover or focus a bar for its numbers, or open the table. */
function DailyChart({ days }: { days: Day[] }) {
  const [active, setActive] = useState<number>();
  const max = Math.max(...days.map((d) => d.costUsd), 0);
  const total = days.reduce((s, d) => s + d.costUsd, 0);
  const shown = active === undefined ? undefined : days[active];
  const H = 140;
  const step = 100 / days.length;
  return (
    <div className="flex flex-col gap-3">
      <p className="text-[14px] text-ink-2" aria-live="polite">
        {shown
          ? `${shortDay.format(new Date(shown.day))}: ${money(shown.costUsd)}, ${shown.calls} calls, ${shown.failed} failed, ${shown.blocked} blocked, ${shown.cached} from the cache`
          : `${money(total)} in ${days.length} days. Highest day ${money(max)}.`}
      </p>
      {max === 0 ? (
        <p className="rounded-md border border-dashed border-border p-6 text-center text-[14.5px] text-muted">
          Nothing was spent in these days.
        </p>
      ) : (
        <svg viewBox={`0 0 100 ${H}`} preserveAspectRatio="none" className="h-36 w-full" role="img" aria-label="Spending per day">
          <line
            x1="0"
            x2="100"
            y1={H - 0.5}
            y2={H - 0.5}
            className="stroke-border"
            strokeWidth="1"
            vectorEffect="non-scaling-stroke"
          />
          {days.map((d, i) => {
            const h = d.costUsd === 0 ? 0 : Math.max(2, ((H - 4) * d.costUsd) / max);
            return (
              <g key={d.day}>
                <rect
                  x={i * step}
                  y={0}
                  width={step}
                  height={H}
                  fill="transparent"
                  tabIndex={0}
                  aria-label={`${shortDay.format(new Date(d.day))}: ${money(d.costUsd)}`}
                  onMouseEnter={() => setActive(i)}
                  onMouseLeave={() => setActive(undefined)}
                  onFocus={() => setActive(i)}
                  onBlur={() => setActive(undefined)}
                />
                <rect
                  x={i * step + step * 0.15}
                  y={H - h}
                  width={step * 0.7}
                  height={h}
                  rx="0.6"
                  className={active === i ? 'fill-primary' : 'fill-primary/70'}
                  pointerEvents="none"
                />
              </g>
            );
          })}
        </svg>
      )}
      <div className="flex justify-between text-[12.5px] text-muted" aria-hidden="true">
        <span>{shortDay.format(new Date(days[0]?.day ?? ''))}</span>
        <span>{shortDay.format(new Date(days[days.length - 1]?.day ?? ''))}</span>
      </div>
      <details className="text-[14px]">
        <summary className="cursor-pointer font-semibold">Show as a table</summary>
        <div className="mt-2 overflow-x-auto">
          <table className="w-full text-left">
            <thead>
              <tr className="text-muted">
                <th className="py-1 pr-3 font-semibold">Day (UTC)</th>
                <th className="py-1 pr-3 font-semibold">Spent</th>
                <th className="py-1 pr-3 font-semibold">Calls</th>
                <th className="py-1 pr-3 font-semibold">Failed</th>
                <th className="py-1 pr-3 font-semibold">Blocked</th>
                <th className="py-1 font-semibold">From cache</th>
              </tr>
            </thead>
            <tbody>
              {[...days].reverse().map((d) => (
                <tr key={d.day} className="border-t border-border">
                  <td className="py-1 pr-3">{shortDay.format(new Date(d.day))}</td>
                  <td className="py-1 pr-3">{money(d.costUsd)}</td>
                  <td className="py-1 pr-3">{d.calls}</td>
                  <td className="py-1 pr-3">{d.failed}</td>
                  <td className="py-1 pr-3">{d.blocked}</td>
                  <td className="py-1">{d.cached}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </details>
    </div>
  );
}

function GroupTable({ title, groups, label }: { title: string; groups: Group[]; label: (g: Group) => string }) {
  return (
    <Card className="flex min-w-0 flex-col gap-3 p-5">
      <h2 className="font-bold">{title}</h2>
      {groups.length === 0 ? (
        <p className="text-[14.5px] text-ink-2">No AI calls this month.</p>
      ) : (
        <div className="overflow-x-auto">
          <table className="w-full text-left text-[14px]">
            <thead>
              <tr className="text-muted">
                <th className="py-1 pr-3 font-semibold">{title.endsWith('task') ? 'Task' : 'Model'}</th>
                <th className="py-1 pr-3 font-semibold">Spent</th>
                <th className="py-1 pr-3 font-semibold">Calls</th>
                <th className="py-1 pr-3 font-semibold">Failed</th>
                <th className="py-1 font-semibold">Average time</th>
              </tr>
            </thead>
            <tbody>
              {groups.map((g) => (
                <tr key={g.key} className="border-t border-border">
                  <td className="py-1.5 pr-3">
                    {label(g)}
                    {g.cached > 0 && <span className="block text-[12.5px] text-muted">+{g.cached} from cache</span>}
                  </td>
                  <td className="py-1.5 pr-3">{money(g.costUsd)}</td>
                  <td className="py-1.5 pr-3">{number.format(g.calls)}</td>
                  <td className="py-1.5 pr-3">
                    {g.failed > 0 ? <Badge tone="danger">{g.failed}</Badge> : 0}
                    {g.blocked > 0 && <span className="ml-1 text-[12.5px] text-muted">({g.blocked} blocked)</span>}
                  </td>
                  <td className="py-1.5">{g.avgLatencyMs === null ? '—' : `${(g.avgLatencyMs / 1000).toFixed(1)} s`}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </Card>
  );
}

function Jobs({ o }: { o: Overview }) {
  const queryClient = useQueryClient();
  const [done, setDone] = useState<string[]>([]);
  const retry = useMutation({
    mutationFn: retryJob,
    onSuccess: (_, id) => {
      setDone((d) => [...d, id]);
      void queryClient.invalidateQueries({ queryKey: overviewKeys.all });
    },
  });
  return (
    <Card className="flex min-w-0 flex-col gap-3 p-5">
      <h2 className="font-bold">Background jobs</h2>
      {o.jobs.length === 0 ? (
        <p className="text-[14.5px] text-ink-2">No jobs in the last 7 days.</p>
      ) : (
        <div className="overflow-x-auto">
          <table className="w-full text-left text-[14px]">
            <thead>
              <tr className="text-muted">
                <th className="py-1 pr-3 font-semibold">Job</th>
                <th className="py-1 pr-3 font-semibold">Waiting</th>
                <th className="py-1 pr-3 font-semibold">Running</th>
                <th className="py-1 pr-3 font-semibold">Done (7 days)</th>
                <th className="py-1 pr-3 font-semibold">Failed (7 days)</th>
                <th className="py-1 font-semibold">Usual run</th>
              </tr>
            </thead>
            <tbody>
              {o.jobs.map((j) => (
                <tr key={j.type} className="border-t border-border">
                  <td className="py-1.5 pr-3">{JOB_LABEL[j.type] ?? j.type}</td>
                  <td className="py-1.5 pr-3">
                    {j.queued}
                    {j.oldestWaitingSeconds !== null && (
                      <span className="block text-[12.5px] text-muted">oldest {duration(j.oldestWaitingSeconds)}</span>
                    )}
                  </td>
                  <td className="py-1.5 pr-3">
                    {j.running}
                    {j.stuck > 0 && (
                      <Badge tone="danger" className="ml-1">
                        {j.stuck} stuck
                      </Badge>
                    )}
                  </td>
                  <td className="py-1.5 pr-3">{j.succeeded}</td>
                  <td className="py-1.5 pr-3">{j.failed > 0 ? <Badge tone="danger">{j.failed}</Badge> : 0}</td>
                  <td className="py-1.5">{duration(j.avgRunSeconds)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {o.recentFailures.length > 0 && (
        <div className="flex flex-col gap-2">
          <h3 className="text-[15px] font-semibold">Recent failures</h3>
          <ul className="flex flex-col gap-2">
            {o.recentFailures.map((f) => (
              <li key={f.id} className="flex flex-wrap items-start justify-between gap-2 rounded-md border border-border p-3">
                <div className="min-w-56 flex-1 text-[14px]">
                  <p className="font-semibold">
                    {JOB_LABEL[f.type] ?? f.type} · {dateTime.format(new Date(f.finishedAt))}
                  </p>
                  <p className="text-ink-2">
                    {f.error ?? 'No reason was recorded.'} ({f.attempts} {f.attempts === 1 ? 'try' : 'tries'})
                  </p>
                </div>
                {done.includes(f.id) ? (
                  <Badge tone="free">Queued again</Badge>
                ) : (
                  <Button
                    size="sm"
                    variant="secondary"
                    loading={retry.isPending && retry.variables === f.id}
                    onClick={() => retry.mutate(f.id)}
                  >
                    <RotateCcw aria-hidden="true" className="size-4" /> Try again
                  </Button>
                )}
              </li>
            ))}
          </ul>
          {retry.isError && <Alert tone="error" title="That job can’t be tried again. It may have been cancelled or replaced." />}
        </div>
      )}
    </Card>
  );
}
