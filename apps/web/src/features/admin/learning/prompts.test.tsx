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
const settings = {
  categoryId: 'c-cam',
  enabled: true,
  freeChapterCount: 1,
  defaultDisplayMode: 'SCROLL',
  defaultAccordionSingleOpen: false,
  version: 0,
  levels: 3,
  nodes: 3,
  publishedNodes: 0,
};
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
  slug: title.toLowerCase().replace(/\s+/g, '-'),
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
  node('n-s02', 'n-c01', 2, 'Organelles', 'C01-S02'),
];
const section = (id: string, key: string, name: string, position: number) => ({
  id,
  key,
  name,
  description: null,
  iconKey: 'book-open',
  position,
  enabled: true,
  studentVisible: true,
  contentTypes: ['heading', 'paragraph'],
  topics: 0,
  version: 0,
});
const sections = [section('s-learn', 'learn', 'Learn', 0), section('s-mem', 'memory-booster', 'Memory Booster', 1)];
const variables = [
  { name: 'subtopic_id', description: 'Canonical id' },
  { name: 'brief', description: 'The page brief' },
  { name: 'evidence', description: 'Approved knowledge' },
];

const summary = (id: string, extra: Record<string, unknown> = {}) => ({
  id,
  sectionKey: 'learn',
  key: 'learn-page',
  name: 'Learn page',
  description: null,
  scopeLevel: 'CATEGORY',
  categoryId: 'c-cam',
  scopeRef: null,
  enabled: true,
  status: 'ACTIVE',
  source: 'PACKAGE',
  sourcePackageCode: 'cambridge-biology-9700',
  currentVersionId: 'v2',
  currentVersion: 2,
  versions: 2,
  briefs: 1,
  copiedFromId: null,
  ready: true,
  version: 0,
  updatedAt: '2026-12-05T10:00:00Z',
  ...extra,
});
const version = (id: string, number: number, extra: Record<string, unknown> = {}) => ({
  id,
  number,
  systemInstruction: 'You write Cambridge lessons.',
  userTemplate: 'Write {{subtopic_id}}. {{brief}}',
  variables: ['subtopic_id', 'brief'],
  outputFormat: 'LESSON_BLOCKS',
  outputSchema: null,
  modelId: null,
  temperature: null,
  maxOutputTokens: null,
  maxOutputChars: null,
  knowledgeScope: 'TARGET_SUBTOPIC',
  qualificationFilter: null,
  note: null,
  createdBy: 'admin-1',
  createdAt: '2026-12-05T10:00:00Z',
  ...extra,
});
const detail = (p = summary('p-learn'), current = version('v2', 2)) => ({
  prompt: p,
  current,
  versions: [
    {
      id: 'v2',
      number: 2,
      note: 'Tighter wording',
      createdBy: 'admin-1',
      createdAt: '2026-12-05T10:00:00Z',
      current: current.id === 'v2',
    },
    { id: 'v1', number: 1, note: null, createdBy: 'admin-1', createdAt: '2026-12-04T10:00:00Z', current: current.id === 'v1' },
  ],
});

function routes(extra: Record<string, Parameters<typeof mockApi>[0][string]> = {}) {
  return {
    ...signedIn(admin),
    'GET /api/admin/catalog/categories': () => jsonResponse([cambridge]),
    'GET /api/admin/lessons/categories/c-cam/settings': () => jsonResponse(settings),
    'GET /api/admin/lessons/categories/c-cam/levels': () =>
      jsonResponse({ categoryId: 'c-cam', levels, chapterLevel: 'chapter', inUse: true }),
    'GET /api/admin/lessons/categories/c-cam/tree': () => jsonResponse({ categoryId: 'c-cam', levels, nodes }),
    'GET /api/admin/lessons/categories/c-cam/sections': () =>
      jsonResponse({ categoryId: 'c-cam', sections, missingDefaults: [], blockTypes: [], icons: [] }),
    'GET /api/admin/ai/packages': () => jsonResponse([]),
    'GET /api/admin/ai/prompt-variables': () => jsonResponse(variables),
    ...extra,
  };
}

