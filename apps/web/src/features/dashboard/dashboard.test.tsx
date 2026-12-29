import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { examDetail } from '@/test/fixtures';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const days = Array.from({ length: 14 }, (_, i) => ({
  day: `2026-10-${String(13 + i).padStart(2, '0')}`,
  answered: i === 13 ? 12 : i % 3 === 0 ? 5 : 0,
  correct: i === 13 ? 9 : i % 3 === 0 ? 3 : 0,
}));

const overview = {
  answered: 64,
  correct: 41,
  accuracy: 64,
  finishedAttempts: 6,
  streakDays: 3,
  answeredThisWeek: 22,
  activity: days,
  focus: [
    {
      examId: 'e1',
      examTitle: 'Nursing Licensure Review',
      examSlug: 'nursing-licensure',
      topicId: 't2',
      title: 'IV flow rates',
      level: 1,
      levelLabel: 'Easy',
      recentAccuracy: 25,
    },
  ],
  exams: [
    {
      examId: 'e1',
      title: 'Nursing Licensure Review',
      slug: 'nursing-licensure',
      lastActivity: new Date().toISOString(),
      attempts: 6,
      answered: 64,
      accuracy: 64,
      topicsNeedingWork: 1,
    },
  ],
};

const summary = (id: string, extra: Record<string, unknown>) => ({
  id,
  examId: 'e1',
  examTitle: 'Nursing Licensure Review',
  examSlug: 'nursing-licensure',
  mode: 'PRACTICE',
  status: 'SCORED',
  finishReason: 'SUBMITTED',
  startedAt: '2026-10-26T04:00:00Z',
  expiresAt: null,
  finishedAt: '2026-10-26T04:10:00Z',
  questionCount: 10,
  score: 7,
  maxScore: 10,
  percent: 70,
  correct: 7,
  incorrect: 3,
  unanswered: 0,
  ...extra,
});

