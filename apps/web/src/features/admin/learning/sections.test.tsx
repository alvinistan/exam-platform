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
const node = (id: string, parentId: string | null, depth: number, title: string, position = 0) => ({
  id,
  parentId,
  typeId: `t${depth}`,
  depth,
  title,
  slug: title.toLowerCase().replace(/\s+/g, '-'),
  description: null,
  position,
  externalId: null,
  state: 'DRAFT',
  freeOverride: null,
  version: 0,
});
const nodes = [
  node('n-bio', null, 0, 'Biology'),
  node('n-c01', 'n-bio', 1, 'Cell structure'),
  node('n-s01', 'n-c01', 2, 'Microscopes'),
  node('n-s02', 'n-c01', 2, 'Organelles', 1),
  node('n-c02', 'n-bio', 1, 'Molecules', 1),
  node('n-s03', 'n-c02', 2, 'Food tests'),
];
const section = (id: string, key: string, name: string, position: number, extra = {}) => ({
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
  ...extra,
});
const blockTypes = [
  { key: 'heading', label: 'Headings' },
  { key: 'paragraph', label: 'Paragraphs and text' },
  { key: 'image', label: 'Images' },
];
const itemSection = (id: string, key: string, name: string, position: number, own: unknown = null) => ({
  sectionId: id,
  key,
  categoryName: name,
  iconKey: 'book-open',
  categoryEnabled: true,
  studentVisible: true,
  inherited: { enabled: true, name, position },
  inheritedFrom: null,
  own,
  effective: { enabled: true, name, position },
});

function routes(extra: Record<string, Parameters<typeof mockApi>[0][string]> = {}) {
  return {
    ...signedIn(admin),
    'GET /api/admin/catalog/categories': () => jsonResponse([cambridge]),
    'GET /api/admin/lessons/categories/c-cam/settings': () => jsonResponse(settings),
    'GET /api/admin/lessons/categories/c-cam/levels': () =>
      jsonResponse({ categoryId: 'c-cam', levels, chapterLevel: 'chapter', inUse: true }),
    'GET /api/admin/lessons/categories/c-cam/tree': () => jsonResponse({ categoryId: 'c-cam', levels, nodes }),
    'GET /api/admin/ai/packages': () => jsonResponse([]),
    ...extra,
  };
}

