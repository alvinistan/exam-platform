import { screen, waitFor, within } from '@testing-library/react';
import { jsonResponse, mockApi, renderRoute } from '@/test/render';
import { categoryNursing } from '@/test/fixtures';
import { DEFAULT_APPEARANCE } from '@/features/appearance/theme';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const cambridge = {
  id: 'c-cam',
  name: 'Cambridge',
  slug: 'cambridge',
  description: 'AS & A Level',
  displayOrder: 2,
  examCount: 3,
};
const levels = [
  { depth: 0, key: 'subject', name: 'Subject', pluralName: 'Subjects', chapter: false, sections: false },
  { depth: 1, key: 'chapter', name: 'Chapter', pluralName: 'Chapters', chapter: true, sections: false },
  { depth: 2, key: 'subtopic', name: 'Subtopic', pluralName: 'Subtopics', chapter: false, sections: true },
];
const node = (
  id: string,
  parentId: string | null,
  depth: number,
  title: string,
  position: number,
  free: boolean | null = null,
) => ({
  id,
  parentId,
  depth,
  title,
  slug: title.toLowerCase().replace(/\s+/g, '-'),
  description: null,
  position,
  externalId: null,
  free,
});
const biology = node('n-bio', null, 0, 'Biology', 0);
const cells = node('n-c01', 'n-bio', 1, 'Cell structure', 0, true);
const molecules = node('n-c02', 'n-bio', 1, 'Biological molecules', 1, false);

