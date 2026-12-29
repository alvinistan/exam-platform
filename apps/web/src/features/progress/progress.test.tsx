import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { examDetail } from '@/test/fixtures';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const exams = [
  {
    examId: 'e1',
    title: 'O/L Science Revision',
    slug: 'nursing-licensure',
    lastActivity: '2026-10-26T08:00:00Z',
    attempts: 3,
    answered: 24,
    accuracy: 63,
    topicsNeedingWork: 1,
  },
  {
    examId: 'e2',
    title: 'A/L Physics',
    slug: 'al-physics',
    lastActivity: '2026-10-20T08:00:00Z',
    attempts: 1,
    answered: 0,
    accuracy: 0,
    topicsNeedingWork: 0,
  },
];

const topic = (topicId: string, title: string, extra: Record<string, unknown>) => ({
  topicId,
  title,
  answered: 8,
  correct: 4,
  accuracy: 50,
  recentAccuracy: 50,
  level: 2,
  levelLabel: 'Medium',
  status: 'DEVELOPING',
  levelTrend: 0,
  lastPracticed: '2026-10-26T08:00:00Z',
  ...extra,
});

const science = {
  examId: 'e1',
  answered: 24,
  correct: 15,
  accuracy: 63,
  topics: [
    topic('t1', 'Electricity', { recentAccuracy: 25, level: 1, levelLabel: 'Easy', status: 'NEEDS_WORK', levelTrend: -1 }),
    topic('t2', 'Human Body', { recentAccuracy: 100, level: 3, levelLabel: 'Hard', status: 'STRONG', levelTrend: 1 }),
  ],
  focus: ['t1'],
  sessions: [
    { attemptId: 'a1', mode: 'PRACTICE', finishedAt: '2026-10-25T08:00:00Z', percent: 50, questions: 10 },
    { attemptId: 'a2', mode: 'USER_FRIENDLY', finishedAt: '2026-10-26T08:00:00Z', percent: 70, questions: 10 },
  ],
};

describe('my progress', () => {
  it('shows each topic’s level and status, and links weak topics to a practice session', async () => {
    mockApi({
      ...signedIn(),
      'GET /api/progress/exams': () => jsonResponse(exams),
      'GET /api/progress/exams/e1': () => jsonResponse(science),
      'GET /api/progress/exams/e2': () =>
        jsonResponse({ ...science, examId: 'e2', answered: 0, topics: [], focus: [], sessions: [] }),
      'GET /api/exams/by-slug/nursing-licensure': () => jsonResponse(examDetail({ id: 'e1' })),
      'GET /api/exams/by-slug/al-physics': () => jsonResponse(examDetail({ id: 'e2', slug: 'al-physics' })),
    });
    renderRoute('/progress');
    expect(await screen.findByRole('heading', { level: 2, name: 'O/L Science Revision' })).toBeInTheDocument();
    const table = await screen.findByRole('table', { name: 'Practice accuracy and difficulty on each topic' });
    const electricity = within(table).getByRole('row', { name: /Electricity/ });
    expect(electricity).toHaveTextContent('Easy');
    expect(electricity).toHaveTextContent('down');
    expect(electricity).toHaveTextContent('Revisit');
    expect(within(table).getByRole('row', { name: /Human Body/ })).toHaveTextContent('Strong');

    // The fixture exam offers Practice and Mock, not the Adaptive exam, so weak topics go to Practice.
    expect(await screen.findByRole('link', { name: 'Practise this topic again' })).toHaveAttribute(
      'href',
      '/exams/nursing-licensure/start/practice?topics=t1',
    );
    const finished = screen.getByRole('list', { name: 'Finished sessions, newest first' });
    expect(within(finished).getAllByRole('listitem')[0]).toHaveTextContent(/Adaptive Practice.*10 questions70%/);
    expect(within(finished).getByRole('link', { name: /^Review Topic Practice of .+, 50%$/ })).toHaveAttribute('href', '/attempts/a1');
    // one session of each kind is a list, not a trend
    expect(screen.queryByRole('list', { name: /scores, oldest first/ })).toBeNull();

    await userEvent.selectOptions(screen.getByLabelText('Exam'), 'e2');
    expect(await screen.findByText(/No marked answers yet/)).toBeInTheDocument();
  });

  it('charts scores only against sessions of the same kind, and shows how many answers a figure rests on', async () => {
    const session = (n: number, mode: string, percent: number) => ({ attemptId: `s${n}`, mode, finishedAt: `2026-10-2${n}T08:00:00Z`, percent, questions: 10 });
    mockApi({
      ...signedIn(),
      'GET /api/progress/exams': () => jsonResponse(exams.slice(0, 1)),
      'GET /api/progress/exams/e1': () =>
        jsonResponse({
          ...science,
          topics: [topic('t3', 'Light', { answered: 3, correct: 1, recentAccuracy: 33, status: 'NOT_ENOUGH' })],
          focus: [],
          sessions: [session(1, 'PRACTICE', 40), session(2, 'MOCK', 90), session(3, 'PRACTICE', 50), session(4, 'PRACTICE', 60)],
        }),
      'GET /api/exams/by-slug/nursing-licensure': () => jsonResponse(examDetail({ id: 'e1' })),
    });
    renderRoute('/progress');
    const chart = await screen.findByRole('list', { name: 'Topic Practice scores, oldest first' });
    expect(within(chart).getAllByRole('listitem').map((li) => li.textContent?.slice(0, 3))).toEqual(['40%', '50%', '60%']);
    const light = within(screen.getByRole('table')).getByRole('row', { name: /Light/ });
    expect(light).toHaveTextContent('33% of 3');
    expect(light).toHaveTextContent('More practice needed');
  });

  it('explains what will appear before the first answer', async () => {
    mockApi({ ...signedIn(), 'GET /api/progress/exams': () => jsonResponse([]) });
    renderRoute('/progress');
    expect(await screen.findByText('No practice history yet')).toBeInTheDocument();
  });

  it('preselects the topics a progress link asks for on the start page', async () => {
    mockApi({
      ...signedIn(),
      'GET /api/exams/by-slug/nursing-licensure': () => jsonResponse(examDetail({ id: 'e1' })),
      'GET /api/access/exams': () => jsonResponse({}),
    });
    renderRoute('/exams/nursing-licensure/start/practice?topics=t2');
    expect(await screen.findByText('1 of 2 topics chosen.')).toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: 'IV flow rates' })).toBeChecked();
    expect(screen.getByRole('checkbox', { name: 'Dosage by weight' })).not.toBeChecked();
  });
});
