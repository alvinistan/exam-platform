import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { categoryNursing } from '@/test/fixtures';
import { clearSession } from '@/lib/auth/session';
import { diffLines, lessonLines } from '@/features/review/lessons/lessonDiff';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const admin = { id: 'admin-1', roles: ['ADMIN', 'STUDENT'], displayName: 'Kani Admin', email: 'kani@example.com' };
const reviewer = { id: 'rev-1', roles: ['REVIEWER', 'STUDENT'], displayName: 'Ravi Reviewer', email: 'ravi@example.com' };
const cambridge = { ...categoryNursing, id: 'c-cam', name: 'Cambridge', slug: 'cambridge', status: 'ACTIVE', version: 0 };
const levels = [0, 1, 2].map((depth) => ({
  id: `t${depth}`,
  depth,
  key: ['subject', 'chapter', 'subtopic'][depth],
  name: ['Subject', 'Chapter', 'Subtopic'][depth],
  pluralName: 'x',
  holdsDisplaySettings: depth === 1,
  holdsSections: depth === 2,
}));
const node = (id: string, parentId: string | null, depth: number, title: string) => ({
  id,
  parentId,
  typeId: `t${depth}`,
  depth,
  title,
  slug: title.toLowerCase(),
  description: null,
  position: 0,
  externalId: depth === 2 ? 'C01-S01' : null,
  state: 'DRAFT',
  freeOverride: null,
  version: 0,
});
const topicInfo = {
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
  allowedBlocks: ['heading', 'paragraph'],
};
const body = (text: string) => ({ type: 'doc', content: [{ type: 'paragraph', content: [{ type: 'text', text }] }] });
const version = (number: number, status: string, text: string, extra: Record<string, unknown> = {}) => ({
  id: `v${number}`,
  number,
  status,
  body: body(text),
  sourceType: 'MANUAL',
  validationStatus: 'PASSED',
  validationReport: [],
  editVersion: 4,
  baseVersionNumber: null,
  mediaKeys: [],
  words: 2,
  generationRequestIds: [],
  promptRefs: [],
  modelRefs: [],
  knowledgeIds: [],
  packageVersion: null,
  costUsd: 0,
  updatedBy: 'admin-1',
  updatedAt: '2026-12-06T03:00:00Z',
  createdAt: '2026-12-06T03:00:00Z',
  ...extra,
});
const header = (v: ReturnType<typeof version>) => {
  const { body: _b, ...h } = v;
  void _b;
  return h;
};
const event = (n: number, action: string, note: string | null = null) => ({
  id: `e-${n}-${action}`,
  versionNumber: n,
  action,
  fromStatus: null,
  toStatus: null,
  note,
  actorId: 'rev-1',
  createdAt: '2026-12-06T04:00:00Z',
});
const conflict = (code: string, detail: string, extra: Record<string, unknown> = {}) =>
  jsonResponse({ type: 'about:blank', title: 'Conflict', status: 409, code, detail, ...extra }, 409);

function studioRoutes(document: () => unknown, extra: Record<string, Parameters<typeof mockApi>[0][string]> = {}) {
  return {
    ...signedIn(admin),
    'GET /api/admin/catalog/categories': () => jsonResponse([cambridge]),
    'GET /api/admin/lessons/categories/c-cam/tree': () =>
      jsonResponse({
        categoryId: 'c-cam',
        levels,
        nodes: [node('n-bio', null, 0, 'Biology'), node('n-c01', 'n-bio', 1, 'Cells'), node('n-s01', 'n-c01', 2, 'Microscopes')],
      }),
    'GET /api/admin/lessons/nodes/n-s01/topics': () =>
      jsonResponse({ nodeId: 'n-s01', categoryId: 'c-cam', title: 'Microscopes', sections: [] }),
    'GET /api/admin/lessons/nodes/n-s01/documents': () => jsonResponse([]),
    'GET /api/admin/ai/packages': () => jsonResponse([]),
    'POST /api/admin/ai/lesson-generations/plan': () => jsonResponse({ items: [], reuse: [], blockedReason: 'No prompts.' }),
    'GET /api/admin/ai/lesson-generations': () => jsonResponse([]),
    'GET /api/admin/lessons/topics/tp-core/document': () => jsonResponse({ topic: topicInfo, document: document(), media: {} }),
    ...extra,
  };
}

const studio = '/admin/learning/c-cam/studio?node=n-s01&topic=tp-core';

