import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { clearSession } from '@/lib/auth/session';

const admin = signedIn({ roles: ['ADMIN', 'STUDENT'] });

beforeEach(() => {
  URL.createObjectURL = vi.fn(() => 'blob:picture');
  URL.revokeObjectURL = vi.fn();
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockReturnValue({
    left: 0,
    top: 0,
    width: 400,
    height: 300,
    right: 400,
    bottom: 300,
    x: 0,
    y: 0,
    toJSON: () => ({}),
  });
});

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  clearSession();
});

const png = () => new Response('png', { status: 200, headers: { 'Content-Type': 'image/png' } });

const CELL = [
  { letter: 'A', x: 0.1, y: 0.2, text: 'nucleus' },
  { letter: 'B', x: 0.5, y: 0.5, text: 'chloroplast' },
  { letter: 'C', x: 0.8, y: 0.3, text: 'cell wall' },
];

const labels = (extra: Record<string, unknown> = {}) => ({
  materialId: 'img-1',
  title: 'Leaf cell',
  versionNo: 1,
  width: 400,
  height: 300,
  annotationId: 'set-1',
  version: 1,
  revision: 1,
  markers: CELL,
  altText: 'Diagram: Leaf cell, with parts labelled by letters',
  approvedRevision: null,
  approvedBy: null,
  approvedAt: null,
  questionBlocker: 'Name at least 4 labelled parts to make questions (3 named).',
  revisions: [{ revisionNo: 1, markerCount: 3, namedCount: 3, note: null, createdBy: 'a', createdAt: '2026-11-30T10:00:00Z' }],
  ...extra,
});

describe('labelling a diagram', () => {
  it('adds a letter where the picture is clicked, names it and saves a new revision', async () => {
    const saved: { body: unknown; ifMatch: string | null }[] = [];
    mockApi({
      ...admin,
      'GET /api/admin/ai/images/img-1/labels': () => jsonResponse(labels()),
      'GET /api/admin/ai/materials/img-1/versions/1/file': png,
      'PUT /api/admin/ai/images/img-1/labels': ({ body, init }) => {
        saved.push({ body, ifMatch: new Headers(init?.headers).get('If-Match') });
        return jsonResponse(labels({ version: 2, revision: 2, questionBlocker: null }));
      },
    });
    renderRoute('/admin/ai/images/img-1');
    expect(await screen.findByRole('heading', { name: 'Label the diagram' })).toBeInTheDocument();
    expect(screen.getByText('Not ready to approve')).toBeInTheDocument();
    const picture = await screen.findByRole('img', { name: /Leaf cell/ });
    fireEvent.pointerDown(picture, { clientX: 100, clientY: 225 });
    const d = await screen.findByRole('button', { name: 'Label D, not named yet' });
    expect(d).toHaveStyle({ left: '25%', top: '75%' });
    await userEvent.type(screen.getByLabelText('Name of D'), 'vacuole');
    // moved with the keyboard
    d.focus();
    await userEvent.keyboard('{ArrowRight}');
    expect(screen.getByText('Unsaved changes')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Save as revision 2' }));
    await waitFor(() => expect(saved).toHaveLength(1));
    expect(saved[0]?.ifMatch).toBe('1');
    expect(saved[0]?.body).toMatchObject({
      markers: [...CELL, { letter: 'D', x: 0.26, y: 0.75, text: 'vacuole' }],
      note: null,
    });
  });

  it('shows the approved revision’s questions and sends them to the question bank', async () => {
    let sent: unknown;
    mockApi({
      ...admin,
      'GET /api/admin/ai/images/img-1/labels': () =>
        jsonResponse(labels({ approvedRevision: 1, approvedAt: '2026-11-30T10:05:00Z', questionBlocker: null })),
      'GET /api/admin/ai/materials/img-1/versions/1/file': png,
      'GET /api/admin/ai/images/img-1/labels/1/picture.png': png,
      'GET /api/admin/ai/images/img-1/labels/1/questions': () =>
        jsonResponse([
          {
            id: 'q1',
            kind: 'WHICH_LETTER',
            letter: 'A',
            question: 'In the diagram, which letter shows the nucleus?',
            options: ['A', 'B', 'C', 'D'],
            correct: 'A',
            explanation: 'In this diagram, A shows the nucleus.',
            keyPoints: [],
            difficulty: 'SIMPLE',
          },
          {
            id: 'q2',
            kind: 'WHAT_PART',
            letter: 'A',
            question: 'In the diagram, what is the part labelled A?',
            options: ['Cell wall', 'Chloroplast', 'Nucleus', 'Vacuole'],
            correct: 'C',
            explanation: 'In this diagram, A shows the nucleus.',
            keyPoints: [],
            difficulty: 'MEDIUM',
          },
        ]),
      'GET /api/admin/ai/question-bank/status': () => jsonResponse({ configured: true }),
      'GET /api/admin/catalog/subjects': () =>
        jsonResponse([
          {
            id: 's1',
            title: 'Biology',
            status: 'ACTIVE',
            modules: [{ id: 'm1', title: 'Topics', status: 'ACTIVE', topics: [{ id: 't1', title: 'Cells', status: 'ACTIVE' }] }],
          },
        ]),
      'POST /api/admin/ai/images/img-1/labels/1/send': ({ body }) => {
        sent = body;
        return jsonResponse({ sent: 1, already: 0, skipped: [], stoppedBecause: null });
      },
    });
    renderRoute('/admin/ai/images/img-1');
    expect(await screen.findByText(/Revision 1 is approved/)).toBeInTheDocument();
    const section = (await screen.findByRole('heading', { name: 'Questions from revision 1' })).closest('div')?.parentElement;
    if (!section) throw new Error('no section');
    expect(await within(section).findByText('2 questions')).toBeInTheDocument();
    expect(within(section).getByText('What students see: letters only.')).toBeInTheDocument();
    await userEvent.selectOptions(await within(section).findByLabelText('Exam topic'), 't1');
    await userEvent.click(within(section).getByLabelText(/What is the part labelled/));
    await userEvent.click(within(section).getByRole('button', { name: 'Send 1' }));
    await waitFor(() => expect(sent).toEqual({ topicId: 't1', bank: 'MAIN', kinds: ['WHICH_LETTER'] }));
    expect(await within(section).findByText('1 sent to the question bank.')).toBeInTheDocument();
  });
});
