import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { categoryNursing } from '@/test/fixtures';
import { clearSession } from '@/lib/auth/session';
import type { SectionLessons, SubtopicPage } from './api';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const cambridge = { id: 'c-cam', name: 'Cambridge', slug: 'cambridge', description: '', displayOrder: 2, examCount: 3 };
const levels = [
  { depth: 0, key: 'subject', name: 'Subject', pluralName: 'Subjects', chapter: false, sections: false },
  { depth: 1, key: 'chapter', name: 'Chapter', pluralName: 'Chapters', chapter: true, sections: false },
  { depth: 2, key: 'subtopic', name: 'Subtopic', pluralName: 'Subtopics', chapter: false, sections: true },
];
const node = (id: string, parentId: string | null, depth: number, title: string, free: boolean | null = null) => ({
  id,
  parentId,
  depth,
  title,
  slug: title.toLowerCase().replace(/\s+/g, '-'),
  description: null,
  position: 0,
  externalId: null,
  free,
});
const section = (id: string, key: string, name: string, topics: { id: string; title: string; description: string | null }[]) => ({
  id,
  key,
  name,
  iconKey: 'book-open',
  topics,
});

function page(overrides: Partial<SubtopicPage> = {}): SubtopicPage {
  return {
    categoryId: 'c-cam',
    levels,
    path: [node('n-bio', null, 0, 'Biology'), node('n-c01', 'n-bio', 1, 'Cell structure', true)],
    chapter: node('n-c01', 'n-bio', 1, 'Cell structure', true),
    subtopic: node('n-s01', 'n-c01', 2, 'Microscopes'),
    display: { mode: 'SCROLL', accordionSingleOpen: false, defaultExpandedSectionId: null },
    access: 'OPEN',
    reason: null,
    preview: false,
    sections: [
      section('s-learn', 'learn', 'Learn', [
        { id: 't1', title: 'Core Explanation', description: 'How light microscopes work.' },
        { id: 't2', title: 'Key Concepts', description: null },
      ]),
      section('s-mem', 'memory-booster', 'Memory Booster', [{ id: 't3', title: 'Quick recall', description: null }]),
      section('s-exam', 'exam-practice', 'Exam Practice', []),
    ],
    previous: null,
    next: { id: 'n-s02', title: 'Organelles', chapterId: 'n-c01' },
    progress: { completed: 0, total: 0 },
    bookmarked: false,
    ...overrides,
  };
}

/** A section's lessons as the server sends them: every topic still being written unless a lesson is given. */
function lessons(data: SubtopicPage, sectionId: string, given: Record<string, SectionLessons['topics'][number]['lesson']> = {}) {
  const s = data.sections.find((x) => x.id === sectionId);
  return {
    nodeId: data.subtopic.id,
    sectionId,
    preview: false,
    topics: (s?.topics ?? []).map((t) => ({ ...t, lesson: given[t.id] ?? null, completedVersion: null, bookmarked: false })),
    media: {},
  };
}

function routes(data: SubtopicPage | null, status = 200) {
  const sectionRoutes = Object.fromEntries(
    (data?.sections ?? []).map((s) => [
      `GET /api/lessons/subtopics/n-s01/sections/${s.id}`,
      () => jsonResponse(lessons(data as SubtopicPage, s.id)),
    ]),
  );
  return {
    ...sectionRoutes,
    'GET /api/lessons/bookmarks': () => jsonResponse([]),
    'GET /api/lessons/subtopics/n-s01/practice': () => jsonResponse([]),
    ...signedIn(),
    'GET /api/categories': () => jsonResponse([categoryNursing, cambridge]),
    'GET /api/lessons/categories': () => jsonResponse([{ categoryId: 'c-cam' }]),
    'GET /api/lessons/subtopics/n-s01': () =>
      data
        ? jsonResponse(data, status)
        : jsonResponse({ type: 'about:blank', title: 'Not found', status, code: 'NOT_FOUND' }, status),
  };
}

const url = '/learn/cambridge/chapters/n-c01/subtopics/n-s01';

