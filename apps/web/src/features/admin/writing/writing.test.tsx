import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const admin = signedIn({ roles: ['ADMIN', 'STUDENT'] });

const request = (extra: Record<string, unknown> = {}) => ({
  id: 'req-1',
  curriculumId: 'cur-1',
  nodeId: 'n1',
  nodeName: 'Chapter 8 Photosynthesis',
  mode: 'NEW',
  seed: null,
  count: 3,
  difficulty: 'SIMPLE',
  subject: 'Biology',
  module: 'Topics',
  topic: 'Photosynthesis',
  instructions: null,
  status: 'COMPLETED',
  modelName: 'Gemini free',
  promptVersion: 'generate-mcq-v1',
  evidence: [{ id: 'E1', chunkId: 'c1', materialId: 'mat-1', title: 'Biology Coursebook', pageFrom: 12, pageTo: 13 }],
  made: 2,
  dropped: 1,
  rejected: 0,
  warnings: ['Only 2 of 3 questions passed the checks.'],
  error: null,
  jobId: 'job-1',
  createdAt: '2026-11-29T08:00:00Z',
  finishedAt: '2026-11-29T08:01:00Z',
  version: 1,
  check: { status: null, jobId: null, modelName: null, warnings: [], error: null },
  ...extra,
});

const question = (n: number, extra: Record<string, unknown> = {}) => ({
  id: `q${n}`,
  requestId: 'req-1',
  position: n - 1,
  question: 'Where does photosynthesis take place in a leaf cell?',
  options: ['nucleus', 'chloroplast', 'cell wall', 'vacuole'],
  correct: 'B',
  explanation: 'Photosynthesis takes place in the chloroplast.',
  keyPoints: ['Chloroplasts carry out photosynthesis'],
  difficulty: 'SIMPLE',
  evidence: [{ id: 'E1', chunkId: 'c1', materialId: 'mat-1', title: 'Biology Coursebook', pageFrom: 12, pageTo: 13 }],
  warnings: [],
  status: 'DRAFT',
  reviewNote: null,
  version: 0,
  answerSource: 'WRITER',
  answerNote: null,
  figureId: null,
  check: null,
  sendBlocker: 'Check the answer with a second model first.',
  sentQuestionId: null,
  sentBank: null,
  sentAt: null,
  ...extra,
});

const check = (extra: Record<string, unknown> = {}) => ({
  id: 'c1',
  status: 'PASS',
  modelName: 'GPT checker',
  provider: 'OPENAI',
  sameProvider: false,
  proposedAnswer: 'B',
  checkerAnswer: 'B',
  agrees: true,
  confidence: 'HIGH',
  supported: true,
  quote: 'Photosynthesis takes place in the chloroplast',
  quoteFound: true,
  issues: [],
  reasons: [],
  createdAt: '2026-11-29T09:00:00Z',
  ...extra,
});

