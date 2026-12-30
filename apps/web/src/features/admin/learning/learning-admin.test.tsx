import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { categoryNursing } from '@/test/fixtures';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const admin = { id: 'admin-1', roles: ['ADMIN', 'STUDENT'], displayName: 'Kani Admin', email: 'kani@example.com' };
const nursing = { ...categoryNursing, status: 'ACTIVE', version: 0, examCount: 2, publishedExamCount: 1 };
const cambridge = { ...nursing, id: 'c-cam', name: 'Cambridge', slug: 'cambridge' };
const settings = {
  categoryId: 'c-cam',
  enabled: true,
  freeChapterCount: 1,
  defaultDisplayMode: 'SCROLL',
  defaultAccordionSingleOpen: false,
  version: 0,
  levels: 3,
  nodes: 2,
  publishedNodes: 1,
};
const levels = [
  {
    id: 't0',
    depth: 0,
    key: 'subject',
    name: 'Subject',
    pluralName: 'Subjects',
    holdsDisplaySettings: false,
    holdsSections: false,
  },
  {
    id: 't1',
    depth: 1,
    key: 'chapter',
    name: 'Chapter',
    pluralName: 'Chapters',
    holdsDisplaySettings: true,
    holdsSections: false,
  },
  {
    id: 't2',
    depth: 2,
    key: 'subtopic',
    name: 'Subtopic',
    pluralName: 'Subtopics',
    holdsDisplaySettings: false,
    holdsSections: true,
  },
];
const node = (id: string, parentId: string | null, depth: number, title: string, position: number, state = 'DRAFT') => ({
  id,
  parentId,
  typeId: `t${depth}`,
  depth,
  title,
  slug: title.toLowerCase().replace(/\s+/g, '-'),
  description: null,
  position,
  externalId: null,
  state,
  freeOverride: null,
  version: 0,
});

