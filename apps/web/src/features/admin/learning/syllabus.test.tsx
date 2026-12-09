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
  defaultDisplayMode: 'TABS',
  defaultAccordionSingleOpen: false,
  version: 0,
  levels: 3,
  nodes: 3,
  publishedNodes: 0,
};
const level = (depth: number, key: string, name: string, chapter = false) => ({
  id: `t${depth}`,
  depth,
  key,
  name,
  pluralName: `${name}s`,
  holdsDisplaySettings: chapter,
  holdsSections: depth === 2,
});
const levels = [level(0, 'level', 'AS Level'), level(1, 'chapter', 'Chapter', true), level(2, 'subtopic', 'Subtopic')];
const node = (id: string, parentId: string | null, depth: number, title: string, position = 0) => ({
  id,
  parentId,
  typeId: `t${depth}`,
  depth,
  title,
  slug: id,
  description: null,
  position,
  externalId: null,
  state: 'DRAFT',
  freeOverride: null,
  version: 0,
});
const nodes = [
  node('n-as', null, 0, 'AS Level'),
  node('n-cells', 'n-as', 1, 'Cell Structure'),
  node('n-micro', 'n-cells', 2, '1.1 The microscope in cell studies'),
];
const syllabus = { materialId: 'm-1', title: 'Cambridge 9700 syllabus', versionNo: 1, versionId: 'v-1', pages: 60 };
const run = (status: string, extra: Record<string, unknown> = {}) => ({
  id: 'run-1',
  categoryId: 'c-cam',
  parentNodeId: 'n-as',
  materialId: 'm-1',
  materialTitle: 'Cambridge 9700 syllabus',
  versionNo: 1,
  pageFrom: 10,
  pageTo: 40,
  instructions: null,
  promptName: 'Chapters and subtopics from a syllabus',
  promptVersion: 1,
  status,
  validation: [],
  tokensIn: null,
  tokensOut: null,
  costUsd: 0,
  model: null,
  error: null,
  createdAt: '2026-12-09T06:00:00Z',
  finishedAt: status === 'QUEUED' ? null : '2026-12-09T06:01:00Z',
  appliedAt: null,
  ...extra,
});
const outcome = (id: string, text: string, found = true) => ({ id, text, found });

function baseRoutes() {
  return {
    ...signedIn(admin),
    'GET /api/admin/catalog/categories': () => jsonResponse([cambridge]),
    'GET /api/admin/lessons/categories/c-cam/settings': () => jsonResponse(settings),
    'GET /api/admin/lessons/categories/c-cam/levels': () =>
      jsonResponse({ categoryId: 'c-cam', levels, chapterLevel: 'chapter', inUse: true }),
    'GET /api/admin/lessons/categories/c-cam/tree': () => jsonResponse({ categoryId: 'c-cam', levels, nodes }),
    'GET /api/admin/ai/packages': () => jsonResponse([]),
  };
}