describe('AI question writing', () => {
  it('checks the cost before starting, and can’t start when the budget blocks it', async () => {
    const sent: unknown[] = [];
    let blocked = true;
    mockApi({
      ...admin,
      'GET /api/admin/ai/generation': () => jsonResponse([]),
      'GET /api/admin/ai/curricula': () =>
        jsonResponse([
          { id: 'cur-1', board: 'Cambridge International', level: 'IGCSE', subject: 'Biology', subjectLabel: 'Biology' },
        ]),
      'GET /api/admin/ai/graph': () =>
        jsonResponse({
          curriculumId: 'cur-1',
          nodes: [
            {
              id: 'n1',
              curriculumId: 'cur-1',
              kind: 'CHAPTER',
              name: 'Chapter 8 Photosynthesis',
              status: 'APPROVED',
              sourceCount: 4,
            },
            { id: 'n2', curriculumId: 'cur-1', kind: 'CONCEPT', name: 'osmosis', status: 'PROPOSED', sourceCount: 1 },
          ],
          edges: [],
          proposed: 1,
        }),
      'POST /api/admin/ai/generation/preview': ({ body }) => {
        sent.push(body);
        return jsonResponse({
          model: 'Gemini paid',
          free: false,
          evidence: [{ title: 'Biology Coursebook', pageFrom: 12, pageTo: 13 }],
          calls: 2,
          tokensIn: 6000,
          tokensOut: 7000,
          costUsd: 0.0193,
          monthLeftUsd: blocked ? 0 : 20,
          dayLeftUsd: blocked ? 0 : 5,
          jobLimitUsd: blocked ? 0 : 1,
          blockedReason: blocked ? 'Paid AI calls are blocked: the monthly budget is $0.' : null,
        });
      },
      'POST /api/admin/ai/generation': () =>
        jsonResponse({ request: request({ status: 'QUEUED', made: 0 }), questions: [] }, 202),
      'GET /api/admin/ai/generation/req-1': () =>
        jsonResponse({ request: request({ status: 'QUEUED', made: 0 }), questions: [] }),
    });
    renderRoute('/admin/ai/writing');
    await userEvent.click(await screen.findByRole('button', { name: 'Write questions' }));
    const dialog = await screen.findByRole('dialog', { name: 'Write questions' });
    const topic = within(dialog).getByLabelText('Topic');
    // only approved items of the knowledge map are offered
    await waitFor(() => expect(within(topic).getAllByRole('option')).toHaveLength(2));
    await userEvent.selectOptions(topic, 'n1');
    expect(within(dialog).getByRole('button', { name: 'Start writing' })).toBeDisabled();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Check the cost' }));
    expect(await within(dialog).findByText('Paid AI calls are blocked: the monthly budget is $0.')).toBeInTheDocument();
    expect(within(dialog).getByText(/About \$0\.0193/)).toBeInTheDocument();
    expect(within(dialog).getByText('Biology Coursebook, pp. 12–13')).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Start writing' })).toBeDisabled();
    expect(sent[0]).toEqual({
      nodeId: 'n1',
      mode: 'NEW',
      seed: null,
      count: 10,
      difficulty: 'MIXED',
      subject: null,
      module: null,
      topic: null,
      instructions: null,
    });

    blocked = false;
    await userEvent.click(within(dialog).getByRole('button', { name: 'Check the cost' }));
    await waitFor(() => expect(within(dialog).getByRole('button', { name: 'Start writing' })).toBeEnabled());
    await userEvent.click(within(dialog).getByRole('button', { name: 'Start writing' }));
    expect(await screen.findByRole('heading', { name: 'Photosynthesis' })).toBeInTheDocument();
  });

  it('shows the questions with their proposed answer and sources, and rejects one with a reason', async () => {
    let sent: { body: unknown; ifMatch: string | null } | null = null;
    mockApi({
      ...admin,
      'GET /api/admin/ai/generation/req-1': () =>
        jsonResponse({
          request: request(),
          questions: [question(1), question(2, { warnings: ['Some words of the answer aren’t in the cited evidence.'] })],
        }),
      'PUT /api/admin/ai/generation/req-1/questions/q2': ({ body, init }) => {
        sent = { body, ifMatch: new Headers(init?.headers).get('If-Match') };
        return jsonResponse({
          request: request({ rejected: 1 }),
          questions: [question(1), question(2, { status: 'REJECTED', reviewNote: 'Too easy', version: 1 })],
        });
      },
    });
    renderRoute('/admin/ai/writing/req-1');
    expect(await screen.findByText('Only 2 of 3 questions passed the checks.')).toBeInTheDocument();
    const q1 = screen.getByLabelText('Question 1');
    expect(within(q1).getByText('chloroplast').closest('li')).toHaveTextContent('Bchloroplast (proposed answer)');
    expect(within(q1).getByText(/From:/)).toHaveTextContent('From: Biology Coursebook, pp. 12–13');
    expect(within(screen.getByLabelText('Question 2')).getByText(/aren’t in the cited evidence/)).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Reject question 2' }));
    const dialog = await screen.findByRole('dialog', { name: 'Reject this question' });
    await userEvent.click(within(dialog).getByRole('button', { name: 'Reject' }));
    expect(await within(dialog).findByText('Say why, so the writing can be improved.')).toBeInTheDocument();
    await userEvent.type(within(dialog).getByLabelText('Reason'), 'Too easy');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Reject' }));
    await waitFor(() => expect(sent).toEqual({ ifMatch: '"0"', body: { status: 'REJECTED', note: 'Too easy' } }));
    expect(await screen.findByText('Rejected: Too easy')).toBeInTheDocument();
  });

  it('shows the book figure with a picture question', async () => {
    URL.createObjectURL = vi.fn(() => 'blob:figure');
    URL.revokeObjectURL = vi.fn();
    mockApi({
      ...admin,
      'GET /api/admin/ai/generation/req-1': () =>
        jsonResponse({
          request: request({ mode: 'FIGURES', count: 1, made: 1, modelName: null }),
          questions: [
            question(1, { question: 'Look at Figure 8.1 from the book. Which description matches it?', figureId: 'fig-1' }),
          ],
        }),
      'GET /api/admin/ai/figures/fig-1/image': () => new Response('png', { status: 200, headers: { 'Content-Type': 'image/png' } }),
    });
    renderRoute('/admin/ai/writing/req-1');
    const q1 = await screen.findByLabelText('Question 1');
    expect(await within(q1).findByRole('img', { name: 'Picture for question 1' })).toHaveAttribute('src', 'blob:figure');
  });

  it('checks answers with a second model after a cost check', async () => {
    let sent: unknown = null;
    mockApi({
      ...admin,
      'GET /api/admin/ai/generation/req-1': () => jsonResponse({ request: request(), questions: [question(1), question(2)] }),
      'POST /api/admin/ai/generation/req-1/check/preview': () =>
        jsonResponse({
          model: 'GPT checker',
          free: true,
          questions: 2,
          tokensIn: 1400,
          tokensOut: 1000,
          costUsd: 0,
          monthLeftUsd: 0,
          dayLeftUsd: 0,
          jobLimitUsd: 0,
          blockedReason: null,
        }),
      'POST /api/admin/ai/generation/req-1/check': ({ body }) => {
        sent = body;
        return jsonResponse(
          {
            request: request({
              check: { status: 'QUEUED', jobId: 'job-2', modelName: 'GPT checker', warnings: [], error: null },
            }),
            questions: [question(1), question(2)],
          },
          202,
        );
      },
    });
    renderRoute('/admin/ai/writing/req-1');
    expect(await screen.findByText('Not checked yet.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Check answers (2)' }));
    const dialog = await screen.findByRole('dialog', { name: 'Check answers' });
    expect(await within(dialog).findByText(/2 questions, about \$0\.00/)).toBeInTheDocument();
    expect(within(dialog).getByText(/GPT checker/)).toBeInTheDocument();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Start checking' }));
    await waitFor(() => expect(sent).toEqual({ scope: 'UNCHECKED' }));
    expect(await screen.findByRole('button', { name: 'Stop checking' })).toBeInTheDocument();
  });

  it('shows where the two models disagree, and lets an admin decide the answer', async () => {
    let sent: { body: unknown; ifMatch: string | null } | null = null;
    const differs = check({
      status: 'NEEDS_REVIEW',
      checkerAnswer: 'A',
      agrees: false,
      confidence: 'MEDIUM',
      quote: 'made up words',
      quoteFound: false,
      reasons: ['The checker chose A; the question says B.'],
    });
    mockApi({
      ...admin,
      'GET /api/admin/ai/generation/req-1': () =>
        jsonResponse({
          request: request({
            check: { status: 'COMPLETED', jobId: 'job-2', modelName: 'GPT checker', warnings: [], error: null },
          }),
          questions: [question(1, { check: check() }), question(2, { check: differs })],
        }),
      'PUT /api/admin/ai/generation/req-1/questions/q2/answer': ({ body, init }) => {
        sent = { body, ifMatch: new Headers(init?.headers).get('If-Match') };
        return jsonResponse({
          request: request(),
          questions: [
            question(1, { check: check() }),
            question(2, { check: differs, correct: 'A', answerSource: 'ADMIN', answerNote: 'Page 12', version: 1 }),
          ],
        });
      },
    });
    renderRoute('/admin/ai/writing/req-1');
    expect(await screen.findByText('1 agree · 1 disagree')).toBeInTheDocument();
    const q1 = screen.getByLabelText('Question 1');
    expect(within(q1).getByText('Checked: agrees')).toBeInTheDocument();
    expect(within(q1).getByText('Found in the cited pages')).toBeInTheDocument();
    expect(within(q1).queryByRole('button', { name: /Decide the answer/ })).not.toBeInTheDocument();

    const q2 = screen.getByLabelText('Question 2');
    expect(within(q2).getByText('Answers differ')).toBeInTheDocument();
    expect(within(q2).getByText('(checker’s answer)').closest('li')).toHaveTextContent('nucleus');
    expect(within(q2).getByText('The checker chose A; the question says B.')).toBeInTheDocument();
    expect(within(q2).getByText('Not found word for word in the cited pages')).toBeInTheDocument();

    await userEvent.click(within(q2).getByRole('button', { name: 'Decide the answer of question 2' }));
    const dialog = await screen.findByRole('dialog', { name: 'Decide the answer' });
    expect(within(dialog).getByRole('radio', { name: /chloroplast.*the writer’s answer/ })).toBeChecked();
    await userEvent.click(within(dialog).getByRole('radio', { name: /nucleus.*the checker’s answer/ }));
    await userEvent.type(within(dialog).getByLabelText('Note (optional)'), 'Page 12');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save the answer' }));
    await waitFor(() => expect(sent).toEqual({ ifMatch: '"0"', body: { correct: 'A', note: 'Page 12' } }));
    expect(await screen.findByText('Answer decided by an admin: Page 12')).toBeInTheDocument();
  });

  it('sends the ready questions to the chosen exam topic and bank', async () => {
    let sent: unknown = null;
    const ready = question(1, { check: check(), sendBlocker: null });
    const waiting = question(2, {
      check: check({ status: 'NEEDS_REVIEW', checkerAnswer: 'A', agrees: false }),
      sendBlocker: 'The two models disagree. Decide the answer first.',
    });
    mockApi({
      ...admin,
      'GET /api/admin/ai/generation/req-1': () => jsonResponse({ request: request(), questions: [ready, waiting] }),
      'GET /api/admin/ai/question-bank/status': () => jsonResponse({ configured: true }),
      'GET /api/admin/catalog/subjects': () =>
        jsonResponse([
          {
            id: 's1',
            title: 'Biology',
            status: 'ACTIVE',
            modules: [
              {
                id: 'm1',
                title: 'Topics',
                status: 'ACTIVE',
                topics: [
                  { id: 't0', title: 'Cells', status: 'ACTIVE' },
                  { id: 't1', title: 'Photosynthesis', status: 'ACTIVE' },
                ],
              },
            ],
          },
        ]),
      'POST /api/admin/ai/generation/req-1/send': ({ body }) => {
        sent = body;
        return jsonResponse({
          sent: 1,
          skipped: [],
          stoppedBecause: null,
          detail: {
            request: request(),
            questions: [
              {
                ...ready,
                status: 'SENT',
                sentQuestionId: 'bank-q1',
                sentBank: 'TRIAL',
                sendBlocker: 'Already in the question bank.',
              },
              waiting,
            ],
          },
        });
      },
    });
    renderRoute('/admin/ai/writing/req-1');
    expect(await screen.findByText(/1 ready to send · 0 sent/)).toBeInTheDocument();
    expect(
      within(screen.getByLabelText('Question 2')).getByText(/Not ready for the question bank: The two models disagree/),
    ).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Send ready questions (1)' }));
    const dialog = await screen.findByRole('dialog', { name: 'Send to the question bank' });
    // the request's topic is suggested
    await waitFor(() => expect(within(dialog).getByLabelText('Exam topic')).toHaveValue('t1'));
    await userEvent.selectOptions(within(dialog).getByLabelText('Bank'), 'TRIAL');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Send 1' }));
    await waitFor(() => expect(sent).toEqual({ questionIds: ['q1'], topicId: 't1', bank: 'TRIAL' }));
    expect(await screen.findByText('1 sent to the question bank.')).toBeInTheDocument();
    const q1 = screen.getByLabelText('Question 1');
    expect(within(q1).getByText('In the question bank')).toBeInTheDocument();
    expect(within(q1).getByRole('link', { name: 'Open question 1 in the question bank' })).toHaveAttribute(
      'href',
      '/review/bank-q1',
    );
    expect(within(q1).queryByRole('button', { name: /Restore/ })).not.toBeInTheDocument();
  });

  it('suggests the exam topic the request was made for', async () => {
    const target = { examId: 'e1', examTitle: 'O/L Science', topicId: 't0', topicTitle: 'Cells (plants)', reason: 'LOW_SUPPLY' };
    const ready = question(1, { check: check(), sendBlocker: null });
    mockApi({
      ...admin,
      'GET /api/admin/ai/generation/req-1': () => jsonResponse({ request: request({ target }), questions: [ready] }),
      'GET /api/admin/ai/question-bank/status': () => jsonResponse({ configured: true }),
      'GET /api/admin/catalog/subjects': () =>
        jsonResponse([
          {
            id: 's1',
            title: 'Biology',
            status: 'ACTIVE',
            modules: [
              {
                id: 'm1',
                title: 'Topics',
                status: 'ACTIVE',
                topics: [
                  { id: 't0', title: 'Cells (plants)', status: 'ACTIVE' },
                  { id: 't1', title: 'Photosynthesis', status: 'ACTIVE' },
                ],
              },
            ],
          },
        ]),
    });
    renderRoute('/admin/ai/writing/req-1');
    expect(await screen.findByText(/too few questions for students’ levels/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Send ready questions (1)' }));
    const dialog = await screen.findByRole('dialog', { name: 'Send to the question bank' });
    // The target wins over the topic with the same name as the request.
    await waitFor(() => expect(within(dialog).getByLabelText('Exam topic')).toHaveValue('t0'));
  });
});
