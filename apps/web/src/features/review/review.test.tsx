import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const reviewer = signedIn({ id: 'rev-1', roles: ['STUDENT', 'REVIEWER'] });
const admin = signedIn({ id: 'admin-1', roles: ['STUDENT', 'ADMIN'] });

const item = (extra: Record<string, unknown> = {}) => ({
  questionId: 'q1',
  bank: 'MAIN',
  status: 'DRAFT',
  needsChanges: false,
  stemText: 'Where does photosynthesis take place in a leaf cell?',
  difficulty: 'SIMPLE',
  topicTitle: 'Photosynthesis',
  subjectTitle: 'Biology',
  topicName: 'Photosynthesis',
  checkStatus: 'PASS',
  answerSource: 'WRITER',
  writerModel: 'Gemini',
  checkerModel: 'GPT',
  categoryId: null,
  sentAt: '2026-11-29T10:00:00Z',
  reviewedAt: null,
  reviewNote: null,
  ...extra,
});

const detail = (status = 'DRAFT', extra: Record<string, unknown> = {}) => ({
  question: {
    id: 'q1',
    bank: 'MAIN',
    status,
    topicId: 't1',
    topic: {
      subjectId: 's',
      subjectTitle: 'Biology',
      moduleId: 'm',
      moduleTitle: 'Topics',
      topicTitle: 'Photosynthesis',
      active: true,
    },
    answerType: 'SINGLE',
    stemHtml: '<p>Where does photosynthesis take place in a leaf cell?</p>',
    options: ['nucleus', 'chloroplast', 'cell wall', 'vacuole'].map((t, i) => ({
      label: 'ABCD'[i],
      bodyHtml: `<p>${t}</p>`,
      mediaKey: null,
      mediaUrl: null,
      mediaAlt: null,
      isCorrect: i === 1,
      misconceptionId: null,
    })),
    explanationHtml: '<p>Photosynthesis takes place in the chloroplast.</p>',
    definitions: [],
    keyPoints: ['Chloroplasts carry out photosynthesis'],
    difficulty: 'SIMPLE',
    estSeconds: 45,
    marks: 1,
    tags: ['ai written'],
    versionNo: 1,
    publishedVersionNo: null,
    hasDraftChanges: false,
    version: 0,
    validation: { valid: true, problems: [] },
    createdAt: '2026-11-29T10:00:00Z',
    createdBy: 'admin-1',
    updatedAt: '2026-11-29T10:00:00Z',
    updatedBy: 'admin-1',
    history: [],
  },
  provenance: {
    generatedQuestionId: 'g1',
    bank: 'MAIN',
    questionId: 'q1',
    requestId: 'r1',
    categoryId: null,
    topicName: 'Photosynthesis',
    curriculum: 'Cambridge International · IGCSE · Biology (0610)',
    evidence: [{ title: 'Biology Coursebook', pageFrom: 112, pageTo: 113 }],
    writerModel: 'Gemini',
    writerPrompt: 'generate-mcq-v2',
    checkerModel: 'GPT',
    checkerPrompt: 'check-mcq-v2',
    checkStatus: 'PASS',
    checkReasons: [],
    checkerAnswer: 'B',
    checkerQuote: 'takes place in the chloroplast',
    quoteFound: true,
    answerSource: 'WRITER',
    answerNote: null,
    sentBy: 'admin-1',
    sentAt: '2026-11-29T10:00:00Z',
    reviewedBy: status === 'REVIEWED' ? 'rev-1' : null,
    reviewedAt: status === 'REVIEWED' ? '2026-11-29T11:00:00Z' : null,
    reviewNote: null,
    needsChanges: false,
    ...extra,
  },
});

describe('reviewing AI-written questions', () => {
  it('shows the reviewer’s queue, and students can’t open it', async () => {
    mockApi({
      ...reviewer,
      'GET /api/review/ai-questions': ({ url }) => {
        expect(url.searchParams.get('state')).toBe('TO_REVIEW');
        return jsonResponse({ items: [item()], page: { page: 0, size: 25, totalElements: 1, totalPages: 1 } });
      },
    });
    renderRoute('/review');
    const link = await screen.findByRole('link', { name: /Where does photosynthesis/ });
    expect(link).toHaveAttribute('href', '/review/q1');
    expect(screen.getByText('Checker agreed')).toBeInTheDocument();
    expect(screen.getByText(/Biology › Photosynthesis · Main bank/)).toBeInTheDocument();
  });

  it('keeps students out', async () => {
    mockApi({ ...signedIn({ roles: ['STUDENT'] }) });
    renderRoute('/review');
    expect(await screen.findByRole('heading', { name: "You don't have access to this page" })).toBeInTheDocument();
  });

  it('lets a reviewer approve, and send back only with a note; publishing is for administrators', async () => {
    const sent: unknown[] = [];
    let current = detail();
    mockApi({
      ...reviewer,
      'GET /api/review/ai-questions/q1': () => jsonResponse(current),
      'POST /api/review/ai-questions/q1/decision': ({ body }) => {
        sent.push(body);
        current = detail('REVIEWED');
        return jsonResponse(current);
      },
    });
    renderRoute('/review/q1');
    expect(await screen.findByText('Cambridge International · IGCSE · Biology (0610)')).toBeInTheDocument();
    expect(screen.getByText('Biology Coursebook, pp. 112–113')).toBeInTheDocument();
    expect(screen.getByText('Found in the cited pages')).toBeInTheDocument();
    const options = screen.getByRole('list', { name: 'Options' });
    expect(within(options).getByText('chloroplast').closest('li')).toHaveTextContent('Correct');
    expect(screen.queryByRole('link', { name: /Edit in the question bank/ })).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Send back' }));
    const dialog = await screen.findByRole('dialog', { name: 'Send back for changes' });
    await userEvent.click(within(dialog).getByRole('button', { name: 'Send back' }));
    expect(await within(dialog).findByText('Write a short note.')).toBeInTheDocument();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));

    await userEvent.click(screen.getByRole('button', { name: 'Approve' }));
    await waitFor(() => expect(sent).toEqual([{ decision: 'APPROVE', note: null }]));
    expect(await screen.findByText('Approved. An administrator can publish it now.')).toBeInTheDocument();
    expect(screen.getByText(/Approved by you/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Publish' })).not.toBeInTheDocument();
    expect(screen.getByText('An administrator publishes approved questions.')).toBeInTheDocument();
  });

  it('lets an administrator publish a reviewed question', async () => {
    let published = false;
    mockApi({
      ...admin,
      'GET /api/review/ai-questions/q1': () => jsonResponse(detail(published ? 'PUBLISHED' : 'REVIEWED')),
      'POST /api/review/ai-questions/q1/publish': () => {
        published = true;
        return jsonResponse(detail('PUBLISHED'));
      },
    });
    renderRoute('/review/q1');
    expect(await screen.findByRole('link', { name: /Edit in the question bank/ })).toHaveAttribute('href', '/admin/questions/q1');
    await userEvent.click(screen.getByRole('button', { name: 'Publish' }));
    expect(await screen.findByText('Published. Students can get this question now.')).toBeInTheDocument();
    expect(published).toBe(true);
  });
});