describe('student dashboard', () => {
  it('shows unfinished attempts, totals, what to practise next, activity, exams and recent results', async () => {
    const asked: string[] = [];
    mockApi({
      ...signedIn(),
      'GET /api/progress/overview': ({ url }) => {
        asked.push(url.searchParams.get('tz') ?? '');
        return jsonResponse(overview);
      },
      'GET /api/attempts': () =>
        jsonResponse([
          summary('open-1', {
            mode: 'MOCK',
            status: 'IN_PROGRESS',
            finishReason: null,
            finishedAt: null,
            expiresAt: '2026-10-26T05:00:00Z',
          }),
          summary('done-1', {}),
        ]),
      'GET /api/access/me': () => jsonResponse({ premium: false, entitlement: null }),
      'GET /api/exams/by-slug/nursing-licensure': () => jsonResponse(examDetail({ id: 'e1' })),
    });
    renderRoute('/dashboard');
    expect(await screen.findByRole('heading', { level: 1, name: /Amaya$/ })).toBeInTheDocument();
    expect(asked[0]).toBeTruthy();

    const open = await screen.findByRole('region', { name: 'Unfinished sessions' });
    expect(within(open).getByText('Timed Mock Exam')).toBeInTheDocument();
    expect(within(open).getByRole('link', { name: /Continue/ })).toHaveAttribute('href', '/attempts/open-1');

    expect(screen.getByText('Practice streak').closest('div')).toHaveTextContent('3');
    expect(screen.getByText('Overall accuracy').closest('div')).toHaveTextContent('64%41 of 64 correct');

    const next = screen.getByRole('region', { name: 'Recommended practice' });
    expect(within(next).getByText('IV flow rates')).toBeInTheDocument();
    // The fixture exam has no Adaptive exam, so weak topics go to Practice.
    expect(await within(next).findByRole('link', { name: /Practise this topic/ })).toHaveAttribute(
      'href',
      '/exams/nursing-licensure/start/practice?topics=t2',
    );

    const activity = screen.getByRole('region', { name: 'Questions answered, last 14 days' });
    await userEvent.click(within(activity).getByText('Show the numbers'));
    const rows = within(within(activity).getByRole('table', { name: 'Questions answered per day' })).getAllByRole('row');
    expect(rows).toHaveLength(15);
    expect(rows[1]).toHaveTextContent(/129$/); // the newest day first: 12 answered, 9 correct

    expect(screen.getByRole('region', { name: 'Your practice' })).toHaveTextContent('1 to revisit');
    expect(screen.getByRole('region', { name: 'Recent results' })).toHaveTextContent('70%');
    expect(screen.getByText('Free plan')).toBeInTheDocument();
  });

  it('guides a new student to what is published', async () => {
    mockApi({
      ...signedIn(),
      'GET /api/lessons/categories': () => jsonResponse([{ categoryId: 'c-cam', sections: [] }]),
      'GET /api/exams': () => jsonResponse({ items: [], page: { number: 0, size: 10, totalElements: 0, totalPages: 0 } }),
      'GET /api/progress/overview': () =>
        jsonResponse({ ...overview, answered: 0, correct: 0, accuracy: 0, streakDays: 0, focus: [], exams: [] }),
      'GET /api/attempts': () => jsonResponse([]),
      'GET /api/access/me': () =>
        jsonResponse({ premium: true, entitlement: { source: 'MANUAL', endsAt: '2026-12-31T00:00:00Z' } }),
    });
    renderRoute('/dashboard');
    expect(await screen.findByRole('heading', { name: 'Start learning' })).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Browse courses' })).toHaveAttribute('href', '/learn');
    // no exams are published, so nothing leads to an empty list
    expect(screen.queryByRole('link', { name: 'Practise questions' })).toBeNull();
    expect(screen.getByText('Premium')).toBeInTheDocument();
  });

  it('keeps an unfinished session in reach when the figures don’t load, and shows no made-up zeros', async () => {
    let fail = true;
    mockApi({
      ...signedIn(),
      'GET /api/progress/overview': () =>
        fail
          ? jsonResponse({ type: 'about:blank', title: 'Unavailable', status: 503, code: 'UNAVAILABLE' }, 503)
          : jsonResponse({ ...overview, answered: 0, correct: 0, accuracy: 0, streakDays: 0, focus: [], exams: [] }),
      'GET /api/attempts': () => jsonResponse([summary('open-1', { status: 'IN_PROGRESS', finishReason: null, finishedAt: null })]),
      'GET /api/access/me': () => jsonResponse({ premium: false, entitlement: null }),
    });
    renderRoute('/dashboard');
    expect(await screen.findByText('We couldn’t load your practice figures')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Continue/ })).toHaveAttribute('href', '/attempts/open-1');
    fail = false;
    await userEvent.click(screen.getByRole('button', { name: /again/i }));
    const accuracy = (await screen.findByText('Overall accuracy')).closest('div');
    expect(accuracy).toHaveTextContent('–No marked answers yet');
    expect(accuracy).not.toHaveTextContent('0%');
  });

  it('opens the only course by name and lists the newest saved lessons', async () => {
    const level = (depth: number, chapter: boolean) => ({ depth, key: `l${depth}`, name: 'x', pluralName: 'xs', chapter, sections: false });
    const node = (id: string, parentId: string | null, depth: number, title: string) => ({
      id, parentId, depth, title, slug: id, description: null, position: 0, externalId: null, free: null,
    });
    mockApi({
      ...signedIn(),
      'GET /api/lessons/categories': () => jsonResponse([{ categoryId: 'c-cam', sections: [] }]),
      'GET /api/categories': () => jsonResponse([{ id: 'c-cam', name: 'Cambridge', slug: 'cambridge', description: '' }]),
      'GET /api/lessons/categories/c-cam': () =>
        jsonResponse({ categoryId: 'c-cam', levels: [level(0, false), level(1, true)], nodes: [node('bio', null, 0, 'Biology'), node('c1', 'bio', 1, 'Cells')] }),
      'GET /api/lessons/bookmarks': () =>
        jsonResponse([1, 2, 3, 4].map((n) => ({
          id: `b${n}`, categoryId: 'c-cam', chapterId: 'c1', chapterTitle: 'Cells', nodeId: `s${n}`, nodeTitle: `Lesson ${n}`,
          nodeExternalId: null, topicId: null, topicTitle: null, createdAt: '2026-12-01T00:00:00Z',
        }))),
      'GET /api/progress/overview': () => jsonResponse({ ...overview, answered: 0, focus: [], exams: [] }),
      'GET /api/attempts': () => jsonResponse([]),
      'GET /api/access/me': () => jsonResponse({ premium: false, entitlement: null }),
    });
    renderRoute('/dashboard');
    expect(await screen.findByRole('link', { name: 'Explore Biology' })).toHaveAttribute('href', '/learn/cambridge');
    const saved = await screen.findByRole('region', { name: 'Saved for revision' });
    expect(within(saved).getAllByRole('listitem')).toHaveLength(3);
    expect(within(saved).getByRole('link', { name: 'See all 4' })).toHaveAttribute('href', '/learn/saved');
  });

  it('sends signed-in visitors from the home page to their dashboard', async () => {
    mockApi({
      ...signedIn(),
      'GET /api/progress/overview': () => jsonResponse({ ...overview, answered: 0, focus: [], exams: [] }),
      'GET /api/attempts': () => jsonResponse([]),
      'GET /api/access/me': () => jsonResponse({ premium: false, entitlement: null }),
    });
    renderRoute('/');
    expect(await screen.findByRole('heading', { name: 'Start learning' })).toBeInTheDocument();
    expect(within(screen.getByRole('navigation', { name: 'Main' })).getByRole('link', { name: 'Dashboard' })).toHaveAttribute('aria-current', 'page');
  });
});
