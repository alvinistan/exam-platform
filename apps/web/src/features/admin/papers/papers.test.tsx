import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const admin = signedIn({ roles: ['ADMIN', 'STUDENT'] });

const extraction = (extra: Record<string, unknown> = {}) => ({
  id: 'ex-1',
  paperVersionId: 'v1',
  paperMaterialId: 'mat-paper',
  paperTitle: 'OL 2024 Science Paper I',
  paperVersionNo: 1,
  markSchemeVersionId: 'v2',
  markSchemeMaterialId: 'mat-scheme',
  markSchemeTitle: 'OL 2024 Marking Scheme',
  curriculumId: 'cur-1',
  method: 'RULES',
  status: 'COMPLETED',
  error: null,
  subject: 'Science',
  module: 'Topics',
  sourceLabel: 'O/L 2024 Science Paper I',
  jobId: 'job-1',
  warnings: ['Not found: question 4. Add them by hand if needed.'],
  counts: { total: 2, approved: 0, rejected: 0, withAnswer: 1, needsFigure: 1 },
  createdAt: '2026-11-29T06:00:00Z',
  finishedAt: '2026-11-29T06:00:05Z',
  version: 1,
  ...extra,
});

const question = (n: number, extra: Record<string, unknown> = {}) => ({
  id: `q${n}`,
  extractionId: 'ex-1',
  number: n,
  pageFrom: 1,
  pageTo: 1,
  question: 'Which gas is released by photosynthesis?',
  options: ['carbon dioxide', 'oxygen', 'nitrogen', 'methane'],
  type: 'SINGLE',
  correct: 'B',
  answerSource: 'MARK_SCHEME',
  foundBy: 'RULES',
  needsFigure: false,
  topic: 'Photosynthesis',
  suggestedNodeId: 'n1',
  suggestedNodeName: 'Chapter 8 Photosynthesis',
  difficulty: 'MEDIUM',
  seconds: 90,
  warnings: [],
  status: 'PROPOSED',
  version: 0,
  ...extra,
});

const detail = (questions: { question: ReturnType<typeof question>; problems: string[] }[]) => ({
  extraction: extraction(),
  questions,
});

