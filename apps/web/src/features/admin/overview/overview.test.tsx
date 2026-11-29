import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const admin = signedIn({ roles: ['ADMIN', 'STUDENT'] });

const day = (d: string, cost: number) => ({
  day: d,
  costUsd: cost,
  calls: cost > 0 ? 4 : 0,
  failed: 0,
  blocked: 0,
  cached: 1,
  savedUsd: 0.001,
});

const overview = {
  generatedAt: '2026-11-30T10:00:00Z',
  month: { limitUsd: 10, spentUsd: 8.4, percent: 84 },
  today: { limitUsd: 0, spentUsd: 0, percent: null },
  jobLimitUsd: 1,
  monthSavedUsd: 0.0312,
  monthCachedCalls: 41,
  cachedEmbeddings: 950,
  warnings: [{ level: 'WARNING', area: 'BUDGET', message: "This month's AI budget is 84% used ($8.40 of $10)." }],
  days: [day('2026-11-28', 1.2), day('2026-11-29', 0), day('2026-11-30', 0.6)],
  byTask: [
    {
      key: 'GENERATION',
      label: 'GENERATION',
      calls: 12,
      failed: 1,
      blocked: 0,
      cached: 0,
      tokensIn: 1,
      tokensOut: 1,
      costUsd: 6.1,
      savedUsd: 0,
      avgLatencyMs: 8400,
    },
  ],
  byModel: [],
  jobs: [
    {
      type: 'INDEXING',
      queued: 2,
      running: 1,
      stuck: 1,
      succeeded: 9,
      failed: 1,
      cancelled: 0,
      oldestWaitingSeconds: 400,
      avgRunSeconds: 12,
    },
  ],
  recentFailures: [
    { id: 'job-1', type: 'GENERATION', error: 'The provider answered 500', attempts: 3, finishedAt: '2026-11-30T09:00:00Z' },
  ],
  waiting: { materialsToApprove: 2, draftsToCheck: 0, draftsToDecide: 1, draftsToSend: 0, labelsToApprove: 0 },
};

describe('AI overview', () => {
  it('shows spending against the budgets, warnings, jobs and waiting work, and retries a failed job', async () => {
    const retried: string[] = [];
    mockApi({
      ...admin,
      'GET /api/admin/ai/overview': () => jsonResponse(overview),
      'POST /api/admin/ai/jobs/job-1/retry': () => {
        retried.push('job-1');
        return jsonResponse({});
      },
    });
    renderRoute('/admin/ai/overview');
    expect(await screen.findByText("This month's AI budget is 84% used ($8.40 of $10).")).toBeInTheDocument();
    expect(screen.getByRole('meter', { name: 'This month: 84% of the budget used' })).toHaveAttribute('aria-valuenow', '84');
    expect(screen.getByText(/The budget is \$0: paid models are blocked/)).toBeInTheDocument();
    expect(screen.getByText(/41 requests answered from 950 saved embeddings/)).toBeInTheDocument();
    expect(screen.getByText('$1.80 in 3 days. Highest day $1.20.')).toBeInTheDocument();
    expect(screen.getByText('AI question writing')).toBeInTheDocument();
    expect(screen.getByText('1 stuck')).toBeInTheDocument();
    expect(screen.getByText('oldest 7 min')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: '2 materials to approve' })).toHaveAttribute('href', '/admin/library');

    const failure = screen.getByText(/The provider answered 500/).closest('li');
    if (!failure) throw new Error('no failure');
    await userEvent.click(within(failure).getByRole('button', { name: 'Try again' }));
    await waitFor(() => expect(retried).toEqual(['job-1']));
    expect(await within(failure).findByText('Queued again')).toBeInTheDocument();
  });
});