describe('Admin → Learning → prompts', () => {
  it('lists a section’s prompts, shows which applies and creates a prompt', async () => {
    let created: unknown;
    const resolveQueries: string[] = [];
    mockApi(
      routes({
        'GET /api/admin/ai/prompts': ({ url }) =>
          jsonResponse(
            url.searchParams.get('sectionKey') === 'learn'
              ? [
                  summary('p-learn'),
                  summary('p-s02', {
                    name: 'Learn page for organelles',
                    scopeLevel: 'SUBTOPIC',
                    scopeRef: 'n-s02',
                    enabled: false,
                    source: 'ADMIN',
                    sourcePackageCode: null,
                    ready: false,
                    briefs: 0,
                  }),
                ]
              : [],
          ),
        'GET /api/admin/ai/prompts/resolve': ({ url }) => {
          resolveQueries.push(url.search);
          return jsonResponse({
            categoryId: 'c-cam',
            sectionKey: 'learn',
            nodeId: url.searchParams.get('nodeId'),
            qualification: null,
            prompts: [
              {
                key: 'learn-page',
                chosen: summary('p-learn'),
                overridden:
                  url.searchParams.get('nodeId') === 'n-s02'
                    ? [summary('p-s02', { scopeLevel: 'SUBTOPIC', scopeRef: 'n-s02', enabled: false })]
                    : [],
              },
            ],
          });
        },
        'POST /api/admin/ai/prompts': ({ body }) => {
          created = body;
          return jsonResponse(
            detail(
              summary('p-new', {
                key: 'learn-ch',
                name: 'Chapter Learn',
                scopeLevel: 'CHAPTER',
                scopeRef: 'n-c01',
                source: 'ADMIN',
              }),
              version('v9', 1),
            ),
            201,
          );
        },
        'GET /api/admin/ai/prompts/p-new': () =>
          jsonResponse(
            detail(summary('p-new', { name: 'Chapter Learn', scopeLevel: 'CHAPTER', scopeRef: 'n-c01' }), version('v2', 2)),
          ),
        'GET /api/admin/ai/prompts/p-new/briefs': () => jsonResponse([]),
      }),
    );
    renderRoute('/admin/learning/c-cam/prompts?section=learn');

    const list = await screen.findByRole('list', { name: 'Prompts with key learn-page' });
    const items = within(list).getAllByRole('listitem');
    expect(items[0]).toHaveTextContent('Learn page');
    expect(items[0]).toHaveTextContent('From cambridge-biology-9700');
    expect(items[1]).toHaveTextContent('Subtopic: Organelles');
    expect(items[1]).toHaveTextContent('Off');
    expect(items[1]).toHaveTextContent('Needs a system instruction');

    const applies = await screen.findByRole('list', { name: 'Prompts that apply' });
    expect(applies).toHaveTextContent('learn-page: Learn page (This category)');
    await userEvent.selectOptions(screen.getByLabelText('For'), 'n-s02');
    expect(await screen.findByText(/Instead of: Subtopic: Organelles \(off\)/)).toBeInTheDocument();
    expect(resolveQueries.at(-1)).toContain('nodeId=n-s02');

    await userEvent.click(screen.getByRole('button', { name: 'New prompt' }));
    const dialog = await screen.findByRole('dialog', { name: 'New Learn prompt' });
    await userEvent.type(within(dialog).getByLabelText('Name'), 'Chapter Learn');
    await userEvent.type(within(dialog).getByLabelText('Key'), 'Learn Ch');
    await userEvent.selectOptions(within(dialog).getByLabelText('Applies to'), 'CHAPTER');
    await userEvent.type(within(dialog).getByLabelText(/User template/), 'Use {{{{secret}}');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Create' }));
    expect(await within(dialog).findByText('Use lower-case letters, digits and hyphens.')).toBeInTheDocument();
    expect(within(dialog).getByText('Choose the chapter.')).toBeInTheDocument();
    expect(within(dialog).getByText(/Not on the list: \{\{secret\}\}/)).toBeInTheDocument();
    expect(created).toBeUndefined();

    await userEvent.clear(within(dialog).getByLabelText('Key'));
    await userEvent.type(within(dialog).getByLabelText('Key'), 'learn-ch');
    await userEvent.selectOptions(within(dialog).getByLabelText('Which chapter'), 'n-c01');
    await userEvent.clear(within(dialog).getByLabelText(/User template/));
    await userEvent.type(within(dialog).getByLabelText(/User template/), 'Teach {{{{subtopic_id}}');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Create' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Chapter Learn' })).toBeInTheDocument();
    expect(created).toMatchObject({
      sectionKey: 'learn',
      key: 'learn-ch',
      name: 'Chapter Learn',
      scopeLevel: 'CHAPTER',
      categoryId: 'c-cam',
      scopeRef: 'n-c01',
      // no system instruction, so it's saved off
      enabled: false,
      version: { systemInstruction: null, userTemplate: 'Teach {{subtopic_id}}', knowledgeScope: 'TARGET_SUBTOPIC' },
    });
  });

  it('saves settings and versions, goes back a version, edits briefs, previews and customises', async () => {
    const calls: { path: string; body: unknown }[] = [];
    let current = detail();
    let briefs = [{ nodeExternalId: 'C01-S01', text: 'Explain magnification.', updatedAt: '2026-12-05T10:00:00Z' }];
    mockApi(
      routes({
        'GET /api/admin/ai/prompts/p-learn': () => jsonResponse(current),
        'GET /api/admin/ai/prompts/p-learn/versions/v1': () => jsonResponse(version('v1', 1, { userTemplate: 'Old template' })),
        'GET /api/admin/ai/prompts/p-learn/briefs': () => jsonResponse(briefs),
        'PUT /api/admin/ai/prompts/p-learn': ({ body }) => {
          calls.push({ path: 'update', body });
          current = detail(summary('p-learn', { name: 'Learn lesson', version: 1 }));
          return jsonResponse(current);
        },
        'POST /api/admin/ai/prompts/p-learn/rollback': ({ body }) => {
          calls.push({ path: 'rollback', body });
          current = detail(summary('p-learn', { currentVersion: 1, currentVersionId: 'v1' }), version('v1', 1));
          return jsonResponse(current);
        },
        'POST /api/admin/ai/prompts/p-learn/versions': ({ body }) => {
          calls.push({ path: 'version', body });
          return jsonResponse(detail(summary('p-learn', { currentVersion: 3 })));
        },
        'PUT /api/admin/ai/prompts/p-learn/briefs/C01-S02': ({ body }) => {
          calls.push({ path: 'brief', body });
          briefs = [...briefs, { nodeExternalId: 'C01-S02', text: 'Name the organelles.', updatedAt: '2026-12-06T10:00:00Z' }];
          return jsonResponse(briefs[1]);
        },
        'POST /api/admin/ai/prompts/p-learn/preview': ({ body }) => {
          calls.push({ path: 'preview', body });
          return jsonResponse({
            promptId: 'p-learn',
            versionNumber: 2,
            system: 'You write Cambridge lessons.',
            user: 'Write C01-S01. Explain magnification.',
            values: { subtopic_id: 'C01-S01' },
            filledAtGeneration: ['evidence'],
          });
        },
        'POST /api/admin/ai/prompts/p-learn/copy': ({ body }) => {
          calls.push({ path: 'copy', body });
          return jsonResponse(detail(summary('p-copy', { name: 'Learn page', scopeLevel: 'CHAPTER', scopeRef: 'n-c01' })), 201);
        },
        'GET /api/admin/ai/prompts/p-copy': () =>
          jsonResponse(detail(summary('p-copy', { name: 'Learn page (chapter)', scopeLevel: 'CHAPTER', scopeRef: 'n-c01' }))),
        'GET /api/admin/ai/prompts/p-copy/briefs': () => jsonResponse([]),
      }),
    );
    renderRoute('/admin/learning/c-cam/prompts/p-learn');
    expect(await screen.findByRole('heading', { level: 1, name: 'Learn page' })).toBeInTheDocument();

    // settings
    await userEvent.clear(screen.getByLabelText('Name'));
    await userEvent.type(screen.getByLabelText('Name'), 'Learn lesson');
    await userEvent.click(screen.getByRole('button', { name: 'Save settings' }));
    expect(await screen.findByText('Saved.')).toBeInTheDocument();
    expect(calls.find((c) => c.path === 'update')?.body).toEqual({
      name: 'Learn lesson',
      description: null,
      enabled: true,
      version: 0,
    });

    // an old version, then going back to it
    const versions = screen.getByRole('list', { name: 'Versions' });
    await userEvent.click(within(versions).getByRole('button', { name: 'Show version 1' }));
    expect(await within(versions).findByText('Old template')).toBeInTheDocument();
    await userEvent.click(within(versions).getByRole('button', { name: 'Use version 1' }));
    expect(await screen.findByText('Version 1 is now current.')).toBeInTheDocument();
    expect(calls.find((c) => c.path === 'rollback')?.body).toEqual({ versionId: 'v1' });

    // a new version starts from the current one
    await userEvent.type(screen.getByLabelText('What changed (optional)'), 'Shorter');
    await userEvent.click(screen.getByRole('button', { name: /Save as version/ }));
    expect(await screen.findByText('Version 3 saved and now current.')).toBeInTheDocument();
    expect(calls.find((c) => c.path === 'version')?.body).toMatchObject({
      systemInstruction: 'You write Cambridge lessons.',
      userTemplate: 'Write {{subtopic_id}}. {{brief}}',
      note: 'Shorter',
    });

    // briefs
    const briefList = await screen.findByRole('list', { name: 'Briefs' });
    expect(briefList).toHaveTextContent('C01-S01');
    await userEvent.click(screen.getByRole('button', { name: 'Add a brief' }));
    const briefDialog = await screen.findByRole('dialog', { name: 'Add a brief' });
    await userEvent.type(within(briefDialog).getByLabelText(/Subtopic id/), 'C01-S02');
    await userEvent.type(within(briefDialog).getByLabelText('Brief'), 'Name the organelles.');
    await userEvent.click(within(briefDialog).getByRole('button', { name: 'Save brief' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(calls.find((c) => c.path === 'brief')?.body).toEqual({ text: 'Name the organelles.' });
    expect(await within(screen.getByRole('list', { name: 'Briefs' })).findByText('C01-S02')).toBeInTheDocument();

    // preview
    await userEvent.selectOptions(screen.getByLabelText('Subtopic'), 'n-s01');
    await userEvent.click(screen.getByRole('button', { name: 'Show preview' }));
    expect(await screen.findByText('Write C01-S01. Explain magnification.')).toBeInTheDocument();
    expect(calls.find((c) => c.path === 'preview')?.body).toEqual({
      versionId: null,
      categoryId: 'c-cam',
      nodeId: 'n-s01',
      qualification: null,
    });

    // customise for one chapter
    await userEvent.click(screen.getByRole('button', { name: 'Customise for…' }));
    const copy = await screen.findByRole('dialog', { name: 'Customise “Learn page”' });
    expect(within(copy).queryByRole('option', { name: 'Every category' })).not.toBeInTheDocument();
    expect(within(copy).queryByRole('option', { name: 'This category' })).not.toBeInTheDocument();
    await userEvent.selectOptions(within(copy).getByLabelText('Applies to'), 'CHAPTER');
    await userEvent.selectOptions(within(copy).getByLabelText('Which chapter'), 'n-c01');
    await userEvent.click(within(copy).getByRole('button', { name: 'Make a copy' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Learn page (chapter)' })).toBeInTheDocument();
    expect(calls.find((c) => c.path === 'copy')?.body).toEqual({ scopeLevel: 'CHAPTER', categoryId: 'c-cam', scopeRef: 'n-c01' });
  });

  it('can’t turn on a prompt without a system instruction, and deletes one', async () => {
    let deleted = false;
    mockApi(
      routes({
        'GET /api/admin/ai/prompts/p-mem': () =>
          jsonResponse(
            detail(
              summary('p-mem', {
                sectionKey: 'memory-booster',
                key: 'memory-booster-page',
                name: 'Memory Booster C01-S01',
                scopeLevel: 'SUBTOPIC',
                scopeRef: 'n-s01',
                enabled: false,
                ready: false,
              }),
              version('v2', 2, { systemInstruction: null }),
            ),
          ),
        'GET /api/admin/ai/prompts/p-mem/briefs': () => jsonResponse([]),
        'DELETE /api/admin/ai/prompts/p-mem': () => {
          deleted = true;
          return new Response(null, { status: 204 });
        },
        'GET /api/admin/ai/prompts': () => jsonResponse([]),
        'GET /api/admin/ai/prompts/resolve': () =>
          jsonResponse({ categoryId: 'c-cam', sectionKey: 'memory-booster', nodeId: null, qualification: null, prompts: [] }),
      }),
    );
    renderRoute('/admin/learning/c-cam/prompts/p-mem');
    expect(await screen.findByText('This prompt needs a system instruction')).toBeInTheDocument();
    expect(screen.getByLabelText('On')).toBeDisabled();
    // a subtopic prompt is already the narrowest
    expect(screen.queryByRole('button', { name: 'Customise for…' })).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Delete' }));
    const dialog = await screen.findByRole('dialog', { name: 'Delete “Memory Booster C01-S01”?' });
    await userEvent.click(within(dialog).getByRole('button', { name: 'Delete' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Prompts' })).toBeInTheDocument();
    expect(deleted).toBe(true);
    expect(await screen.findByRole('button', { name: 'Memory Booster' })).toHaveAttribute('aria-current', 'page');
  });

  it('imports the package’s prompts and links to them from the category', async () => {
    let imported = 0;
    mockApi(
      routes({
        'GET /api/admin/ai/packages': () =>
          jsonResponse([
            {
              id: 'p2',
              categoryId: 'c-cam',
              code: 'cambridge-biology-9700',
              name: 'Cambridge Biology 9700',
              version: '1.1',
              status: 'ACTIVE',
              chapters: 19,
              subtopics: 67,
              knowledgeUnits: 391,
              importedBy: 'admin-1',
              importedAt: '2026-12-05T10:00:00Z',
              activatedAt: '2026-12-05T10:00:00Z',
            },
          ]),
        'POST /api/admin/ai/packages/p2/prompts': () => {
          imported++;
          return jsonResponse({
            packageCode: 'cambridge-biology-9700',
            packageVersion: '1.1',
            created: 28,
            updated: 0,
            unchanged: 0,
            briefsCreated: 67,
            briefsUpdated: 0,
            briefsUnchanged: 0,
            skipped: ['C19-S03-P02.md: C19-S03 isn’t in the tree'],
          });
        },
      }),
    );
    renderRoute('/admin/learning/c-cam');
    expect(await screen.findByRole('link', { name: 'Prompts' })).toHaveAttribute('href', '/admin/learning/c-cam/prompts');
    expect(await screen.findByRole('link', { name: 'Prompts of Memory Booster' })).toHaveAttribute(
      'href',
      '/admin/learning/c-cam/prompts?section=memory-booster',
    );
    await userEvent.click(await screen.findByRole('button', { name: 'Import prompts' }));
    expect(await screen.findByText(/28 new, 0 updated, 0 unchanged; briefs: 67 new/)).toBeInTheDocument();
    expect(screen.getByText('C19-S03-P02.md: C19-S03 isn’t in the tree')).toBeInTheDocument();
    expect(imported).toBe(1);
  });
});
