import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const admin = signedIn({ roles: ['ADMIN', 'STUDENT'] });
const EXAM = 'exam-1';

const report = {
  examId: EXAM,
  examTitle: 'O/L Science',
  generatedAt: '2026-11-29T18:00:00Z',
  activeStudents: 12,
  truncated: false,
  rules: { minStudents: 3, weakSharePct: 30, weakPct: 50, minEvidence: 5, targetPerDifficulty: 20, activeDays: 180 },
  topics: [
    {
      topicId: 't-photo',
      title: 'Photosynthesis',
      subjectId: 's1',
      subjectTitle: 'Biology',
      students: { active: 10, withEvidence: 9, atEasy: 5, atMedium: 4, atHard: 0, needsWork: 5, strong: 1, answered: 90, correct: 40 },
      supply: { simple: 4, medium: 25, hard: 22 },
      needs: [{ kind: 'WEAK_TOPIC', difficulty: 'SIMPLE', count: 20, studentsAffected: 5, why: '5 of 9 students need work on this topic.' }],
      priority: 5,
    },
    {
      topicId: 't-cells',
      title: 'Cells',
      subjectId: 's1',
      subjectTitle: 'Biology',
      students: { active: 3, withEvidence: 3, atEasy: 0, atMedium: 3, atHard: 0, needsWork: 0, strong: 2, answered: 30, correct: 25 },
      supply: { simple: 20, medium: 30, hard: 20 },
      needs: [],
      priority: -1,
    },
  ],
};

const exams = {
  items: [{ id: EXAM, title: 'O/L Science', slug: 'ol-science', categoryId: 'cat-local', status: 'PUBLISHED', modes: ['PRACTICE'] }],
  page: { number: 0, size: 25, totalElements: 1, totalPages: 1 },
};

describe('Topic needs', () => {
  it('shows topics that need questions and writes for one with AI, remembering the exam topic', async () => {
    const started: unknown[] = [];
    const curriculaAsked: string[] = [];
    mockApi({
      ...admin,
      'GET /api/admin/catalog/exams': () => jsonResponse(exams),
      'GET /api/admin/progress/exams/exam-1/topic-needs': () => jsonResponse(report),
      'GET /api/admin/ai/generation': () => jsonResponse([]),
      'GET /api/admin/ai/curricula': ({ url }) => {
        curriculaAsked.push(url.search);
        return jsonResponse([{ id: 'cur-1', board: 'NIE', level: 'O/L', subject: 'Science', subjectLabel: 'Science' }]);
      },
      'GET /api/admin/ai/graph': () =>
        jsonResponse({
          curriculumId: 'cur-1',
          nodes: [
            { id: 'n-cells', curriculumId: 'cur-1', kind: 'CHAPTER', name: 'Cells', status: 'APPROVED', sourceCount: 2 },
            { id: 'n-photo', curriculumId: 'cur-1', kind: 'CHAPTER', name: 'Photosynthesis', status: 'APPROVED', sourceCount: 3 },
          ],
          edges: [],
          proposed: 0,
        }),
      'POST /api/admin/ai/generation/preview': ({ body }) => {
        started.push(body);
        return jsonResponse({
          model: 'Gemini free',
          free: true,
          evidence: [],
          calls: 4,
          tokensIn: 1,
          tokensOut: 1,
          costUsd: 0,
          monthLeftUsd: 0,
          dayLeftUsd: 0,
          jobLimitUsd: 0,
          blockedReason: null,
        });
      },
    });
    renderRoute('/admin/ai/needs?exam=exam-1');
    expect(await screen.findByRole('heading', { name: 'Photosynthesis' })).toBeInTheDocument();
    expect(screen.getByText('5 of 9 students need work on this topic.')).toBeInTheDocument();
    expect(screen.getByText('Students struggle')).toBeInTheDocument();
    expect(screen.getByText('Easy 4 · Medium 25 · Hard 22')).toBeInTheDocument();
    // Topics with enough questions are listed apart.
    expect(screen.getByText('1 topic with enough questions')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Cells' })).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: /Write 20 Easy questions/ }));
    const dialog = await screen.findByRole('dialog', { name: 'Write questions' });
    expect(within(dialog).getByText('For O/L Science › Photosynthesis')).toBeInTheDocument();
    // The knowledge-map topic with the same name, from the exam's category.
    expect(await within(dialog).findByDisplayValue(/^Photosynthesis/)).toBeInTheDocument();
    expect(curriculaAsked.some((q) => q.includes('categoryId=cat-local'))).toBe(true);
    expect(within(dialog).getByLabelText('How many')).toHaveValue('20');
    await userEvent.click(within(dialog).getByRole('button', { name: /Check the cost/ }));
    expect(started[0]).toMatchObject({
      nodeId: 'n-photo',
      count: 20,
      difficulty: 'SIMPLE',
      target: { examId: EXAM, examTitle: 'O/L Science', topicId: 't-photo', topicTitle: 'Photosynthesis', reason: 'WEAK_TOPIC' },
    });
  });

  it('asks for an exam first, and explains an unpublished one', async () => {
    mockApi({
      ...admin,
      'GET /api/admin/catalog/exams': () => jsonResponse(exams),
      'GET /api/admin/progress/exams/exam-2/topic-needs': () =>
        jsonResponse({ type: 'about:blank', title: 'x', status: 404, code: 'EXAM_UNAVAILABLE' }, 404),
      'GET /api/admin/ai/generation': () => jsonResponse([]),
    });
    renderRoute('/admin/ai/needs');
    expect(await screen.findByText('Choose an exam')).toBeInTheDocument();
    renderRoute('/admin/ai/needs?exam=exam-2');
    expect(await screen.findByText('The exam must be published.')).toBeInTheDocument();
  });
});