describe('Admin → Learning', () => {
  it('lists every category with its Learning status', async () => {
    mockApi({
      ...signedIn(admin),
      'GET /api/admin/catalog/categories': () => jsonResponse([nursing, cambridge]),
      'GET /api/admin/lessons/categories': () => jsonResponse([settings]),
    });
    renderRoute('/admin/learning');
    const table = await screen.findByRole('table', { name: 'Learning by category' });
    const [, nursingRow, cambridgeRow] = within(table).getAllByRole('row');
    expect(nursingRow).toHaveTextContent('Not set up');
    expect(within(nursingRow as HTMLElement).getByRole('link', { name: 'Set up Learning for Nursing' })).toHaveAttribute(
      'href',
      `/admin/learning/${nursing.id}`,
    );
    expect(cambridgeRow).toHaveTextContent('Shown under Learn1 published of 2');
  });

  it('sets up Learning, then saves the suggested levels', async () => {
    const puts: unknown[] = [];
    let configured = false;
    mockApi({
      ...signedIn(admin),
      'GET /api/admin/catalog/categories': () => jsonResponse([cambridge]),
      'GET /api/admin/lessons/categories/c-cam/settings': () =>
        configured
          ? jsonResponse({ ...settings, levels: 0, nodes: 0, publishedNodes: 0 })
          : jsonResponse({ type: 'about:blank', title: 'Not found', status: 404, code: 'NOT_FOUND' }, 404),
      'PUT /api/admin/lessons/categories/c-cam/settings': ({ body }) => {
        puts.push(body);
        configured = true;
        return jsonResponse({ ...settings, levels: 0, nodes: 0, publishedNodes: 0 });
      },
      'GET /api/admin/lessons/categories/c-cam/levels': () =>
        jsonResponse({ categoryId: 'c-cam', levels: [], chapterLevel: null, inUse: false }),
      'PUT /api/admin/lessons/categories/c-cam/levels': ({ body }) => {
        puts.push(body);
        return jsonResponse({ categoryId: 'c-cam', levels, chapterLevel: 'chapter', inUse: false });
      },
      'GET /api/admin/lessons/categories/c-cam/tree': () => jsonResponse({ categoryId: 'c-cam', levels, nodes: [] }),
    });
    renderRoute('/admin/learning/c-cam');
    expect(await screen.findByText('Learning isn’t set up for this category yet.')).toBeInTheDocument();
    await userEvent.clear(screen.getByLabelText('Free chapters per subject'));
    await userEvent.type(screen.getByLabelText('Free chapters per subject'), '2');
    await userEvent.click(screen.getByRole('button', { name: 'Set up Learning' }));
    await waitFor(() =>
      expect(puts[0]).toEqual({
        enabled: true,
        freeChapterCount: 2,
        defaultDisplayMode: 'TABS',
        defaultAccordionSingleOpen: false,
        version: null,
      }),
    );

    // the suggested levels are offered; the admin renames the last one before saving
    const last = await screen.findByLabelText('Level 3 name');
    expect(last).toHaveValue('Subtopic');
    await userEvent.clear(last);
    await userEvent.type(last, 'Lesson');
    await userEvent.click(screen.getByRole('button', { name: 'Save levels' }));
    await waitFor(() =>
      expect(puts[1]).toEqual({
        levels: [
          { key: 'subject', name: 'Subject', pluralName: 'Subjects' },
          { key: 'chapter', name: 'Chapter', pluralName: 'Chapters' },
          { key: 'lesson', name: 'Lesson', pluralName: 'Subtopics' },
        ],
        chapterLevel: 'chapter',
      }),
    );
  });

  it('builds the tree: add, edit, reorder and delete', async () => {
    const calls: { method: string; path: string; body: unknown }[] = [];
    const record =
      (method: string, path: string, response: unknown, status = 200) =>
      ({ body }: { body: unknown }) => {
        calls.push({ method, path, body });
        return status === 204 ? new Response(null, { status }) : jsonResponse(response, status);
      };
    const biology = node('n-bio', null, 0, 'Biology', 0, 'PUBLISHED');
    const first = node('n-c01', 'n-bio', 1, 'Cell structure', 0);
    const second = node('n-c02', 'n-bio', 1, 'Biological molecules', 1);
    mockApi({
      ...signedIn(admin),
      'GET /api/admin/catalog/categories': () => jsonResponse([cambridge]),
      'GET /api/admin/lessons/categories/c-cam/settings': () => jsonResponse(settings),
      'GET /api/admin/lessons/categories/c-cam/levels': () =>
        jsonResponse({ categoryId: 'c-cam', levels, chapterLevel: 'chapter', inUse: true }),
      'GET /api/admin/lessons/categories/c-cam/tree': () =>
        jsonResponse({ categoryId: 'c-cam', levels, nodes: [biology, first, second] }),
      'POST /api/admin/lessons/categories/c-cam/nodes': record('POST', 'nodes', node('n-c03', 'n-bio', 1, 'Enzymes', 2), 201),
      'PUT /api/admin/lessons/nodes/n-c01': record('PUT', 'n-c01', { ...first, state: 'PUBLISHED' }),
      'POST /api/admin/lessons/nodes/n-c01/move': record('POST', 'move', first),
      'DELETE /api/admin/lessons/nodes/n-c02': record('DELETE', 'n-c02', null, 204),
    });
    renderRoute('/admin/learning/c-cam');
    // only names can change once the tree has items
    expect(await screen.findByLabelText('Level 1 key')).toBeDisabled();

    await userEvent.click(await screen.findByRole('button', { name: 'Add chapter to Biology' }));
    const add = await screen.findByRole('dialog', { name: 'Add a chapter' });
    await userEvent.type(within(add).getByLabelText('Title'), 'Enzymes');
    await userEvent.click(within(add).getByRole('button', { name: 'Add' }));
    expect(await screen.findByText('“Enzymes” added as a draft.')).toBeInTheDocument();
    expect(calls.at(-1)).toEqual({ method: 'POST', path: 'nodes', body: { parentId: 'n-bio', title: 'Enzymes' } });

    await userEvent.click(screen.getByRole('button', { name: 'Edit Cell structure' }));
    const edit = await screen.findByRole('dialog', { name: 'Edit chapter' });
    await userEvent.selectOptions(within(edit).getByLabelText('State'), 'PUBLISHED');
    await userEvent.selectOptions(within(edit).getByLabelText('Free or paid'), 'true');
    await userEvent.type(within(edit).getByLabelText('Canonical id'), 'C01');
    await userEvent.click(within(edit).getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('“Cell structure” saved.')).toBeInTheDocument();
    expect(calls.at(-1)?.body).toEqual({
      version: 0,
      title: 'Cell structure',
      slug: 'cell-structure',
      description: null,
      externalId: 'C01',
      state: 'PUBLISHED',
      freeOverride: true,
    });

    expect(screen.getByRole('button', { name: 'Move Cell structure up' })).toBeDisabled();
    await userEvent.click(screen.getByRole('button', { name: 'Move Cell structure down' }));
    await waitFor(() => expect(calls.at(-1)).toEqual({ method: 'POST', path: 'move', body: { parentId: 'n-bio', position: 1 } }));

    await userEvent.click(screen.getByRole('button', { name: 'Delete Biological molecules' }));
    expect(await screen.findByText('“Biological molecules” deleted.')).toBeInTheDocument();
  });

  it('splits a subject into AS and A Level from the chosen chapter', async () => {
    let sent: unknown;
    const nodes = [
      node('bio', null, 0, 'Biology (9700)', 0, 'PUBLISHED'),
      node('c1', 'bio', 1, '1. Cells', 0),
      node('c2', 'bio', 1, '2. Enzymes', 1),
      node('c3', 'bio', 1, '3. Energy', 2),
    ];
    mockApi({
      ...signedIn(admin),
      'GET /api/admin/catalog/categories': () => jsonResponse([cambridge]),
      'GET /api/admin/lessons/categories/c-cam/settings': () => jsonResponse(settings),
      'GET /api/admin/lessons/categories/c-cam/levels': () =>
        jsonResponse({ categoryId: 'c-cam', levels, chapterLevel: 'chapter', inUse: true }),
      'GET /api/admin/lessons/categories/c-cam/tree': () => jsonResponse({ categoryId: 'c-cam', levels, nodes }),
      'POST /api/admin/lessons/categories/c-cam/parts': ({ body }) => {
        sent = body;
        return jsonResponse({ categoryId: 'c-cam', levels, nodes });
      },
    });
    renderRoute('/admin/learning/c-cam');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Split into AS and A Level' }));
    const dialog = screen.getByRole('dialog', { name: 'Split into AS and A Level' });
    await user.selectOptions(within(dialog).getByLabelText('Biology (9700): A Level starts at'), '3. Energy');
    await user.click(within(dialog).getByRole('button', { name: 'Split' }));
    expect(await screen.findByText(/^The subject is split\./)).toBeInTheDocument();
    expect(sent).toEqual({
      levelName: 'Level',
      levelPlural: 'Levels',
      subjects: [
        {
          subjectId: 'bio',
          parts: [
            { title: 'AS Level', chapterIds: ['c1', 'c2'] },
            { title: 'A Level', chapterIds: ['c3'] },
          ],
        },
      ],
    });
  });
});
