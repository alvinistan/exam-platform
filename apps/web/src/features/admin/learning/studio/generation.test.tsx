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

const plan = (extra: Record<string, unknown> = {}) => ({
  topicId: 'tp-core',
  topicTitle: 'Core Explanation',
  sectionKey: 'learn',
  items: [
    {
      promptId: 'p1',
      promptName: 'Learn page',
      promptKey: 'learn-page',
      versionId: 'pv1',
      versionNumber: 2,
      outputFormat: 'LESSON_BLOCKS',
      knowledgeScope: 'TARGET_SUBTOPIC',
      qualification: 'AS',
      packageLabel: 'cambridge-biology-9700 1.1',
      evidence: [
        { id: 'C01-S01-K001', title: 'Prepare a temporary mount', level: 'AS' },
        { id: 'C01-S01-K002', title: 'Bring the specimen into view', level: 'AS' },
      ],
      evidenceChars: 900,
      tokensIn: 800,
      tokensOut: 4000,
      blockedReason: null,
    },
  ],
  model: 'Gemini free',
  free: true,
  costUsd: 0,
  monthLeftUsd: 0,
  dayLeftUsd: 0,
  blockedReason: null,
  reuse: [],
  ...extra,
});
const request = (id: string, status: string, extra: Record<string, unknown> = {}) => ({
  id,
  batchId: 'b1',
  sectionTopicId: 'tp-core',
  promptId: 'p1',
  promptVersionNumber: 2,
  promptName: 'Learn page',
  promptKey: 'learn-page',
  outputFormat: 'LESSON_BLOCKS',
  knowledgeScope: 'TARGET_SUBTOPIC',
  qualification: 'AS',
  packageCode: 'cambridge-biology-9700',
  packageVersion: '1.1',
  retrievedIds: ['C01-S01-K001'],
  status,
  output:
    status === 'SUCCEEDED'
      ? {
          doc: {
            type: 'doc',
            content: [{ type: 'paragraph', content: [{ type: 'text', text: 'Lower the coverslip at an angle.' }] }],
          },
          citations: ['C01-S01-K001'],
          objectives: ['1.1.1'],
        }
      : status === 'FAILED_VALIDATION'
        ? { raw: '{"blocks": []}' }
        : null,
  validation:
    status === 'FAILED_VALIDATION'
      ? [{ level: 'ERROR', code: 'UNKNOWN_CITATION', message: 'It cites C09-S01-K001, which wasn’t in the evidence.' }]
      : [],
  tokensIn: 1500,
  tokensOut: 600,
  costUsd: 0,
  provider: 'GEMINI',
  model: 'gemini-test',
  error: null,
  createdAt: '2026-12-06T05:00:00Z',
  finishedAt: '2026-12-06T05:00:05Z',
  ...extra,
});