describe('Admin → Learning → sections', () => {
  it('edits, reorders and restores the category’s sections', async () => {
    const calls: { path: string; body: unknown }[] = [];
    let list = [section('s-learn', 'learn', 'Learn', 0, { topics: 2 }), section('s-mem', 'memory-booster', 'Memory Booster', 1)];
    mockApi(
      routes({
        'GET /api/admin/lessons/categories/c-cam/sections': () =>
          jsonResponse({
            categoryId: 'c-cam',
            sections: list,
            missingDefaults: list.length < 3 ? ['dont-confuse'] : [],
            blockTypes,
            icons: ['book-open', 'brain'],
          }),
        'PUT /api/admin/lessons/sections/s-mem': ({ body }) => {
          calls.push({ path: 'update', body });
          return jsonResponse({ ...list[1], name: 'Remember It', version: 1 });
        },
        'PUT /api/admin/lessons/categories/c-cam/sections/order': ({ body }) => {
          calls.push({ path: 'order', body });
          return jsonResponse({});
        },
        'POST /api/admin/lessons/categories/c-cam/sections/defaults': () => {
          calls.push({ path: 'defaults', body: null });
          list = [...list, section('s-dc', 'dont-confuse', "Don't Confuse", 2)];
          return jsonResponse({});
        },
      }),
    );
    renderRoute('/admin/learning/c-cam');
    const sections = await screen.findByRole('list', { name: 'Sections' });
    expect(within(sections).getAllByRole('listitem')[0]).toHaveTextContent('Learnlearn2 topics');
    // a section with topics can't be deleted
    expect(within(sections).getByRole('button', { name: 'Delete Learn' })).toBeDisabled();

    await userEvent.click(within(sections).getByRole('button', { name: 'Edit Memory Booster' }));
    const dialog = await screen.findByRole('dialog', { name: 'Edit Memory Booster' });
    expect(within(dialog).getByText(/can’t change/)).toBeInTheDocument();
    await userEvent.clear(within(dialog).getByLabelText('Name'));
    await userEvent.type(within(dialog).getByLabelText('Name'), 'Remember It');
    await userEvent.click(within(dialog).getByLabelText('Students can see it'));
    await userEvent.click(within(dialog).getByLabelText('Images'));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('“Remember It” saved.')).toBeInTheDocument();
    expect(calls[0]?.body).toEqual({
      name: 'Remember It',
      description: null,
      iconKey: 'book-open',
      enabled: true,
      studentVisible: false,
      contentTypes: ['heading', 'paragraph', 'image'],
      version: 0,
    });

    await userEvent.click(within(sections).getByRole('button', { name: 'Move Memory Booster up' }));
    await waitFor(() => expect(calls.map((c) => c.path)).toContain('order'));
    expect(calls.find((c) => c.path === 'order')?.body).toEqual({ sectionIds: ['s-mem', 's-learn'] });

    await userEvent.click(screen.getByRole('button', { name: 'Add the missing default sections (1)' }));
    expect(await within(await screen.findByRole('list', { name: 'Sections' })).findByText("Don't Confuse")).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Add the missing default sections/ })).not.toBeInTheDocument();
  });

  it('overrides sections on a tree item', async () => {
    let saved: unknown;
    mockApi(
      routes({
        'GET /api/admin/lessons/categories/c-cam/sections': () =>
          jsonResponse({ categoryId: 'c-cam', sections: [], missingDefaults: [], blockTypes, icons: [] }),
        'GET /api/admin/lessons/nodes/n-c01/sections': () =>
          jsonResponse({
            nodeId: 'n-c01',
            categoryId: 'c-cam',
            title: 'Cell structure',
            depth: 1,
            holdsSections: false,
            sections: [
              itemSection('s-learn', 'learn', 'Learn', 0),
              itemSection('s-mem', 'memory-booster', 'Memory Booster', 1),
              itemSection('s-calc', 'calculation-master', 'Calculation Master', 2),
            ],
          }),
        'PUT /api/admin/lessons/nodes/n-c01/section-overrides': ({ body }) => {
          saved = body;
          return jsonResponse({});
        },
      }),
    );
    renderRoute('/admin/learning/c-cam');
    await userEvent.click(await screen.findByRole('button', { name: 'Sections in Cell structure' }));
    const dialog = await screen.findByRole('dialog', { name: 'Sections in “Cell structure”' });
    await userEvent.selectOptions(await within(dialog).findByLabelText('Show Calculation Master'), 'off');
    await userEvent.type(within(dialog).getByLabelText('Name of Learn here'), 'Core learning');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Move Memory Booster up' }));
    expect(within(dialog).getByText('The order on screen will be saved for this item.')).toBeInTheDocument();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Sections in “Cell structure” saved.')).toBeInTheDocument();
    expect(saved).toEqual({
      overrides: [
        { sectionId: 's-mem', enabled: null, name: null, position: 0 },
        { sectionId: 's-learn', enabled: null, name: 'Core learning', position: 1 },
        { sectionId: 's-calc', enabled: false, name: null, position: 2 },
      ],
    });
    // only the deepest level links to its topics
    expect(screen.getByRole('link', { name: 'Topics of Microscopes' })).toHaveAttribute(
      'href',
      '/admin/learning/c-cam/items/n-s01',
    );
    expect(screen.queryByRole('link', { name: 'Topics of Cell structure' })).not.toBeInTheDocument();
  });

  it('manages a subtopic’s topics and copies them to the rest of the chapter', async () => {
    const calls: { path: string; body: unknown }[] = [];
    const topic = (id: string, sectionId: string, title: string, position: number) => ({
      id,
      sectionId,
      title,
      description: null,
      position,
      enabled: true,
      studentVisible: true,
      version: 0,
    });
    let learnTopics = [topic('t1', 's-learn', 'Core Explanation', 0), topic('t2', 's-learn', 'Key Concepts', 1)];
    mockApi(
      routes({
        'GET /api/admin/lessons/nodes/n-s01/topics': () =>
          jsonResponse({
            nodeId: 'n-s01',
            categoryId: 'c-cam',
            title: 'Microscopes',
            sections: [
              { section: itemSection('s-learn', 'learn', 'Learn', 0), topics: learnTopics },
              {
                section: {
                  ...itemSection('s-calc', 'calculation-master', 'Calculation Master', 1),
                  effective: { enabled: false, name: 'Calculation Master', position: 1 },
                },
                topics: [],
              },
            ],
          }),
        'POST /api/admin/lessons/nodes/n-s01/topics': ({ body }) => {
          calls.push({ path: 'create', body });
          learnTopics = [...learnTopics, topic('t3', 's-learn', 'Worked Example', 2)];
          return jsonResponse(learnTopics[2], 201);
        },
        'POST /api/admin/lessons/topics/t2/move': ({ body }) => {
          calls.push({ path: 'move', body });
          return jsonResponse(learnTopics[1]);
        },
        'POST /api/admin/lessons/nodes/n-s01/topics/copy': ({ body }) => {
          calls.push({ path: 'copy', body });
          return jsonResponse({ items: 1, created: 3, skipped: 0 });
        },
      }),
    );
    renderRoute('/admin/learning/c-cam/items/n-s01');
    expect(await screen.findByRole('heading', { level: 1, name: 'Microscopes' })).toBeInTheDocument();
    expect(screen.getByRole('navigation', { name: 'Breadcrumb' })).toHaveTextContent(
      'Learning / Cambridge / Biology / Cell structure',
    );
    const learn = await screen.findByRole('list', { name: 'Topics in Learn' });
    expect(
      within(learn)
        .getAllByRole('listitem')
        .map((li) => li.textContent),
    ).toEqual(expect.arrayContaining([expect.stringContaining('Core Explanation'), expect.stringContaining('Key Concepts')]));
    expect(screen.getByText('Hidden here')).toBeInTheDocument();

    await userEvent.type(screen.getByLabelText('New topic in Learn'), 'Worked Example');
    await userEvent.click(
      within(screen.getByLabelText('New topic in Learn').closest('form') as HTMLElement).getByRole('button', { name: 'Add' }),
    );
    expect(await screen.findByText('“Worked Example” added.')).toBeInTheDocument();
    expect(calls[0]).toEqual({
      path: 'create',
      body: { sectionId: 's-learn', title: 'Worked Example', description: null, enabled: true, studentVisible: true },
    });

    await userEvent.click(screen.getByRole('button', { name: 'Move Key Concepts up' }));
    await waitFor(() => expect(calls).toContainEqual({ path: 'move', body: { position: 0 } }));

    await userEvent.click(screen.getByRole('button', { name: 'Copy topics to…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Copy topics' });
    await userEvent.click(within(dialog).getByRole('button', { name: 'Every other subtopic in “Cell structure”' }));
    expect(within(dialog).getByLabelText('Cell structure › Organelles')).toBeChecked();
    expect(within(dialog).getByLabelText('Molecules › Food tests')).not.toBeChecked();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Copy to 1 item' }));
    expect(await screen.findByText('3 topics copied to 1 item.')).toBeInTheDocument();
    expect(calls).toContainEqual({ path: 'copy', body: { targetIds: ['n-s02'] } });
  });

  it('links exam topics to a subtopic for Exam Practice', async () => {
    let links: {
      examId: string;
      title: string;
      slug: string;
      status: string;
      modes: string[];
      topics: { topicId: string; title: string }[];
    }[] = [];
    const puts: unknown[] = [];
    const exam = (id: string, title: string, status = 'PUBLISHED') => ({
      id,
      title,
      slug: title.toLowerCase().replace(/\s+/g, '-'),
      categoryId: 'c-cam',
      status,
      modes: ['PRACTICE'],
      subjectIds: ['sub-1'],
    });
    mockApi(
      routes({
        'GET /api/admin/lessons/nodes/n-s01/topics': () =>
          jsonResponse({ nodeId: 'n-s01', categoryId: 'c-cam', title: 'Microscopes', sections: [] }),
        'GET /api/admin/lessons/nodes/n-s01/exam-topics': () =>
          jsonResponse({ nodeId: 'n-s01', categoryId: 'c-cam', exams: links }),
        'PUT /api/admin/lessons/nodes/n-s01/exam-topics': ({ body }) => {
          puts.push(body);
          const b = body as { examId: string; topicIds: string[] };
          links = b.topicIds.length
            ? [
                {
                  examId: b.examId,
                  title: 'Biology 9700',
                  slug: 'biology-9700',
                  status: 'PUBLISHED',
                  modes: ['PRACTICE'],
                  topics: [{ topicId: 'x2', title: 'Staining' }],
                },
              ]
            : [];
          return jsonResponse({ nodeId: 'n-s01', categoryId: 'c-cam', exams: links });
        },
        'GET /api/admin/catalog/exams': ({ url }) => {
          expect(url.searchParams.get('categoryId')).toBe('c-cam');
          return jsonResponse({
            items: [exam('e1', 'Biology 9700')],
            page: { number: 0, size: 25, totalElements: 1, totalPages: 1 },
          });
        },
        'GET /api/admin/catalog/exams/e1': () => jsonResponse(exam('e1', 'Biology 9700')),
        'GET /api/admin/catalog/subjects': () =>
          jsonResponse([
            {
              id: 'sub-1',
              title: 'Biology',
              status: 'ACTIVE',
              modules: [
                {
                  id: 'm1',
                  title: 'Cells',
                  status: 'ACTIVE',
                  topics: [
                    { id: 'x1', title: 'Lenses', status: 'ACTIVE' },
                    { id: 'x2', title: 'Staining', status: 'ACTIVE' },
                    { id: 'x3', title: 'Old', status: 'ARCHIVED' },
                  ],
                },
              ],
            },
            {
              id: 'sub-2',
              title: 'Chemistry',
              status: 'ACTIVE',
              modules: [{ id: 'm2', title: 'Atoms', status: 'ACTIVE', topics: [{ id: 'y1', title: 'Moles', status: 'ACTIVE' }] }],
            },
          ]),
      }),
    );
    renderRoute('/admin/learning/c-cam/items/n-s01');
    expect(await screen.findByText('No exam topics linked yet.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Link exam topics' }));
    const dialog = await screen.findByRole('dialog', { name: 'Link exam topics' });
    await userEvent.selectOptions(within(dialog).getByLabelText('Exam'), 'e1');
    // only the exam's subjects, archived topics left out
    expect(await within(dialog).findByLabelText('Staining')).toBeInTheDocument();
    expect(within(dialog).queryByLabelText('Moles')).toBeNull();
    expect(within(dialog).queryByLabelText('Old')).toBeNull();
    await userEvent.click(within(dialog).getByLabelText('Staining'));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Biology 9700')).toBeInTheDocument();
    expect(puts).toEqual([{ examId: 'e1', topicIds: ['x2'] }]);

    await userEvent.click(screen.getByRole('button', { name: 'Unlink Biology 9700' }));
    expect(await screen.findByText('No exam topics linked yet.')).toBeInTheDocument();
    expect(puts.at(-1)).toEqual({ examId: 'e1', topicIds: [] });
  });
});