describe('Content Studio → review and publishing', () => {
  it('sends a saved draft for review with its edit version, then shows it as in review', async () => {
    const v1 = version(1, 'DRAFT', 'Microscopes magnify.');
    let doc: Record<string, unknown> = {
      id: 'd1',
      draft: v1,
      pending: null,
      published: null,
      versions: [header(v1)],
      events: [],
    };
    let ifMatch: string | null = null;
    mockApi(
      studioRoutes(() => doc, {
        'POST /api/admin/lessons/documents/d1/submit': ({ init }) => {
          ifMatch = new Headers(init?.headers).get('If-Match');
          const sent = version(1, 'IN_REVIEW', 'Microscopes magnify.');
          doc = { ...doc, draft: null, pending: sent, versions: [header(sent)], events: [event(1, 'SUBMITTED')] };
          return jsonResponse({ topic: topicInfo, document: doc, media: {} });
        },
      }),
    );
    renderRoute(studio);
    await userEvent.click(await screen.findByRole('button', { name: 'Send for review' }));
    expect(await screen.findByText('Version 1 is in review')).toBeInTheDocument();
    expect(ifMatch).toBe('"4"');
    expect(screen.getByRole('link', { name: 'Open it in review' })).toHaveAttribute('href', '/review/lessons/d1/1');
    expect(screen.queryByRole('button', { name: 'Send for review' })).toBeNull();
  });

  it('shows the reviewer’s note on a draft that came back, and the checks that stop a submit', async () => {
    const v1 = version(1, 'DRAFT', 'Microscopes magnify.');
    const doc = {
      id: 'd1',
      draft: v1,
      pending: null,
      published: null,
      versions: [header(v1)],
      events: [event(1, 'SENT_BACK', 'Explain magnification.'), event(1, 'SUBMITTED')],
    };
    mockApi(
      studioRoutes(() => doc, {
        'POST /api/admin/lessons/documents/d1/submit': () =>
          jsonResponse(
            {
              type: 'about:blank',
              title: 'Validation failed',
              status: 400,
              code: 'VALIDATION_FAILED',
              detail: 'This draft has 2 problems; fix them before sending it for review.',
              checks: [
                { level: 'ERROR', code: 'BODY_INVALID', message: 'An image isn’t in this category’s media.', path: '' },
                { level: 'ERROR', code: 'BODY_INVALID', message: 'This section doesn’t use tables.', path: '' },
              ],
            },
            400,
          ),
      }),
    );
    renderRoute(studio);
    expect(await screen.findByText('A reviewer sent this back for changes')).toBeInTheDocument();
    expect(screen.getByText('Explain magnification.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Send for review' }));
    const alert = await screen.findByText('It wasn’t sent for review');
    expect(alert.closest('[role="alert"]') ?? alert.parentElement).toHaveTextContent('This section doesn’t use tables.');
  });

  it('publishes an approved version, listing the files that stop it first', async () => {
    const pub = version(1, 'PUBLISHED', 'Old text.');
    const approved = version(2, 'APPROVED', 'New text.');
    let doc: Record<string, unknown> = {
      id: 'd1',
      draft: null,
      pending: approved,
      published: header(pub),
      versions: [header(approved), header(pub)],
      events: [],
    };
    let attempts = 0;
    mockApi(
      studioRoutes(() => doc, {
        'GET /api/admin/lessons/documents/d1/versions/1': () => jsonResponse({ version: pub, media: {} }),
        'POST /api/admin/lessons/documents/d1/versions/2/publish': () => {
          attempts++;
          if (attempts === 1) {
            return conflict('PUBLISH_BLOCKED', '2 files this lesson uses aren’t ready; record them in Media, then publish.', {
              mediaProblems: [
                { key: 'a.png', name: 'cells.png', reason: 'has unknown rights' },
                { key: 'b.pdf', name: 'sheet.pdf', reason: 'hasn’t been checked' },
              ],
            });
          }
          const now = version(2, 'PUBLISHED', 'New text.');
          const old = version(1, 'SUPERSEDED', 'Old text.');
          doc = { ...doc, pending: null, published: header(now), versions: [header(now), header(old)] };
          return jsonResponse({ topic: topicInfo, document: doc, media: {} });
        },
      }),
    );
    renderRoute(studio);
    expect(await screen.findByText('Version 2 is approved')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Publish' }));
    const dialog = await screen.findByRole('dialog', { name: 'Publish version 2?' });
    expect(dialog).toHaveTextContent('instead of version 1');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Publish' }));
    expect(await within(dialog).findByText('“cells.png” has unknown rights')).toBeInTheDocument();
    expect(within(dialog).getByText('“sheet.pdf” hasn’t been checked')).toBeInTheDocument();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Publish' }));
    expect(await screen.findByText('Version 2 is published')).toBeInTheDocument();
    // the replaced version can be put back
    expect(screen.getByRole('button', { name: 'Put version 1 back in front of students' })).toBeInTheDocument();
  });

  it('unpublishes with a reason, and puts an earlier version back', async () => {
    const pub = version(2, 'PUBLISHED', 'Current.');
    const old = version(1, 'SUPERSEDED', 'Older.');
    let doc: Record<string, unknown> = {
      id: 'd1',
      draft: null,
      pending: null,
      published: header(pub),
      versions: [header(pub), header(old)],
      events: [],
    };
    const calls: { path: string; body: unknown }[] = [];
    mockApi(
      studioRoutes(() => doc, {
        'GET /api/admin/lessons/documents/d1/versions/2': () => jsonResponse({ version: pub, media: {} }),
        'GET /api/admin/lessons/documents/d1/versions/1': () => jsonResponse({ version: old, media: {} }),
        'POST /api/admin/lessons/documents/d1/versions/1/rollback': ({ body: b }) => {
          calls.push({ path: 'rollback', body: b });
          const back = version(1, 'PUBLISHED', 'Older.');
          doc = { ...doc, published: header(back), versions: [header(version(2, 'SUPERSEDED', 'Current.')), header(back)] };
          return jsonResponse({ topic: topicInfo, document: doc, media: {} });
        },
        'POST /api/admin/lessons/documents/d1/unpublish': ({ body: b }) => {
          calls.push({ path: 'unpublish', body: b });
          doc = {
            ...doc,
            published: null,
            versions: [header(version(2, 'SUPERSEDED', 'x')), header(version(1, 'ARCHIVED', 'x'))],
          };
          return jsonResponse({ topic: topicInfo, document: doc, media: {} });
        },
      }),
    );
    renderRoute(studio);
    await userEvent.click(await screen.findByRole('button', { name: 'Put version 1 back in front of students' }));
    const back = await screen.findByRole('dialog', { name: 'Put version 1 back?' });
    expect(back).toHaveTextContent('instead of version 2');
    await userEvent.click(within(back).getByRole('button', { name: 'Put back' }));
    expect(await screen.findByText('Version 1 is published')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Unpublish' }));
    const dialog = await screen.findByRole('dialog', { name: 'Unpublish version 1?' });
    const confirm = within(dialog).getByRole('button', { name: 'Unpublish' });
    expect(confirm).toBeDisabled(); // a reason is required
    await userEvent.type(within(dialog).getByLabelText('Why'), 'Being rewritten.');
    await userEvent.click(confirm);
    expect(await screen.findByText('No lesson yet')).toBeInTheDocument();
    expect(calls).toEqual([
      { path: 'rollback', body: {} },
      { path: 'unpublish', body: { note: 'Being rewritten.' } },
    ]);
  });
});

describe('Review lessons', () => {
  const view = (status: string) => ({
    topic: topicInfo,
    documentId: 'd1',
    version: version(2, status, 'Light microscopes magnify up to 1500 times.', {
      sourceType: 'MIXED',
      promptRefs: [
        {
          requestId: 'r1',
          promptId: 'p1',
          promptVersion: 3,
          promptName: 'Core explanation',
          editorialNote: 'No figure for the drawing task.',
        },
      ],
      knowledgeIds: ['C01-S01-K001'],
    }),
    published: version(1, 'PUBLISHED', 'Light microscopes magnify.'),
    media: {},
    events: [event(2, 'SUBMITTED')],
  });

  it('lists lessons waiting for review', async () => {
    mockApi({
      ...signedIn(reviewer),
      'GET /api/review/lessons/queue': ({ url }) =>
        jsonResponse({
          total: 1,
          items: [
            {
              documentId: 'd1',
              versionId: 'v2',
              number: 2,
              status: url.searchParams.get('status'),
              sourceType: 'AI',
              validationStatus: 'WARNINGS',
              topicId: 'tp-core',
              topicTitle: 'Core Explanation',
              nodeId: 'n-s01',
              nodeTitle: 'Microscopes',
              nodeExternalId: 'C01-S01',
              sectionName: 'Learn',
              categoryId: 'c-cam',
              publishedNumber: 1,
              submittedAt: '2026-12-06T04:00:00Z',
              submittedBy: 'admin-1',
            },
          ],
        }),
    });
    renderRoute('/review/lessons');
    const link = await screen.findByRole('link', { name: 'Core Explanation' });
    expect(link).toHaveAttribute('href', '/review/lessons/d1/2');
    const row = link.closest('li') as HTMLElement;
    expect(row).toHaveTextContent('Written by AI');
    expect(row).toHaveTextContent('Has warnings');
    expect(row).toHaveTextContent('replaces version 1');
  });

  it('shows the lesson and its changes, and sends it back with a required note', async () => {
    const posted: unknown[] = [];
    let current: unknown = view('IN_REVIEW');
    mockApi({
      ...signedIn(reviewer),
      'GET /api/review/lessons/documents/d1/versions/2': () => jsonResponse(current),
      'POST /api/review/lessons/documents/d1/versions/2/send-back': ({ body: b }) => {
        posted.push(b);
        current = { ...view('DRAFT'), events: [event(2, 'SENT_BACK', 'Cite the source.'), event(2, 'SUBMITTED')] };
        return jsonResponse(current);
      },
    });
    renderRoute('/review/lessons/d1/2');
    expect(await screen.findByRole('heading', { level: 1, name: 'Core Explanation' })).toBeInTheDocument();
    expect(screen.getByText(/AI prompts: Core explanation \(version 3\)/)).toBeInTheDocument();
    expect(screen.getByText('C01-S01-K001')).toBeInTheDocument();
    expect(screen.getByText('AI’s note to the reviewer (Core explanation)')).toBeInTheDocument();
    expect(screen.getByText('No figure for the drawing task.')).toBeInTheDocument();
    // a reviewer can't publish
    expect(screen.queryByRole('button', { name: 'Publish' })).toBeNull();

    await userEvent.click(screen.getByRole('tab', { name: 'Changes from version 1 (2)' }));
    const changes = screen.getByRole('list', { name: 'Changes' });
    expect(within(changes).getByText('Removed:', { exact: false }).parentElement).toHaveTextContent('Light microscopes magnify.');
    expect(within(changes).getByText('Added:', { exact: false }).parentElement).toHaveTextContent(
      'Light microscopes magnify up to 1500 times.',
    );

    await userEvent.click(screen.getByRole('button', { name: 'Send back' }));
    const dialog = await screen.findByRole('dialog', { name: 'Send it back for changes?' });
    const send = within(dialog).getByRole('button', { name: 'Send back' });
    expect(send).toBeDisabled();
    await userEvent.type(within(dialog).getByLabelText('What should change'), 'Cite the source.');
    await userEvent.click(send);
    await waitFor(() => expect(posted).toEqual([{ note: 'Cite the source.' }]));
    expect(await screen.findByText(/Cite the source\./)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Approve' })).toBeNull();
  });
});

describe('lessonDiff', () => {
  it('compares lessons block by block', () => {
    const before = lessonLines({
      type: 'doc',
      content: [
        { type: 'heading', attrs: { level: 2 }, content: [{ type: 'text', text: 'Lenses' }] },
        { type: 'paragraph', content: [{ type: 'text', text: 'One.' }] },
        { type: 'equation', attrs: { latex: 'M = I/A' } },
      ],
    });
    const after = lessonLines({
      type: 'doc',
      content: [
        { type: 'heading', attrs: { level: 2 }, content: [{ type: 'text', text: 'Lenses' }] },
        { type: 'paragraph', content: [{ type: 'text', text: 'Two.' }] },
        { type: 'equation', attrs: { latex: 'M = I/A' } },
        {
          type: 'bulletList',
          content: [{ type: 'listItem', content: [{ type: 'paragraph', content: [{ type: 'text', text: 'Point' }] }] }],
        },
      ],
    });
    expect(diffLines(before, after)).toEqual([
      { kind: 'same', text: 'Heading: Lenses' },
      { kind: 'removed', text: 'One.' },
      { kind: 'added', text: 'Two.' },
      { kind: 'same', text: 'Equation: M = I/A' },
      { kind: 'added', text: '• Point' },
    ]);
  });
});