describe('Admin → Content Studio → Write with AI', () => {
  it('generates from the plan, inserts the output and records it on the next save', async () => {
    let started: unknown;
    let list: unknown[] = [];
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
        'POST /api/admin/ai/lesson-generations/plan': () => jsonResponse(plan()),
        'GET /api/admin/ai/lesson-generations': () => jsonResponse(list),
        'POST /api/admin/ai/lesson-generations': ({ body }) => {
          started = body;
          list = [request('g1', 'SUCCEEDED')];
          return jsonResponse({ batchId: 'b1', requests: [request('g1', 'QUEUED')] }, 202);
        },
        'PUT /api/admin/lessons/documents/d1/draft': ({ body }) => {
          saves.push(body);
          return jsonResponse(draft({ editVersion: 5 }));
        },
      }),
    );
    renderRoute('/admin/learning/c-cam/studio?node=n-s01&topic=tp-core');
    const user = userEvent.setup();
    const side = await screen.findByRole('complementary', { name: 'Lesson details' });
    expect(await within(side).findByText('Learn page')).toBeInTheDocument();
    expect(within(side).getByText(/2 approved records from cambridge-biology-9700 1.1, AS only/)).toBeInTheDocument();
    expect(within(side).getByText('Gemini free: free')).toBeInTheDocument();

    await user.selectOptions(within(side).getByLabelText('Qualification'), 'AS');
    await user.click(within(side).getByRole('button', { name: 'Generate' }));
    await waitFor(() => expect(started).toEqual({ topicId: 'tp-core', qualification: 'AS', confirmReuse: false }));
    const output = await within(side).findByRole('region', { name: 'AI output' });
    expect(await within(output).findByText('Lower the coverslip at an angle.')).toBeInTheDocument();
    expect(within(output).getByText(/Cites C01-S01-K001/)).toBeInTheDocument();

    await user.click(within(output).getByRole('button', { name: 'Insert at cursor' }));
    const editor = screen.getByRole('textbox', { name: 'Lesson for Core Explanation' });
    expect(editor).toHaveTextContent('Lower the coverslip at an angle.');
    await user.click(screen.getByRole('button', { name: 'Save now' }));
    await waitFor(() => expect(saves).toHaveLength(1));
    expect((saves[0] as { generationRequestIds: string[] }).generationRequestIds).toEqual(['g1']);
  });

  it('asks before writing again what a published version already used, and shows failed checks', async () => {
    const starts: unknown[] = [];
    mockApi(
      routes({
        'GET /api/admin/lessons/nodes/n-s01/documents': () => jsonResponse([]),
        'GET /api/admin/lessons/topics/tp-core/document': () =>
          jsonResponse({
            topic: topicInfo(ALL),
            document: { id: 'd1', draft: draft(), published: null, versions: [], events: [] },
            media: {},
          }),
        'POST /api/admin/ai/lesson-generations/plan': () => jsonResponse(plan()),
        'GET /api/admin/ai/lesson-generations': () => jsonResponse([request('g2', 'FAILED_VALIDATION')]),
        'POST /api/admin/ai/lesson-generations': ({ body }) => {
          starts.push(body);
          if (!(body as { confirmReuse: boolean }).confirmReuse) {
            return jsonResponse(
              {
                type: 'about:blank',
                title: 'Conflict',
                status: 409,
                code: 'CONFLICT',
                detail: 'Already made.',
                reuse: [{ versionNumber: 3, status: 'PUBLISHED' }],
              },
              409,
            );
          }
          return jsonResponse({ batchId: 'b2', requests: [request('g3', 'QUEUED')] }, 202);
        },
      }),
    );
    renderRoute('/admin/learning/c-cam/studio?node=n-s01&topic=tp-core');
    const user = userEvent.setup();
    const side = await screen.findByRole('complementary', { name: 'Lesson details' });
    const output = await within(side).findByRole('region', { name: 'AI output' });
    expect(within(output).getByText('The output failed its checks, so it can’t be used')).toBeInTheDocument();
    expect(within(output).getByText(/C09-S01-K001, which wasn’t in the evidence/)).toBeInTheDocument();
    expect(within(output).queryByRole('button', { name: 'Insert at cursor' })).not.toBeInTheDocument();

    await user.click(within(side).getByRole('button', { name: 'Generate' }));
    const dialog = await screen.findByRole('dialog', { name: 'This prompt already wrote a version of this topic' });
    expect(within(dialog).getByText(/Version 3 \(published\)/)).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Generate anyway' }));
    await waitFor(() => expect(starts).toHaveLength(2));
    expect(starts[1]).toMatchObject({ confirmReuse: true });
  });

  it('starts a draft from output when there is none, and explains a blocked topic', async () => {
    let applied: unknown;
    let document: Record<string, unknown> | null = null;
    let blocked = false;
    mockApi(
      routes({
        'GET /api/admin/lessons/nodes/n-s01/documents': () => jsonResponse([]),
        'GET /api/admin/lessons/topics/tp-core/document': () => jsonResponse({ topic: topicInfo(ALL), document, media: {} }),
        'POST /api/admin/ai/lesson-generations/plan': () =>
          jsonResponse(blocked ? plan({ blockedReason: 'No eligible approved knowledge for C01-S01.' }) : plan()),
        'GET /api/admin/ai/lesson-generations': () => jsonResponse([request('g1', 'SUCCEEDED')]),
        'POST /api/admin/lessons/topics/tp-core/generated': ({ body }) => {
          applied = body;
          document = {
            id: 'd1',
            draft: draft({ sourceType: 'AI', body: request('g1', 'SUCCEEDED').output?.doc }),
            published: null,
            versions: [],
            events: [],
          };
          return jsonResponse({ topic: topicInfo(ALL), document, media: {} });
        },
      }),
    );
    renderRoute('/admin/learning/c-cam/studio?node=n-s01&topic=tp-core');
    const user = userEvent.setup();
    const output = await screen.findByRole('region', { name: 'AI output' });
    await user.click(within(output).getByRole('button', { name: 'Start a draft with it' }));
    expect(applied).toEqual({ requestId: 'g1', mode: 'NEW_DRAFT', editVersion: null });
    expect(await screen.findByRole('textbox', { name: 'Lesson for Core Explanation' })).toHaveTextContent('Lower the coverslip');
    expect(screen.getByText(/written by AI, not yet edited/)).toBeInTheDocument();

    blocked = true;
    await user.selectOptions(screen.getByLabelText('Qualification'), 'A_LEVEL');
    expect(await screen.findByText('No eligible approved knowledge for C01-S01.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Generate' })).toBeDisabled();
  });
});
