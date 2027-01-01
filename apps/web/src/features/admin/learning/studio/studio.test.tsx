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
const cambridge = { ...categoryNursing, id: 'c-cam', name: 'Cambridge', slug: 'cambridge', status: 'ACTIVE', version: 0 };
const level = (depth: number, key: string, name: string) => ({
  id: `t${depth}`,
  depth,
  key,
  name,
  pluralName: `${name}s`,
  holdsDisplaySettings: depth === 1,
  holdsSections: depth === 2,
});
const levels = [level(0, 'subject', 'Subject'), level(1, 'chapter', 'Chapter'), level(2, 'subtopic', 'Subtopic')];
const node = (id: string, parentId: string | null, depth: number, title: string, externalId: string | null = null) => ({
  id,
  parentId,
  typeId: `t${depth}`,
  depth,
  title,
  slug: title.toLowerCase(),
  description: null,
  position: 0,
  externalId,
  state: 'DRAFT',
  freeOverride: null,
  version: 0,
});
const nodes = [
  node('n-bio', null, 0, 'Biology'),
  node('n-c01', 'n-bio', 1, 'Cell structure', 'C01'),
  node('n-s01', 'n-c01', 2, 'Microscopes', 'C01-S01'),
];
const itemSection = {
  sectionId: 's-learn',
  key: 'learn',
  categoryName: 'Learn',
  iconKey: 'book-open',
  categoryEnabled: true,
  studentVisible: true,
  inherited: { enabled: true, name: 'Learn', position: 0 },
  inheritedFrom: null,
  own: null,
  effective: { enabled: true, name: 'Learn', position: 0 },
};
const topic = {
  id: 'tp-core',
  sectionId: 's-learn',
  title: 'Core Explanation',
  description: null,
  position: 0,
  enabled: true,
  studentVisible: true,
  version: 0,
};
const topicInfo = (allowedBlocks: string[]) => ({
  topicId: 'tp-core',
  title: 'Core Explanation',
  description: null,
  nodeId: 'n-s01',
  nodeTitle: 'Microscopes',
  nodeExternalId: 'C01-S01',
  sectionId: 's-learn',
  sectionKey: 'learn',
  sectionName: 'Learn',
  categoryId: 'c-cam',
  allowedBlocks,
});
const ALL = [
  'heading',
  'paragraph',
  'list',
  'table',
  'image',
  'equation',
  'callout',
  'summary',
  'divider',
  'question',
  'download',
];
const draft = (extra: Record<string, unknown> = {}) => ({
  id: 'v1',
  number: 1,
  status: 'DRAFT',
  body: { type: 'doc', content: [{ type: 'paragraph', content: [{ type: 'text', text: 'Microscopes magnify.' }] }] },
  sourceType: 'MANUAL',
  validationStatus: 'PASSED',
  validationReport: [],
  editVersion: 4,
  baseVersionNumber: null,
  mediaKeys: [],
  words: 2,
  updatedBy: 'admin-1',
  updatedAt: '2026-12-06T03:00:00Z',
  createdAt: '2026-12-06T03:00:00Z',
  ...extra,
});
const media = (key: string, extra: Record<string, unknown> = {}) => ({
  key,
  categoryId: 'c-cam',
  contentType: 'image/png',
  sizeBytes: 20480,
  width: 400,
  height: 300,
  fileName: 'onion-cells.png',
  altText: null,
  caption: null,
  attribution: null,
  rightsStatus: 'UNKNOWN',
  licenceNote: null,
  knowledgeIds: [],
  reviewStatus: 'UNCHECKED',
  usedBy: 0,
  version: 0,
  createdAt: '2026-12-06T03:00:00Z',
  url: `/api/lessons/media/${key}?expires=1&sig=x`,
  ...extra,
});

