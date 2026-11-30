import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { jsonResponse, mockApi, renderRoute, renderUi, signedIn } from '@/test/render';
import { clearSession } from '@/lib/auth/session';
import { AutopilotCard } from './AutopilotCard';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const admin = signedIn({ roles: ['ADMIN', 'STUDENT'] });

const run = {
  id: 'run-1',
  materialId: 'mat-1',
  examId: 'exam-1',
  examTitle: 'Biology 2e practice',
  categoryId: 'cat-1',
  perTopic: 5,
  mixSimple: 40,
  mixMedium: 40,
  mixHard: 20,
  publicPercent: 20,
  figuresPerTopic: 2,
  status: 'RUNNING',
  error: null,
  createdAt: '2026-11-30T10:00:00Z',
  finishedAt: null,
};

const topic = (position: number, title: string, stage: string, extra: Record<string, unknown> = {}) => ({
  id: `t-${position}`,
  position,
  moduleTitle: 'Photosynthesis',
  topicTitle: title,
  stage,
  requestIds: stage === 'WAITING' ? [] : [`req-${position}`],
  written: 0,
  sentPublic: 0,
  sentMain: 0,
  notSent: 0,
  note: null,
  ...extra,
});

describe('Book autopilot', () => {
  it('previews the plan and cost, then starts and opens the run', async () => {
    const started: unknown[] = [];
    mockApi({
      ...admin,
      'GET /api/admin/ai/autopilot': () => jsonResponse([]),
      'GET /api/admin/catalog/categories': () =>
        jsonResponse([{ id: 'cat-9', name: 'Cambridge', slug: 'cambridge', status: 'ACTIVE', version: 0 }]),
      'POST /api/admin/ai/autopilot/preview': () =>
        jsonResponse({
          material: 'Biology 2e',
          chapters: 2,
          topics: 3,
          skipped: 1,
          questions: 15,
          writingCostUsd: 0.42,
          free: false,
          plan: [
            { sectionId: 's1', chapter: 'Photosynthesis', topic: 'The light reactions', nodeId: 'n1', note: null },
            { sectionId: 's2', chapter: 'Respiration', topic: 'Glycolysis', nodeId: null, note: 'Not on the map' },
          ],
          blockers: [],
          notes: ['The cost shown is for writing, estimated from the first topic.'],
        }),
      'POST /api/admin/ai/autopilot': ({ body }) => {
        started.push(body);
        return jsonResponse({ run, totals: {}, topics: [] }, 202);
      },
    });
    renderUi(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <MemoryRouter initialEntries={['/admin/library/mat-1']}>
          <Routes>
            <Route path="/admin/library/:id" element={<AutopilotCard materialId="mat-1" title="Biology 2e" ready />} />
            <Route path="/admin/ai/autopilot/:runId" element={<p>Run page</p>} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );
    await userEvent.click(screen.getByRole('button', { name: 'Make an exam from this book' }));
    const dialog = await screen.findByRole('dialog', { name: 'Make an exam from this book' });
    expect(within(dialog).getByRole('button', { name: 'Start' })).toBeDisabled();

    await userEvent.clear(within(dialog).getByLabelText('Medium %'));
    await userEvent.type(within(dialog).getByLabelText('Medium %'), '50');
    expect(within(dialog).getByText('Simple, Medium and Hard add up to 110%, not 100%.')).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Preview' })).toBeDisabled();
    await userEvent.clear(within(dialog).getByLabelText('Medium %'));
    await userEvent.type(within(dialog).getByLabelText('Medium %'), '40');

    await userEvent.clear(within(dialog).getByLabelText('Picture questions per topic'));
    await userEvent.type(within(dialog).getByLabelText('Picture questions per topic'), '1');

    await userEvent.type(within(dialog).getByLabelText('New category name'), 'OpenStax Biology');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Preview' }));
    expect(await within(dialog).findByText('2 chapters, 3 topics, about 15 questions')).toBeInTheDocument();
    expect(within(dialog).getByText('Estimated writing cost: $0.42')).toBeInTheDocument();
    expect(within(dialog).getByText('1 parts aren’t on the knowledge map and will be skipped.')).toBeInTheDocument();

    await userEvent.click(within(dialog).getByRole('button', { name: 'Start' }));
    expect(await screen.findByText('Run page')).toBeInTheDocument();
    expect(started).toEqual([
      {
        materialId: 'mat-1',
        categoryId: null,
        newCategoryName: 'OpenStax Biology',
        examTitle: 'Biology 2e',
        settings: { perTopic: 5, simple: 40, medium: 40, hard: 20, publicPercent: 20, figures: 1 },
      },
    ]);
  });

  it('shows a run’s progress per topic and can stop it', async () => {
    let cancelled = false;
    const detail = () => ({
      run: {
        ...run,
        status: cancelled ? 'CANCELLED' : 'RUNNING',
        error: cancelled ? 'Cancelled. Questions already sent stay.' : null,
      },
      totals: { topics: 3, done: 1, failed: 1, skipped: 0, written: 9, sentPublic: 1, sentMain: 3, notSent: 1 },
      topics: [
        topic(0, 'The light reactions', 'DONE', { written: 5, sentPublic: 1, sentMain: 3, notSent: 1 }),
        topic(1, 'The Calvin cycle', 'FAILED', { note: 'Nothing could be written from this topic’s pages.' }),
        topic(2, 'Glycolysis', 'WRITING'),
      ],
    });
    mockApi({
      ...admin,
      'GET /api/admin/ai/autopilot/run-1': () => jsonResponse(detail()),
      'POST /api/admin/ai/autopilot/run-1/cancel': () => {
        cancelled = true;
        return jsonResponse(detail());
      },
    });
    renderRoute('/admin/ai/autopilot/run-1');
    expect(await screen.findByRole('heading', { name: 'Biology 2e practice', level: 1 })).toBeInTheDocument();
    expect(screen.getByRole('progressbar', { name: 'Topics finished' })).toHaveAttribute('aria-valuenow', '67');
    expect(screen.getByText('2 of 3 topics finished')).toBeInTheDocument();
    const row = screen.getByRole('link', { name: 'The light reactions' }).closest('tr');
    if (!row) throw new Error('no row');
    expect(within(row).getByText('Done')).toBeInTheDocument();
    expect(screen.getByText('Nothing could be written from this topic’s pages.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open the exam (draft)' })).toHaveAttribute('href', '/admin/exams/exam-1');

    await userEvent.click(screen.getByRole('button', { name: 'Stop' }));
    await waitFor(() => expect(screen.getByText('Cancelled')).toBeInTheDocument());
    expect(screen.queryByRole('button', { name: 'Stop' })).not.toBeInTheDocument();
  });
});