describe('Learn area', () => {
  it('says so when nothing is published', async () => {
    mockApi({
      'GET /api/lessons/categories': () => jsonResponse([]),
      'GET /api/categories': () => jsonResponse([categoryNursing, cambridge]),
    });
    renderRoute('/learn');
    expect(await screen.findByRole('heading', { name: 'Courses are not available yet' })).toBeInTheDocument();
  });

  it('lists courses, not boards, under Courses in the navbar', async () => {
    mockApi({
      'GET /api/lessons/categories': () => jsonResponse([{ categoryId: 'c-cam', sections: [] }]),
      'GET /api/categories': () => jsonResponse([categoryNursing, cambridge]),
      'GET /api/lessons/categories/c-cam': () =>
        jsonResponse({ categoryId: 'c-cam', levels, nodes: [biology, cells, molecules] }),
    });
    renderRoute('/learn');
    expect(await screen.findByRole('link', { name: 'View course: Cambridge Biology' })).toHaveAttribute('href', '/learn/cambridge');
    expect(screen.getByText('2 chapters, 1 free to start with')).toBeInTheDocument();
    expect(screen.queryByText('Nursing')).toBeNull();
    const main = screen.getByRole('navigation', { name: 'Main' });
    expect(within(main).getByRole('link', { name: 'Courses' })).toHaveAttribute('href', '/learn');
  });

  it('shows a course’s chapters with the free ones marked', async () => {
    mockApi({
      'GET /api/lessons/categories': () => jsonResponse([{ categoryId: 'c-cam' }]),
      'GET /api/categories': () => jsonResponse([cambridge]),
      'GET /api/lessons/categories/c-cam': () =>
        jsonResponse({ categoryId: 'c-cam', levels, nodes: [biology, cells, molecules] }),
    });
    renderRoute('/learn/cambridge');
    expect(await screen.findByRole('heading', { level: 1, name: 'Cambridge Biology' })).toBeInTheDocument();
    const chapters = screen.getByRole('list', { name: 'Chapters' });
    const links = within(chapters).getAllByRole('link');
    expect(links.map((l) => l.textContent)).toEqual(['1.Cell structureFree', '2.Biological molecules Plan required']);
    expect(links[0]).toHaveAttribute('href', '/learn/cambridge/chapters/n-c01');
  });

  it('shows a chapter with the sidebar, its place in the course and its topics', async () => {
    mockApi({
      'GET /api/lessons/categories': () =>
        jsonResponse([
          {
            categoryId: 'c-cam',
            sections: [
              { id: 'x1', key: 'learn', name: 'Learn', description: 'The ideas, step by step.', iconKey: 'book-open' },
              { id: 'x2', key: 'memory-booster', name: 'Memory Booster', description: null, iconKey: 'brain' },
            ],
          },
        ]),
      'GET /api/categories': () => jsonResponse([cambridge]),
      'GET /api/lessons/categories/c-cam': () =>
        jsonResponse({ categoryId: 'c-cam', levels, nodes: [biology, cells, molecules] }),
      'GET /api/lessons/chapters/n-c01': () =>
        jsonResponse({
          categoryId: 'c-cam',
          levels,
          path: [biology],
          chapter: cells,
          nodes: [node('s1', 'n-c01', 2, 'Microscopes', 0), node('s2', 'n-c01', 2, 'Magnification', 1)],
        }),
    });
    renderRoute('/learn/cambridge/chapters/n-c01');
    expect(await screen.findByRole('heading', { level: 1, name: 'Cell structure' })).toBeInTheDocument();
    await waitFor(() =>
      expect(screen.getByRole('navigation', { name: 'Breadcrumb' })).toHaveTextContent('Courses / Cambridge Biology / Cell structure'),
    );
    expect(screen.getByText('Chapter 1')).toBeInTheDocument();
    const list = screen.getByRole('region', { name: 'Topics in this chapter' });
    expect(list).toHaveTextContent('MicroscopesMagnification');
    // no chapter-wide resource cards: they only ever opened the first topic
    expect(screen.queryByRole('link', { name: /Memory Booster/ })).toBeNull();
    // the sidebar: overview, chapters under their subject, and the open chapter's subtopics
    const side = screen.getByRole('navigation', { name: 'Chapters and lessons' });
    expect(within(side).getByRole('link', { name: 'Overview' })).toHaveAttribute('href', '/learn/cambridge');
    expect(await within(side).findByRole('link', { name: /Cell structure/ })).toHaveAttribute('aria-current', 'page');
    expect(within(side).getByRole('link', { name: /Biological molecules/ })).toHaveAttribute(
      'href',
      '/learn/cambridge/chapters/n-c02',
    );
    expect(within(side).getByRole('link', { name: 'Magnification' })).toHaveAttribute(
      'href',
      '/learn/cambridge/chapters/n-c01/subtopics/s2',
    );
  });

  const chemistry = node('n-chem', null, 0, 'Chemistry', 1);
  const atoms = node('n-a01', 'n-chem', 1, 'C01 - Atomic structure', 0, true);
  const twoCourses = {
    'GET /api/lessons/categories': () => jsonResponse([{ categoryId: 'c-cam', sections: [] }]),
    'GET /api/categories': () => jsonResponse([cambridge]),
    'GET /api/lessons/categories/c-cam': () =>
      jsonResponse({ categoryId: 'c-cam', levels, nodes: [biology, cells, molecules, chemistry, atoms] }),
  };

  it('gives each of a board’s courses its own card and address', async () => {
    mockApi(twoCourses);
    renderRoute('/learn');
    expect(await screen.findByRole('link', { name: 'View course: Cambridge Biology' })).toHaveAttribute('href', '/learn/cambridge?course=n-bio');
    expect(screen.getByRole('link', { name: 'View course: Cambridge Chemistry' })).toHaveAttribute('href', '/learn/cambridge?course=n-chem');
  });

  it('shows one course by ?course=, and every course at the board’s old address', async () => {
    mockApi(twoCourses);
    const { unmount } = renderRoute('/learn/cambridge?course=n-chem');
    expect(await screen.findByRole('heading', { level: 1, name: 'Cambridge Chemistry' })).toBeInTheDocument();
    // the content team's code is left out of what students read
    expect(within(screen.getByRole('list', { name: 'Chapters' })).getAllByRole('link').map((l) => l.textContent)).toEqual(['1.Atomic structureFree']);
    unmount();
    renderRoute('/learn/cambridge');
    expect(await screen.findByRole('region', { name: 'Cambridge Biology' })).toBeInTheDocument();
    expect(screen.getByRole('region', { name: 'Cambridge Chemistry' })).toBeInTheDocument();
  });

  it('keeps the courses that loaded when another board fails', async () => {
    mockApi({
      ...twoCourses,
      'GET /api/categories': () => jsonResponse([cambridge, categoryNursing]),
      'GET /api/lessons/categories': () => jsonResponse([{ categoryId: 'c-cam' }, { categoryId: categoryNursing.id }]),
    });
    renderRoute('/learn');
    expect(await screen.findByText('Some courses didn’t load')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'View course: Cambridge Biology' })).toBeInTheDocument();
  });

  it('says when a chapter isn’t available', async () => {
    mockApi({
      'GET /api/lessons/categories': () => jsonResponse([]),
      'GET /api/categories': () => jsonResponse([cambridge]),
    });
    renderRoute('/learn/cambridge/chapters/missing');
    expect(await screen.findByRole('heading', { level: 1, name: 'This chapter isn’t available' })).toBeInTheDocument();
  });
});

describe('chapter layout from Admin → Appearance', () => {
  it('shows the same chapters as cards', async () => {
    mockApi({
      'GET /api/appearance': () => jsonResponse({ ...DEFAULT_APPEARANCE, chapterLayout: 'CARDS', version: 2 }),
      'GET /api/lessons/categories': () => jsonResponse([{ categoryId: 'c-cam', sections: [] }]),
      'GET /api/categories': () => jsonResponse([cambridge]),
      'GET /api/lessons/categories/c-cam': () => jsonResponse({ categoryId: 'c-cam', levels, nodes: [biology, cells, molecules] }),
    });
    renderRoute('/learn/cambridge');
    const list = await screen.findByRole('list', { name: 'Chapters' });
    await waitFor(() => expect(list).toHaveClass('grid'));
    expect(within(list).getAllByRole('link')).toHaveLength(2);
    localStorage.clear();
  });
});