function routes(extra: Record<string, Parameters<typeof mockApi>[0][string]> = {}) {
  return {
    ...signedIn(admin),
    'GET /api/admin/catalog/categories': () => jsonResponse([cambridge]),
    'GET /api/admin/lessons/categories/c-cam/tree': () => jsonResponse({ categoryId: 'c-cam', levels, nodes }),
    'GET /api/admin/lessons/nodes/n-s01/topics': () =>
      jsonResponse({
        nodeId: 'n-s01',
        categoryId: 'c-cam',
        title: 'Microscopes',
        sections: [{ section: itemSection, topics: [topic] }],
      }),
    'GET /api/admin/ai/packages': () => jsonResponse([]),
    ...extra,
  };
}

describe('Admin → Learning → Content Studio', () => {
  it('starts a draft, saves with If-Match, and handles a conflict and a refusal', async () => {
    let document: unknown = null;
    const saves: { body: unknown; ifMatch: string | null }[] = [];
    let reply: 'ok' | 'conflict' | 'invalid' = 'ok';
    mockApi(
      routes({
        'GET /api/admin/lessons/nodes/n-s01/documents': () =>
          jsonResponse([
            {
              topicId: 'tp-core',
              documentId: document ? 'd1' : null,
              draftNumber: document ? 1 : null,
              draftValidation: null,
              publishedNumber: null,
              updatedAt: null,
            },
          ]),
        'GET /api/admin/lessons/topics/tp-core/document': () => jsonResponse({ topic: topicInfo(ALL), document, media: {} }),
        'POST /api/admin/lessons/topics/tp-core/draft': () => {
          document = { id: 'd1', draft: draft(), published: null, versions: [], events: [] };
          return jsonResponse({ topic: topicInfo(ALL), document, media: {} }, 201);
        },
        'PUT /api/admin/lessons/documents/d1/draft': ({ body, init }) => {
          saves.push({ body, ifMatch: new Headers(init?.headers).get('If-Match') });
          if (reply === 'conflict') {
            return jsonResponse(
              {
                type: 'about:blank',
                title: 'Conflict',
                status: 409,
                code: 'CONFLICT',
                detail: 'Someone else saved.',
                currentEditVersion: 9,
              },
              409,
            );
          }
          if (reply === 'invalid') {
            return jsonResponse(
              {
                type: 'about:blank',
                title: 'Validation failed',
                status: 400,
                code: 'VALIDATION_FAILED',
                detail: 'This section doesn’t use tables.',
                bodyProblems: [{ path: 'content[1]', message: 'This section doesn’t use tables.' }],
              },
              400,
            );
          }
          return jsonResponse(
            draft({
              editVersion: 5 + saves.length,
              words: 6,
              validationStatus: 'WARNINGS',
              validationReport: [{ level: 'WARNING', code: 'EMPTY', message: 'Fine for now.', path: null }],
            }),
          );
        },
      }),
    );
    renderRoute('/admin/learning/c-cam/studio?node=n-s01&topic=tp-core');
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Start writing' }));
    const toolbar = await screen.findByRole('toolbar', { name: 'Formatting' });
    expect(screen.getByRole('textbox', { name: 'Lesson for Core Explanation' })).toHaveTextContent('Microscopes magnify.');
    expect(screen.getByRole('status')).toHaveTextContent('All changes saved');

    // insert an equation through its dialog, then save without waiting for autosave
    await user.click(within(toolbar).getByRole('button', { name: 'Insert an equation' }));
    const formula = await screen.findByRole('dialog', { name: 'Insert a formula' });
    await user.type(within(formula).getByLabelText('LaTeX'), 'M = I / A');
    await user.click(within(formula).getByRole('button', { name: 'Insert formula' }));
    expect(screen.getByRole('status')).toHaveTextContent('Unsaved changes');
    await user.click(screen.getByRole('button', { name: 'Save now' }));
    await waitFor(() => expect(saves).toHaveLength(1));
    expect(saves[0]?.ifMatch).toBe('"4"');
    expect(JSON.stringify(saves[0]?.body)).toContain('"type":"equation"');
    expect(await screen.findByText(/Saved at/)).toBeInTheDocument();
    expect(within(screen.getByRole('complementary', { name: 'Lesson details' })).getByText('Fine for now.')).toBeInTheDocument();

    // someone else saved: nothing is lost, and Keep mine saves over theirs with their version
    reply = 'conflict';
    await user.click(within(toolbar).getByRole('button', { name: 'Divider' }));
    await user.click(screen.getByRole('button', { name: 'Save now' }));
    expect(await screen.findByText('Someone else saved this draft')).toBeInTheDocument();
    expect(saves[1]?.ifMatch).toBe('"6"');
    reply = 'ok';
    await user.click(screen.getByRole('button', { name: 'Keep mine' }));
    await waitFor(() => expect(saves).toHaveLength(3));
    expect(saves[2]?.ifMatch).toBe('"9"');

    // a refused body says why and stays here
    reply = 'invalid';
    await user.click(within(toolbar).getByRole('button', { name: 'Divider' }));
    await user.click(screen.getByRole('button', { name: 'Save now' }));
    expect(await screen.findByText('This change can’t be saved')).toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent('Not saved');
  });

  it('offers only the blocks the section allows, and a question dialog that checks itself', async () => {
    const saves: unknown[] = [];
    mockApi(
      routes({
        'GET /api/admin/lessons/nodes/n-s01/documents': () => jsonResponse([]),
        'GET /api/admin/lessons/topics/tp-core/document': () =>
          jsonResponse({
            topic: topicInfo(['heading', 'paragraph', 'question']),
            document: { id: 'd1', draft: draft(), published: null, versions: [], events: [] },
            media: {},
          }),
        'PUT /api/admin/lessons/documents/d1/draft': ({ body }) => {
          saves.push(body);
          return jsonResponse(draft({ editVersion: 5 }));
        },
      }),
    );
    renderRoute('/admin/learning/c-cam/studio?node=n-s01&topic=tp-core');
    const user = userEvent.setup();
    const toolbar = await screen.findByRole('toolbar', { name: 'Formatting' });
    expect(within(toolbar).getByLabelText('Text style')).toBeInTheDocument();
    for (const name of ['Insert a table', 'Insert an image', 'Bulleted list', 'Divider', 'Add a download']) {
      expect(within(toolbar).queryByRole('button', { name })).not.toBeInTheDocument();
    }

    await user.click(within(toolbar).getByRole('button', { name: 'Add a question' }));
    const dialog = await screen.findByRole('dialog', { name: 'Add a question' });
    await user.type(within(dialog).getByLabelText('Question'), 'Which limits detail?');
    await user.click(within(dialog).getByRole('button', { name: 'Add question' }));
    expect(within(dialog).getByText('Every option needs text.')).toBeInTheDocument();
    await user.type(within(dialog).getByLabelText('Option A'), 'Resolution');
    await user.type(within(dialog).getByLabelText('Option B'), 'Magnification');
    await user.click(within(dialog).getByRole('button', { name: 'Add question' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByText('Which limits detail?')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Save now' }));
    await waitFor(() => expect(saves).toHaveLength(1));
    expect(JSON.stringify(saves[0])).toContain('"prompt":"Which limits detail?"');
  });

  it('previews native questions interactively and appends them to the draft only after confirmation', async () => {
    const saves: unknown[] = [];
    mockApi(
      routes({
        'GET /api/admin/lessons/nodes/n-s01/documents': () => jsonResponse([]),
        'GET /api/admin/lessons/topics/tp-core/document': () =>
          jsonResponse({
            topic: topicInfo(ALL),
            document: { id: 'd1', draft: draft(), published: null, versions: [], events: [] },
            media: {},
          }),
        'PUT /api/admin/lessons/documents/d1/draft': ({ body }) => {
          saves.push(body);
          return jsonResponse(draft({ editVersion: 5 }));
        },
      }),
    );
    renderRoute('/admin/learning/c-cam/studio?node=n-s01&topic=tp-core');
    const user = userEvent.setup();
    const toolbar = await screen.findByRole('toolbar', { name: 'Formatting' });
    await user.click(within(toolbar).getByRole('button', { name: 'Import article' }));
    const dialog = await screen.findByRole('dialog', { name: 'Import article' });
    await user.click(within(dialog).getByRole('button', { name: 'Load sample format' }));
    await user.click(within(dialog).getByRole('button', { name: 'Validate and preview' }));
    expect(await within(dialog).findByText(/1 interactive questions/)).toBeInTheDocument();
    expect(within(dialog).queryByText('Oxygen attracts shared electrons more strongly than hydrogen.')).not.toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Hint' }));
    expect(within(dialog).getByText('Hint: Think about electron sharing.')).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Show answer' }));
    expect(within(dialog).getByText('Oxygen attracts shared electrons more strongly than hydrogen.')).toBeInTheDocument();
    expect(saves).toHaveLength(0);
    await user.click(within(dialog).getByRole('button', { name: 'Append to draft' }));
    expect(screen.queryByRole('dialog', { name: 'Import article' })).not.toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'Lesson for Core Explanation' })).toHaveTextContent('Microscopes magnify.');
    await user.click(screen.getByRole('button', { name: 'Save now' }));
    await waitFor(() => expect(saves).toHaveLength(1));
    expect(JSON.stringify(saves[0])).toContain('"type":"question"');
    expect(JSON.stringify(saves[0])).toContain('"prompt":"Why is water polar?"');
    expect(JSON.stringify(saves[0])).toContain('Microscopes magnify.');
  });

  it('shows a published version and edits it in a new draft; inserts an image from the library', async () => {
    let posted: unknown;
    let document: Record<string, unknown> = {
      id: 'd1',
      draft: null,
      published: {
        id: 'v1',
        number: 1,
        status: 'PUBLISHED',
        sourceType: 'MANUAL',
        validationStatus: 'PASSED',
        updatedBy: null,
        updatedAt: '2026-12-01T00:00:00Z',
        createdAt: '2026-12-01T00:00:00Z',
      },
      versions: [
        {
          id: 'v1',
          number: 1,
          status: 'PUBLISHED',
          sourceType: 'MANUAL',
          validationStatus: 'PASSED',
          updatedBy: null,
          updatedAt: '2026-12-01T00:00:00Z',
          createdAt: '2026-12-01T00:00:00Z',
        },
      ],
      events: [
        {
          id: 'e1',
          versionNumber: 1,
          action: 'PUBLISHED',
          fromStatus: 'APPROVED',
          toStatus: 'PUBLISHED',
          note: null,
          actorId: null,
          createdAt: '2026-12-01T00:00:00Z',
        },
      ],
    };
    mockApi(
      routes({
        'GET /api/admin/lessons/nodes/n-s01/documents': () => jsonResponse([]),
        'GET /api/admin/lessons/topics/tp-core/document': () => jsonResponse({ topic: topicInfo(ALL), document, media: {} }),
        'GET /api/admin/lessons/documents/d1/versions/1': () =>
          jsonResponse({
            version: draft({
              id: 'v1',
              status: 'PUBLISHED',
              body: { type: 'doc', content: [{ type: 'paragraph', content: [{ type: 'text', text: 'The published lesson.' }] }] },
            }),
            media: {},
          }),
        'POST /api/admin/lessons/topics/tp-core/draft': ({ body }) => {
          posted = body;
          document = { ...document, draft: draft({ number: 2, baseVersionNumber: 1 }) };
          return jsonResponse({ topic: topicInfo(ALL), document, media: {} }, 201);
        },
        'GET /api/admin/lessons/categories/c-cam/media': () => jsonResponse({ items: [media('a1.png')], total: 1 }),
      }),
    );
    renderRoute('/admin/learning/c-cam/studio?node=n-s01&topic=tp-core');
    const user = userEvent.setup();
    expect(await screen.findByText('Version 1 is published')).toBeInTheDocument();
    expect(await screen.findByText('The published lesson.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Edit in a new draft' }));
    expect(posted).toEqual({ fromVersion: null });
    expect(await screen.findByText('Draft version 2, from version 1 · 2 words')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Insert an image' }));
    const dialog = await screen.findByRole('dialog', { name: 'Insert an image' });
    await user.click(await within(dialog).findByRole('button', { name: /onion-cells\.png/ }));
    await user.click(within(dialog).getByRole('button', { name: 'Insert image' }));
    expect(within(dialog).getByText('Describe the image for people who can’t see it.')).toBeInTheDocument();
    await user.type(within(dialog).getByLabelText('Alt text'), 'Onion cells');
    await user.click(within(dialog).getByRole('button', { name: 'Insert image' }));
    expect(await screen.findByRole('img', { name: 'Onion cells' })).toHaveAttribute(
      'src',
      '/api/lessons/media/a1.png?expires=1&sig=x',
    );
  });
});