describe('Admin → Learning → chapters and subtopics from the syllabus', () => {
  it('says how to add a syllabus when there is none', async () => {
    mockApi({
      ...baseRoutes(),
      'GET /api/admin/ai/categories/c-cam/syllabi': () => jsonResponse([]),
      'GET /api/admin/ai/syllabus-trees': () => jsonResponse([]),
    });
    renderRoute('/admin/learning/c-cam');
    expect(await screen.findByText('No approved syllabus yet')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open the Material Library' })).toHaveAttribute('href', '/admin/library');
    // "AS Level" isn't lower-cased in the button
    expect(screen.getByRole('button', { name: 'Add AS Level' })).toBeInTheDocument();
  });

  it('checks the cost, reads the syllabus, and adds only what was ticked', async () => {
    const posts: { path: string; body: unknown }[] = [];
    let runs: unknown[] = [];
    mockApi({
      ...baseRoutes(),
      'GET /api/admin/ai/categories/c-cam/syllabi': () => jsonResponse([syllabus]),
      'GET /api/admin/ai/syllabus-trees': () => jsonResponse(runs),
      'POST /api/admin/ai/syllabus-trees/plan': ({ body }) => {
        posts.push({ path: 'plan', body });
        return jsonResponse({
          materialTitle: 'Cambridge 9700 syllabus',
          pageFrom: 10,
          pageTo: 40,
          pages: 31,
          syllabusChars: 81234,
          promptName: 'Chapters and subtopics from a syllabus',
          promptVersion: 1,
          tokensIn: 20500,
          tokensOut: 16000,
          model: 'GPT-4.1 mini',
          free: false,
          costUsd: 0.034,
          monthLeftUsd: 19.5,
          dayLeftUsd: 4.2,
          blockedReason: null,
        });
      },
      'POST /api/admin/ai/syllabus-trees': ({ body }) => {
        posts.push({ path: 'start', body });
        runs = [
          run('SUCCEEDED', { validation: [{ level: 'WARNING', code: 'NOT_FOUND', message: '1 of 4 titles weren’t found' }] }),
        ];
        return jsonResponse(runs[0], 202);
      },
      'GET /api/admin/ai/syllabus-trees/run-1/preview': () =>
        jsonResponse({
          runId: 'run-1',
          chapterLevel: 'Chapter',
          subtopicLevel: 'Subtopic',
          items: [
            {
              number: '1',
              parentNumber: null,
              title: 'Cell structure',
              found: true,
              outcomes: [],
              match: 'MATCH',
              nodeId: 'n-cells',
              nodeTitle: 'Cell Structure',
            },
            {
              number: '1.1',
              parentNumber: '1',
              title: 'The microscope in cell studies',
              found: true,
              outcomes: [outcome('1.1.1', 'make temporary preparations'), outcome('1.1.2', 'calculate magnification')],
              match: 'MATCH',
              nodeId: 'n-micro',
              nodeTitle: '1.1 The microscope in cell studies',
            },
            {
              number: '1.2',
              parentNumber: '1',
              title: 'Cells as the basic units of living organisms',
              found: true,
              outcomes: [outcome('1.2.1', 'describe cells')],
              match: 'NEW',
              nodeId: null,
              nodeTitle: null,
            },
            {
              number: '1.9',
              parentNumber: '1',
              title: 'Quantum enzymes',
              found: false,
              outcomes: [],
              match: 'NEW',
              nodeId: null,
              nodeTitle: null,
            },
          ],
        }),
      'POST /api/admin/ai/syllabus-trees/run-1/apply': ({ body }) => {
        posts.push({ path: 'apply', body });
        return jsonResponse({ created: 1, linked: 2, retitled: 0, unchanged: 0, subtopicsWithOutcomes: 2 });
      },
    });
    renderRoute('/admin/learning/c-cam');
    await userEvent.type(await screen.findByLabelText('From page'), '10');
    await userEvent.type(screen.getByLabelText('To page'), '40');
    await userEvent.click(screen.getByRole('button', { name: 'Check what it will cost' }));
    expect(await screen.findByText(/about \$0\.03/)).toBeInTheDocument();
    // the only AS Level is chosen for the chapters
    expect(posts[0]?.body).toMatchObject({
      categoryId: 'c-cam',
      parentNodeId: 'n-as',
      materialId: 'm-1',
      pageFrom: 10,
      pageTo: 40,
    });

    await userEvent.click(screen.getByRole('button', { name: 'Read the syllabus' }));
    const outline = await screen.findByRole('list', { name: 'Syllabus outline' });
    expect(within(outline).getAllByText('Matches yours')).toHaveLength(2);
    expect(within(outline).getByText('Not found in the syllabus')).toBeInTheDocument();
    // what wasn't found starts unticked
    expect(within(outline).getByRole('checkbox', { name: 'Add 1.9 Quantum enzymes' })).not.toBeChecked();
    await userEvent.click(within(outline).getByRole('button', { name: '2 outcomes' }));
    expect(within(outline).getByText('calculate magnification')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Add 3 to the tree' }));
    expect(await screen.findByText(/1 added, 2 of yours matched/)).toBeInTheDocument();
    expect(posts.find((p) => p.path === 'apply')?.body).toEqual({ include: ['1', '1.1', '1.2'], keepTitles: true });
  });
});

describe('Admin → Learning → Write with AI', () => {
  it('shows what would be written, then writes it and saves each lesson as a draft', async () => {
    const drafts: { topic: string; body: unknown }[] = [];
    let batch: unknown[] = [];
    const request = (id: string, topicId: string, status: string) => ({
      id,
      batchId: 'b-1',
      sectionKey: 'learn',
      sectionTopicId: topicId,
      topicTitle: 'The microscope in cell studies',
      promptId: 'p-1',
      promptVersionNumber: 1,
      promptName: 'Learn',
      promptKey: 'learn-page',
      outputFormat: 'LESSON_BLOCKS',
      knowledgeScope: 'TARGET_SUBTOPIC',
      qualification: null,
      packageCode: 'SYLLABUS',
      packageVersion: 'Cambridge 9700 syllabus v1',
      retrievedIds: ['1.1.1'],
      status,
      output: status === 'SUCCEEDED' ? { doc: { type: 'doc', content: [] }, citations: ['1.1.1'], objectives: [] } : null,
      validation: [],
      tokensIn: null,
      tokensOut: null,
      costUsd: 0,
      provider: null,
      model: null,
      error: null,
      createdAt: '2026-12-09T06:00:00Z',
      finishedAt: null,
    });
    mockApi({
      ...baseRoutes(),
      'GET /api/admin/ai/categories/c-cam/syllabi': () => jsonResponse([syllabus]),
      'GET /api/admin/ai/syllabus-trees': () => jsonResponse([]),
      'POST /api/admin/ai/lesson-generations/node-plan': () =>
        jsonResponse({
          nodeId: 'n-cells',
          nodeTitle: 'Cell Structure',
          subtopics: 1,
          requests: 1,
          model: 'Gemini free',
          free: true,
          costUsd: 0,
          monthLeftUsd: 0,
          dayLeftUsd: 0,
          blockedReason: null,
          items: [
            {
              subtopicId: 'n-micro',
              subtopicTitle: '1.1 The microscope in cell studies',
              subtopicExternalId: '1.1',
              sectionKey: 'learn',
              sectionName: 'Learn',
              topicId: null,
              topicTitle: 'The microscope in cell studies',
              newTopic: true,
              written: false,
              prompts: 1,
              evidenceLabel: 'Syllabus outcomes and books (Cambridge 9700 syllabus v1)',
              tokensIn: 1200,
              tokensOut: 4000,
              blockedReason: null,
            },
            {
              subtopicId: 'n-micro',
              subtopicTitle: '1.1 The microscope in cell studies',
              subtopicExternalId: '1.1',
              sectionKey: 'exam-tips',
              sectionName: 'Exam Tips',
              topicId: null,
              topicTitle: 'The microscope in cell studies',
              newTopic: true,
              written: false,
              prompts: 0,
              evidenceLabel: null,
              tokensIn: 0,
              tokensOut: 0,
              blockedReason: 'No prompt is on for this section here.',
            },
          ],
        }),
      'POST /api/admin/ai/lesson-generations/node': () => {
        batch = [request('r-1', 't-new', 'SUCCEEDED')];
        return jsonResponse({ batchId: 'b-1', requests: 1, topicsCreated: 1, queued: [request('r-1', 't-new', 'QUEUED')] }, 202);
      },
      'GET /api/admin/ai/lesson-generations': () => jsonResponse(batch),
      'POST /api/admin/lessons/topics/t-new/generated': ({ body }) => {
        drafts.push({ topic: 't-new', body });
        return jsonResponse({ topic: {}, document: { id: 'd-1', draft: { editVersion: 1 } }, media: {} });
      },
    });
    renderRoute('/admin/learning/c-cam');
    await userEvent.click(await screen.findByRole('button', { name: 'Write with AI: Cell Structure' }));
    const dialog = await screen.findByRole('dialog', { name: 'Write with AI: Cell Structure' });
    expect(await within(dialog).findByText('1 lesson to write in 1 subtopic')).toBeInTheDocument();
    expect(within(dialog).getByText('No prompt is on for this section here.')).toBeInTheDocument();
    expect(within(dialog).getByText('New topic')).toBeInTheDocument();

    await userEvent.click(within(dialog).getByRole('button', { name: 'Write 1 lesson' }));
    expect(await within(dialog).findByText('Draft saved')).toBeInTheDocument();
    await waitFor(() => expect(drafts).toHaveLength(1));
    expect(drafts[0]?.body).toEqual({ requestId: 'r-1', mode: 'NEW_DRAFT', editVersion: null });
  });
});