describe('Learn → a subtopic’s page', () => {
  it('shows the sections one after another with an index (Scroll)', async () => {
    mockApi(routes(page()));
    renderRoute(url);
    expect(await screen.findByRole('heading', { level: 1, name: 'Microscopes' })).toBeInTheDocument();
    expect(screen.getByRole('navigation', { name: 'Breadcrumb' })).toHaveTextContent(
      'Courses / Cambridge / Biology / Cell structure',
    );
    const index = screen.getByRole('navigation', { name: 'Sections' });
    expect(
      within(index)
        .getAllByRole('link')
        .map((a) => a.getAttribute('href')),
    ).toEqual(['#section-learn', '#section-memory-booster']);
    const learn = screen.getByRole('region', { name: 'Concept Notes' });
    expect(await within(learn).findByRole('heading', { level: 3, name: 'Core Explanation' })).toBeInTheDocument();
    expect(within(learn).getAllByText('This lesson is not yet available.')).toHaveLength(2);
    expect(within(learn).getByText('How light microscopes work.')).toBeInTheDocument();
    // a section with nothing in it is named once, not offered as an empty page
    expect(screen.queryByRole('region', { name: 'Exam-style Practice' })).toBeNull();
    expect(screen.getByText('Not yet available for this topic: Exam-style Practice.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Next topic\s*Organelles/ })).toHaveAttribute(
      'href',
      '/learn/cambridge/chapters/n-c01/subtopics/n-s02',
    );
    expect(screen.queryByText(/included with a plan/)).toBeNull();
  });

  it('opens and closes sections with buttons and the keyboard (Accordion, one at a time)', async () => {
    mockApi(routes(page({ display: { mode: 'ACCORDION', accordionSingleOpen: true, defaultExpandedSectionId: 's-mem' } })));
    renderRoute(url);
    const learn = await within(screen.getByRole('main')).findByRole('button', { name: /^Concept Notes/ });
    const memory = screen.getByRole('button', { name: /^Memory Boosters/ });
    // the chosen section starts open
    expect(memory).toHaveAttribute('aria-expanded', 'true');
    expect(learn).toHaveAttribute('aria-expanded', 'false');
    expect(learn).toHaveAttribute('aria-controls', 'accordion-learn-panel');
    expect(await screen.findByText('Quick recall')).toBeVisible();

    await userEvent.click(learn);
    expect(learn).toHaveAttribute('aria-expanded', 'true');
    expect(memory).toHaveAttribute('aria-expanded', 'false'); // one at a time
    expect(await screen.findByRole('heading', { level: 3, name: 'Core Explanation' })).toBeInTheDocument();

    learn.focus();
    await userEvent.keyboard('{ArrowDown}');
    expect(memory).toHaveFocus();
    await userEvent.keyboard('{End}');
    expect(memory).toHaveFocus();
    await userEvent.keyboard('{ArrowDown}');
    expect(learn).toHaveFocus();
    await userEvent.keyboard('{Enter}');
    expect(learn).toHaveAttribute('aria-expanded', 'false');
  });

  it('shows one section at a time from tabs, and opens the one the address names (Tabs)', async () => {
    mockApi(routes(page({ display: { mode: 'TABS', accordionSingleOpen: false, defaultExpandedSectionId: null } })));
    renderRoute(`${url}?section=memory-booster`);
    const tabs = await screen.findByRole('tablist', { name: 'Sections' });
    const memory = within(tabs).getByRole('tab', { name: 'Memory Boosters' });
    const learn = within(tabs).getByRole('tab', { name: 'Concept Notes' });
    expect(memory).toHaveAttribute('aria-selected', 'true');
    expect(learn).toHaveAttribute('aria-selected', 'false');
    expect(await screen.findByText('Quick recall')).toBeVisible();
    expect(screen.getAllByRole('tabpanel')).toHaveLength(1);

    await userEvent.click(learn);
    expect(learn).toHaveAttribute('aria-selected', 'true');
    expect(await screen.findByRole('heading', { level: 3, name: 'Core Explanation' })).toBeInTheDocument();
    expect(screen.queryByText('Quick recall')).toBeNull();

    await userEvent.keyboard('{ArrowRight}');
    expect(memory).toHaveFocus();
    expect(memory).toHaveAttribute('aria-selected', 'true');
  });

  it('lets several sections stay open when the chapter allows it', async () => {
    mockApi(routes(page({ display: { mode: 'ACCORDION', accordionSingleOpen: false, defaultExpandedSectionId: null } })));
    renderRoute(url);
    const learn = await within(screen.getByRole('main')).findByRole('button', { name: /^Concept Notes/ });
    expect(learn).toHaveAttribute('aria-expanded', 'true'); // the first by default
    await userEvent.click(screen.getByRole('button', { name: /^Memory Boosters/ }));
    expect(learn).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getByRole('button', { name: /^Memory Boosters/ })).toHaveAttribute('aria-expanded', 'true');
  });

  it('shows a locked chapter’s titles with a way to a plan, never its content', async () => {
    const locked = page({
      access: 'LOCKED',
      reason: 'NO_PLAN',
      chapter: node('n-c01', 'n-bio', 1, 'Cell structure', false),
      sections: [section('s-learn', 'learn', 'Learn', [{ id: 't1', title: 'Core Explanation', description: null }])],
    });
    const fetchMock = mockApi(routes(locked));
    renderRoute(url);
    expect(await screen.findByText('This chapter is included with a plan')).toBeInTheDocument();
    // a locked page never asks for its lessons
    expect(
      fetchMock.mock.calls.some(([input]) => String(input instanceof Request ? input.url : input).includes('/sections/')),
    ).toBe(false);
    expect(screen.getByRole('link', { name: 'View eligible plans' })).toHaveAttribute('href', '/plans');
    expect(screen.getByRole('heading', { level: 3, name: 'Locked: Core Explanation' })).toBeInTheDocument();
    expect(screen.queryByText('This lesson is not yet available.')).toBeNull();
  });

  it('reads a published lesson: text, an equation, a picture, a download and a question to try', async () => {
    const data = page();
    const lesson = {
      versionNumber: 3,
      status: 'PUBLISHED' as const,
      publishedAt: '2026-12-01T10:00:00Z',
      body: {
        type: 'doc',
        content: [
          { type: 'heading', attrs: { level: 2 }, content: [{ type: 'text', text: 'Magnification' }] },
          {
            type: 'paragraph',
            content: [
              { type: 'text', text: 'Light microscopes ' },
              { type: 'text', text: 'magnify', marks: [{ type: 'bold' }] },
              { type: 'text', text: ' up to ×1500.' },
              { type: 'text', text: ' Unsafe', marks: [{ type: 'link', attrs: { href: 'javascript:alert(1)' } }] },
            ],
          },
          { type: 'equation', attrs: { latex: 'M = \\frac{I}{A}' } },
          { type: 'image', attrs: { mediaKey: 'a.png', alt: 'Onion cells', caption: 'Stained with iodine' } },
          { type: 'download', attrs: { mediaKey: 'b.pdf', label: 'Worksheet' } },
          {
            type: 'question',
            attrs: {
              kind: 'MCQ',
              prompt: 'Which lens is nearest the eye?',
              options: [
                { text: 'Objective', correct: false },
                { text: 'Eyepiece', correct: true },
              ],
              answer: null,
              hint: 'You look through it.',
              feedback: 'The eyepiece is the ocular lens.',
            },
          },
          { type: 'iframe', attrs: { src: 'https://evil.example' } },
        ],
      },
    };
    const file = (key: string, contentType: string) => ({
      key,
      contentType,
      width: contentType === 'application/pdf' ? null : 40,
      height: contentType === 'application/pdf' ? null : 30,
      sizeBytes: 20480,
      fileName: key === 'b.pdf' ? 'worksheet.pdf' : 'cells.png',
      altText: null,
      caption: null,
      attribution: 'Leenex Labs',
      url: `/api/lessons/media/${key}?expires=1&sig=x`,
    });
    mockApi({
      ...routes(data),
      'GET /api/lessons/subtopics/n-s01/sections/s-learn': () =>
        jsonResponse({
          ...lessons(data, 's-learn', { t1: lesson }),
          media: { 'a.png': file('a.png', 'image/png'), 'b.pdf': file('b.pdf', 'application/pdf') },
        }),
    });
    renderRoute(url);
    const topic = await screen.findByRole('article', { name: 'Core Explanation' });
    // the lesson's headings sit below the topic's
    expect(within(topic).getByRole('heading', { level: 4, name: 'Magnification' })).toBeInTheDocument();
    expect(within(topic).getByText('magnify').tagName).toBe('STRONG');
    expect(within(topic).queryByRole('link', { name: 'Unsafe' })).toBeNull();
    expect(within(topic).getAllByRole('math')[0]).toHaveAttribute('aria-label', 'M = \\frac{I}{A}');
    expect(within(topic).getByRole('img', { name: 'Onion cells' })).toHaveAttribute(
      'src',
      '/api/lessons/media/a.png?expires=1&sig=x',
    );
    await userEvent.click(within(topic).getByRole('button', { name: 'View larger: Onion cells' }));
    const large = screen.getByRole('dialog', { name: 'Stained with iodine' });
    expect(within(large).getByRole('img', { name: 'Onion cells' })).toBeInTheDocument();
    await userEvent.click(within(large).getByRole('button', { name: 'Close' }));
    expect(within(topic).getByText(/Stained with iodine/)).toHaveTextContent('Stained with iodine · Leenex Labs');
    expect(within(topic).getByRole('link', { name: /Worksheet/ })).toHaveTextContent('PDF, 20 KB');
    expect(topic.querySelector('iframe')).toBeNull();
    // the other topic has no lesson yet
    expect(
      within(screen.getByRole('article', { name: 'Key Concepts' })).getByText('This lesson is not yet available.'),
    ).toBeInTheDocument();

    // the question: hint, a wrong answer, then the right one
    const check = within(topic).getByRole('button', { name: 'Check answer' });
    expect(check).toBeDisabled();
    await userEvent.click(within(topic).getByRole('button', { name: 'Hint' }));
    expect(within(topic).getByText('Hint: You look through it.')).toBeInTheDocument();
    await userEvent.click(within(topic).getByRole('radio', { name: 'Objective' }));
    await userEvent.click(check);
    expect(within(topic).getByText('Not quite; the correct answer is marked.')).toBeInTheDocument();
    expect(within(topic).getByText('Correct answer')).toBeInTheDocument();
    expect(within(topic).getByText('The eyepiece is the ocular lens.')).toBeInTheDocument();
    await userEvent.click(within(topic).getByRole('radio', { name: /Eyepiece/ }));
    await userEvent.click(check);
    expect(within(topic).getByText('Correct.')).toBeInTheDocument();
  });

  const tabs = { display: { mode: 'TABS' as const, accordionSingleOpen: false, defaultExpandedSectionId: null } };

  it('opens on the first resource that has something in it, and offers one grouped list on phones', async () => {
    mockApi(
      routes(
        page({
          ...tabs,
          sections: [
            section('s-learn', 'learn', 'Learn', []),
            section('s-recall', 'active-recall', 'Active Recall', [{ id: 't4', title: 'Name the parts', description: null }]),
            section('s-own', 'field-work', 'Field Work', [{ id: 't5', title: 'Pond study', description: null }]),
            section('s-img', 'image-challenge', 'Look closely', [{ id: 't6', title: 'Onion cells', description: null }]),
          ],
        }),
      ),
    );
    renderRoute(url);
    const names = within(await screen.findByRole('tablist', { name: 'Sections' })).getAllByRole('tab');
    // grouped Learn, Revise, More; a renamed section and an added one keep their own names
    expect(names.map((x) => x.textContent)).toEqual(['Look closely', 'Recall Check', 'Field Work']);
    expect(screen.getByRole('tab', { name: 'Recall Check' })).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByText('Not yet available for this topic: Concept Notes.')).toBeInTheDocument();
    const list = screen.getByRole('combobox', { name: 'Resource' });
    expect(within(list).getAllByRole('group').map((g) => g.getAttribute('label'))).toEqual(['Learn', 'Revise', 'More']);
    await userEvent.selectOptions(list, 'Field Work');
    expect(screen.getByRole('tab', { name: 'Field Work' })).toHaveAttribute('aria-selected', 'true');
    expect(await screen.findByRole('heading', { level: 3, name: 'Pond study' })).toBeInTheDocument();
  });

  it('says once that nothing is there yet', async () => {
    mockApi(routes(page({ ...tabs, sections: [section('s-learn', 'learn', 'Learn', []), section('s-mem', 'memory-booster', 'Memory Booster', [])] })));
    renderRoute(url);
    expect(await screen.findByText('Resources for this topic are not yet available.')).toBeInTheDocument();
    expect(screen.queryByRole('tablist')).toBeNull();
    expect(screen.getByRole('link', { name: /Next topic/ })).toBeInTheDocument();
  });

  it('still opens an empty section its address asks for, and says so', async () => {
    mockApi(routes(page(tabs)));
    renderRoute(`${url}?section=exam-practice`);
    expect(await screen.findByRole('tab', { name: 'Exam-style Practice' })).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByText('This resource is not yet available.')).toBeInTheDocument();
  });

  it('lists a long lesson’s headings, names table headers, and describes a picture that is missing', async () => {
    const data = page();
    const text = (value: string) => [{ type: 'text', text: value }];
    const cell = (type: string, value: string) => ({ type, content: [{ type: 'paragraph', content: text(value) }] });
    const body = {
      type: 'doc',
      content: [
        { type: 'heading', attrs: { level: 2 }, content: text('Lenses') },
        { type: 'heading', attrs: { level: 3 }, content: text('Eyepiece') },
        { type: 'paragraph', content: text('The eyepiece is nearest the eye.') },
        { type: 'heading', attrs: { level: 2 }, content: text('Light') },
        {
          type: 'table',
          content: [
            { type: 'tableRow', content: [cell('tableHeader', 'Part'), cell('tableHeader', 'Job')] },
            { type: 'tableRow', content: [cell('tableHeader', 'Stage'), cell('tableCell', 'Holds the slide')] },
          ],
        },
        { type: 'image', attrs: { mediaKey: 'gone.png', alt: 'A labelled light microscope', caption: '' } },
        { type: 'question', attrs: { kind: 'SHORT', prompt: 'What holds the slide?', options: [], answer: 'The stage', hint: null, feedback: null } },
      ],
    };
    mockApi({
      ...routes(data),
      'GET /api/lessons/subtopics/n-s01/sections/s-learn': () =>
        jsonResponse(lessons(data, 's-learn', { t1: { versionNumber: 1, status: 'PUBLISHED', publishedAt: null, body } })),
    });
    renderRoute(url);
    const topic = await screen.findByRole('article', { name: 'Core Explanation' });
    const contents = topic.querySelector('details') as HTMLElement;
    const links = within(contents).getAllByRole('link', { hidden: true });
    expect(links.map((l) => l.textContent)).toEqual(['Lenses', 'Eyepiece', 'Light']);
    const light = within(topic).getByRole('heading', { level: 4, name: 'Light' });
    expect(links[2]).toHaveAttribute('href', `#${light.id}`);
    expect(within(topic).getByRole('columnheader', { name: 'Part' })).toBeInTheDocument();
    expect(within(topic).getByRole('rowheader', { name: 'Stage' })).toBeInTheDocument();
    expect(within(topic).getByText(/It shows: A labelled light microscope/)).toBeInTheDocument();
    // Nested lesson headings collapse their own sections without hiding neighbouring sections.
    const lenses = within(topic).getByRole('button', { name: 'Toggle section: Lenses' });
    const eyepiece = within(topic).getByRole('button', { name: 'Toggle section: Eyepiece' });
    expect(lenses).toHaveAttribute('aria-expanded', 'true');
    expect(eyepiece).toHaveAttribute('aria-expanded', 'true');
    await userEvent.click(eyepiece);
    expect(eyepiece).toHaveAttribute('aria-expanded', 'false');
    expect(within(topic).getByText('The eyepiece is nearest the eye.')).not.toBeVisible();
    await userEvent.click(lenses);
    expect(lenses).toHaveAttribute('aria-expanded', 'false');
    expect(within(topic).queryByRole('heading', { name: 'Eyepiece' })).toBeNull();
    expect(light).toBeVisible();
    // A contents link reopens both the target and collapsed ancestor before jumping there.
    const summary = contents.querySelector('summary');
    if (!summary) throw new Error('Missing lesson contents summary');
    await userEvent.click(summary);
    await userEvent.click(within(contents).getByRole('link', { name: 'Eyepiece' }));
    expect(lenses).toHaveAttribute('aria-expanded', 'true');
    expect(eyepiece).toHaveAttribute('aria-expanded', 'true');
    expect(within(topic).getByText('The eyepiece is nearest the eye.')).toBeVisible();
    await userEvent.keyboard('{Tab}');
    // The question title collapses and reopens its controls. The answer stays hidden until asked for.
    const title = within(topic).getByRole('button', { name: 'Question: What holds the slide?' });
    expect(title).toHaveAttribute('aria-expanded', 'true');
    await userEvent.click(title);
    expect(title).toHaveAttribute('aria-expanded', 'false');
    expect(within(topic).queryByRole('button', { name: 'Show answer' })).not.toBeInTheDocument();
    await userEvent.click(title);
    expect(title).toHaveAttribute('aria-expanded', 'true');
    expect(within(topic).queryByText('The stage')).toBeNull();
    await userEvent.click(within(topic).getByRole('button', { name: 'Show answer' }));
    expect(within(topic).getByText('The stage')).toBeInTheDocument();
  });

  it('says when the plan couldn’t be checked', async () => {
    mockApi(routes(page({ access: 'LOCKED', reason: 'UNAVAILABLE' })));
    renderRoute(url);
    expect(await screen.findByText('We couldn’t check your plan just now')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'View eligible plans' })).toBeNull();
  });

  it('asks a visitor to sign in, and says when a lesson isn’t available', async () => {
    mockApi({
      'GET /api/categories': () => jsonResponse([categoryNursing, cambridge]),
      'GET /api/lessons/categories': () => jsonResponse([{ categoryId: 'c-cam' }]),
    });
    renderRoute(url);
    expect(await screen.findByRole('heading', { level: 1, name: 'Sign in to read lessons' })).toBeInTheDocument();
    clearSession();
    vi.unstubAllGlobals();

    mockApi(routes(null, 404));
    renderRoute('/learn/cambridge/chapters/n-c01/subtopics/n-s01');
    expect(await screen.findByRole('heading', { level: 1, name: 'This lesson isn’t available' })).toBeInTheDocument();
  });

  const tree = {
    categoryId: 'c-cam',
    levels,
    nodes: [
      node('n-bio', null, 0, 'Biology'),
      node('n-c01', 'n-bio', 1, 'Cell structure', true),
      node('n-c02', 'n-bio', 1, 'Molecules', false),
    ],
  };
  const categoryRoutes = (paid: boolean) => ({
    ...signedIn(),
    'GET /api/categories': () => jsonResponse([categoryNursing, cambridge]),
    'GET /api/lessons/categories': () => jsonResponse([{ categoryId: 'c-cam' }]),
    'GET /api/lessons/categories/c-cam': () => jsonResponse(tree),
    'GET /api/lessons/categories/c-cam/access': () =>
      jsonResponse({ categoryId: 'c-cam', paidChapters: paid, reason: paid ? null : 'NO_PLAN', until: null }),
  });

  it('marks paid chapters for a student without a plan', async () => {
    mockApi(categoryRoutes(false));
    renderRoute('/learn/cambridge');
    const chapters = await screen.findByRole('list', { name: 'Chapters' });
    await waitFor(() => expect(within(chapters).getByRole('link', { name: /Molecules/ })).toHaveTextContent('Plan required'));
    expect(within(chapters).getByRole('link', { name: /Cell structure/ })).not.toHaveTextContent('Plan required');
  });

  it('drops the mark once the student’s plan opens the category', async () => {
    const fetchMock = mockApi(categoryRoutes(true));
    renderRoute('/learn/cambridge');
    const chapters = await screen.findByRole('list', { name: 'Chapters' });
    await waitFor(() =>
      expect(
        fetchMock.mock.calls.some(([input]) => String(input instanceof Request ? input.url : input).includes('/access')),
      ).toBe(true),
    );
    await waitFor(() => expect(within(chapters).getByRole('link', { name: /Molecules/ })).not.toHaveTextContent('Plan required'));
  });
});