describe('Admin → Learning → Media', () => {
  it('lists files, records rights and keeps files in use', async () => {
    let saved: unknown;
    mockApi(
      routes({
        'GET /api/admin/lessons/categories/c-cam/media': () =>
          jsonResponse({
            items: [
              media('a1.png'),
              media('b2.pdf', {
                contentType: 'application/pdf',
                width: null,
                height: null,
                fileName: 'worksheet.pdf',
                usedBy: 2,
              }),
            ],
            total: 2,
          }),
        'PUT /api/admin/lessons/media/a1.png': ({ body }) => {
          saved = body;
          return jsonResponse(media('a1.png', { rightsStatus: 'OWNED', reviewStatus: 'CHECKED', version: 1 }));
        },
      }),
    );
    renderRoute('/admin/learning/c-cam/media');
    const user = userEvent.setup();
    const list = await screen.findByRole('list', { name: 'Media' });
    expect(within(list).getAllByRole('listitem')).toHaveLength(2);
    expect(within(list).getAllByText('Not checked')).toHaveLength(2);

    await user.click(within(list).getByRole('button', { name: 'Details of worksheet.pdf' }));
    const pdf = await screen.findByRole('dialog', { name: 'worksheet.pdf' });
    expect(within(pdf).getByRole('button', { name: 'Delete' })).toBeDisabled();
    expect(within(pdf).getByText(/Used in 2 lesson versions/)).toBeInTheDocument();
    await user.click(within(pdf).getByRole('button', { name: 'Cancel' }));

    await user.click(within(list).getByRole('button', { name: 'Details of onion-cells.png' }));
    const dialog = await screen.findByRole('dialog', { name: 'onion-cells.png' });
    expect(within(dialog).getByText('Lessons using this file can’t be published yet')).toBeInTheDocument();
    await user.selectOptions(within(dialog).getByLabelText('Rights'), 'OWNED');
    await user.click(within(dialog).getByLabelText('Checked'));
    expect(within(dialog).getByRole('button', { name: 'Save details' })).toBeDisabled(); // alt text first
    await user.type(within(dialog).getByLabelText('Alt text'), 'Onion cells');
    await user.type(within(dialog).getByLabelText('Knowledge ids'), 'C01-S01-K001, C01-S01-K002');
    expect(within(dialog).queryByText('Lessons using this file can’t be published yet')).not.toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Save details' }));
    await waitFor(() => expect(saved).toBeDefined());
    expect(saved).toMatchObject({
      altText: 'Onion cells',
      rightsStatus: 'OWNED',
      reviewStatus: 'CHECKED',
      knowledgeIds: ['C01-S01-K001', 'C01-S01-K002'],
      version: 0,
    });
  });
});