describe('past papers', () => {
  it('starts reading a paper with its mark scheme, rules only', async () => {
    let sent: unknown = null;
    const material = (id: string, title: string, type: string) => ({
      id,
      curriculumId: 'cur-1',
      title,
      type,
      status: 'ACTIVE',
      approvalStatus: 'PENDING',
      current: { processingStatus: 'COMPLETED' },
    });
    mockApi({
      ...admin,
      'GET /api/admin/ai/papers': () => jsonResponse([]),
      'GET /api/admin/ai/curricula': () =>
        jsonResponse([
          { id: 'cur-1', board: 'Department of Examinations', level: 'G.C.E. O/L', subject: 'Science', subjectLabel: 'Science' },
        ]),
      'GET /api/admin/ai/materials': () =>
        jsonResponse({
          items: [
            material('mat-paper', 'OL 2024 Science Paper I', 'PAST_PAPER'),
            material('mat-scheme', 'OL 2024 Marking Scheme', 'MARK_SCHEME'),
            material('mat-book', 'Science Grade 10', 'TEXTBOOK'),
          ],
          page: { number: 0, size: 100, totalElements: 3, totalPages: 1 },
        }),
      'GET /api/admin/ai/settings/tasks': () => jsonResponse([{ task: 'EXTRACTION', modelId: null, model: null, version: 0 }]),
      'POST /api/admin/ai/papers': ({ body }) => {
        sent = body;
        return jsonResponse(detail([]), 202);
      },
      'GET /api/admin/ai/papers/ex-1': () => jsonResponse(detail([])),
    });
    renderRoute('/admin/ai/papers');
    expect(await screen.findByText('No papers read yet')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Read a past paper' }));
    const dialog = await screen.findByRole('dialog', { name: 'Read a past paper' });
    const paper = within(dialog).getByLabelText('Paper');
    await waitFor(() => expect(within(paper).getAllByRole('option')).toHaveLength(2));
    await userEvent.selectOptions(paper, 'mat-paper');
    await userEvent.selectOptions(within(dialog).getByLabelText('Mark scheme'), 'mat-scheme');
    // no reading model chosen: AI can't be picked
    expect(within(dialog).getByRole('radio', { name: /Rules, then AI/ })).toBeDisabled();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Read the paper' }));
    await waitFor(() =>
      expect(sent).toEqual({
        paperMaterialId: 'mat-paper',
        markSchemeMaterialId: 'mat-scheme',
        method: 'RULES',
        subject: null,
        module: null,
        sourceLabel: null,
      }),
    );
    expect(await screen.findByRole('heading', { name: 'O/L 2024 Science Paper I' })).toBeInTheDocument();
  });

  it('shows each question with its answer, problems and warnings, and approves the ready ones', async () => {
    let approved = false;
    mockApi({
      ...admin,
      'GET /api/admin/ai/papers/ex-1': () =>
        jsonResponse(
          detail([
            { question: question(1, approved ? { status: 'APPROVED' } : {}), problems: [] },
            {
              question: question(2, {
                question: 'The diagram shows a circuit. What is the current?',
                options: ['1 A', '2 A', '3 A', '4 A'],
                correct: null,
                answerSource: null,
                topic: null,
                needsFigure: true,
                warnings: ['Seems to need a figure. Add it by hand after importing.'],
              }),
              problems: ['Choose the correct answer.', 'Choose the topic.'],
            },
          ]),
        ),
      'POST /api/admin/ai/papers/ex-1/approve-ready': () => {
        approved = true;
        return jsonResponse({ approved: 1 });
      },
    });
    renderRoute('/admin/ai/papers/ex-1');
    const q1 = await screen.findByLabelText('Question 1');
    expect(within(q1).getByText('oxygen').closest('li')).toHaveTextContent('Boxygen (correct)');
    expect(within(q1).getByText(/mark scheme/)).toBeInTheDocument();
    const q2 = screen.getByLabelText('Question 2');
    expect(within(q2).getByText('Needs a figure')).toBeInTheDocument();
    expect(within(q2).getByText('Choose the topic.')).toBeInTheDocument();
    expect(screen.getByText('Not found: question 4. Add them by hand if needed.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Download for import (Excel)' })).toBeDisabled();

    await userEvent.click(screen.getByRole('button', { name: 'Approve all ready (1)' }));
    expect(await screen.findByText('1 approved.')).toBeInTheDocument();
  });

  it('shows why a question can’t be approved yet', async () => {
    let sent: { body: unknown; ifMatch: string | null } | null = null;
    mockApi({
      ...admin,
      'GET /api/admin/ai/papers/ex-1': () =>
        jsonResponse(
          detail([{ question: question(2, { correct: null, answerSource: null }), problems: ['Choose the correct answer.'] }]),
        ),
      'PUT /api/admin/ai/papers/ex-1/questions/q2': ({ body, init }) => {
        sent = { body, ifMatch: new Headers(init?.headers).get('If-Match') };
        return jsonResponse(
          {
            type: 'about:blank',
            title: 'Conflict',
            status: 409,
            code: 'CONFLICT',
            detail: 'This question can’t be approved yet.',
            blockers: ['Choose the correct answer.'],
          },
          409,
        );
      },
    });
    renderRoute('/admin/ai/papers/ex-1');
    await userEvent.click(await screen.findByRole('button', { name: 'Edit question 2' }));
    const dialog = await screen.findByRole('dialog', { name: 'Question 2' });
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save and approve' }));
    expect(await within(dialog).findByText('Fix these before approving:')).toBeInTheDocument();
    expect(within(dialog).getByText('Choose the correct answer.')).toBeInTheDocument();
    expect(sent).toMatchObject({ ifMatch: '"0"', body: { status: 'APPROVED', correct: null, topic: 'Photosynthesis' } });

    await userEvent.click(within(dialog).getByRole('radio', { name: 'Option C is correct' }));
    expect(within(dialog).getByRole('radio', { name: 'Option C is correct' })).toBeChecked();
  });
});
