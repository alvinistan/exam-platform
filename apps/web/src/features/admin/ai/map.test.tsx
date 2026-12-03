import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const admin = signedIn({ roles: ['ADMIN', 'STUDENT'] });

const curriculum = {
  id: 'cur-bio',
  board: 'Cambridge International',
  level: 'IGCSE',
  subject: 'Biology',
  subjectCode: '0610',
  subjectLabel: 'Biology (0610)',
  status: 'ACTIVE',
  materialCount: 1,
  version: 0,
  createdAt: '2026-11-01T08:00:00Z',
  updatedAt: '2026-11-01T08:00:00Z',
};

const node = (id: string, kind: string, name: string, extra: Record<string, unknown> = {}) => ({
  id,
  curriculumId: 'cur-bio',
  kind,
  name,
  description: null,
  status: 'APPROVED',
  origin: 'STRUCTURE',
  sourceCount: 1,
  version: 0,
  createdAt: '2026-11-29T00:00:00Z',
  updatedAt: '2026-11-29T00:00:00Z',
  ...extra,
});

const cells = node('n-cells', 'CHAPTER', 'Chapter 1 Cells');
const membrane = node('n-mem', 'TOPIC', '1.1 Cell membrane');
const plants = node('n-plants', 'CHAPTER', 'Chapter 2 Plants');
const osmosis = node('n-osm', 'CONCEPT', 'osmosis', { status: 'PROPOSED', origin: 'AI', description: 'Movement of water.' });

const graph = {
  curriculumId: 'cur-bio',
  nodes: [cells, membrane, plants, osmosis],
  edges: [
    { id: 'e1', fromId: 'n-cells', toId: 'n-mem', relation: 'CONTAINS', status: 'APPROVED', origin: 'STRUCTURE', createdAt: '' },
    { id: 'e2', fromId: 'n-mem', toId: 'n-osm', relation: 'COVERS', status: 'PROPOSED', origin: 'AI', createdAt: '' },
  ],
  proposed: 2,
};

const detail = (n: ReturnType<typeof node>) => ({
  node: n,
  edges: [
    {
      edge: graph.edges[1],
      direction: 'IN',
      otherId: 'n-mem',
      otherName: '1.1 Cell membrane',
      otherKind: 'TOPIC',
    },
  ],
  sources: [
    {
      chunkId: 'c1',
      materialId: 'mat-1',
      materialTitle: 'Biology Coursebook',
      sectionTitle: '1.1 Cell membrane',
      pageFrom: 4,
      pageTo: 5,
      text: 'Osmosis is the movement of water through a partially permeable membrane.',
    },
  ],
  outcomes: [],
  facts: [],
});

describe('knowledge map', () => {
  it('shows chapters with their topics, concepts to review, and where a concept is taught', async () => {
    let sent: { body: unknown; ifMatch: string | null } | null = null;
    mockApi({
      ...admin,
      'GET /api/admin/ai/curricula': () => jsonResponse([curriculum]),
      'GET /api/admin/ai/graph': () => jsonResponse(graph),
      'GET /api/admin/ai/graph/nodes/n-osm': () => jsonResponse(detail(osmosis)),
      'PUT /api/admin/ai/graph/nodes/n-osm': ({ body, init }) => {
        sent = { body, ifMatch: new Headers(init?.headers).get('If-Match') };
        return jsonResponse(detail({ ...osmosis, status: 'APPROVED', version: 1 }));
      },
    });
    renderRoute('/admin/ai/map');
    const chapters = await screen.findByRole('list', { name: 'Chapters and topics' });
    const items = within(chapters)
      .getAllByRole('button')
      .map((b) => b.textContent);
    expect(items).toEqual(['Chapter 1 CellsChapter', '1.1 Cell membraneTopic', 'Chapter 2 PlantsChapter']);
    expect(screen.getByRole('button', { name: 'Approve all to review (2)' })).toBeInTheDocument();

    const concepts = screen.getByRole('list', { name: 'Concepts' });
    await userEvent.click(within(concepts).getByRole('button', { name: /osmosis/ }));
    expect(await screen.findByRole('heading', { name: 'osmosis' })).toBeInTheDocument();
    expect(screen.getByText('Suggested by AI')).toBeInTheDocument();
    expect(screen.getByText(/Covered in/)).toHaveTextContent('Covered in 1.1 Cell membraneTo review');
    expect(screen.getByText(/partially permeable membrane/)).toBeInTheDocument();
    expect(screen.getByText(/1.1 Cell membrane · pp. 4–5/)).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Approve' }));
    await waitFor(() =>
      expect(sent).toEqual({
        ifMatch: '"0"',
        body: { name: 'osmosis', description: 'Movement of water.', status: 'APPROVED' },
      }),
    );
  });

  it('adds a prerequisite link', async () => {
    let sent: unknown = null;
    mockApi({
      ...admin,
      'GET /api/admin/ai/curricula': () => jsonResponse([curriculum]),
      'GET /api/admin/ai/graph': () => jsonResponse(graph),
      'GET /api/admin/ai/graph/nodes/n-cells': () => jsonResponse({ ...detail(cells), edges: [] }),
      'POST /api/admin/ai/graph/edges': ({ body }) => {
        sent = body;
        return jsonResponse(detail(cells), 201);
      },
    });
    renderRoute('/admin/ai/map?curriculum=cur-bio&node=n-cells');
    await userEvent.click(await screen.findByRole('button', { name: 'Add a link' }));
    const dialog = await screen.findByRole('dialog', { name: 'Link “Chapter 1 Cells”' });
    await userEvent.selectOptions(within(dialog).getByLabelText('…this'), 'n-plants');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Add link' }));
    await waitFor(() => expect(sent).toEqual({ fromId: 'n-cells', toId: 'n-plants', relation: 'PREREQUISITE' }));
  });
});
