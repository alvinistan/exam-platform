import { screen, within } from '@testing-library/react';
import { jsonResponse, mockApi, renderRoute } from '@/test/render';
import { categoryNursing } from '@/test/fixtures';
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
  it('hides the Learn link and says so when nothing is published', async () => {
    mockApi({
      'GET /api/lessons/categories': () => jsonResponse([]),
      'GET /api/categories': () => jsonResponse([categoryNursing, cambridge]),
    });
    renderRoute('/learn');
    expect(await screen.findByRole('heading', { name: 'No lessons yet' })).toBeInTheDocument();
    expect(within(screen.getByRole('navigation', { name: 'Main' })).queryByRole('link', { name: 'Learn' })).toBeNull();
  });

  it('lists categories with lessons and shows the Learn link', async () => {
    mockApi({
      'GET /api/lessons/categories': () => jsonResponse([{ categoryId: 'c-cam' }]),
      'GET /api/categories': () => jsonResponse([categoryNursing, cambridge]),
    });
    renderRoute('/learn');
    const card = await screen.findByRole('link', { name: /Cambridge/ });
    expect(card).toHaveAttribute('href', '/learn/cambridge');
    expect(screen.queryByText('Nursing')).toBeNull();
    expect(within(screen.getByRole('navigation', { name: 'Main' })).getByRole('link', { name: 'Learn' })).toHaveAttribute(
      'href',
      '/learn',
    );
  });

  it('shows a category’s subjects and chapters with the free ones marked', async () => {
    mockApi({
      'GET /api/lessons/categories': () => jsonResponse([{ categoryId: 'c-cam' }]),
      'GET /api/categories': () => jsonResponse([cambridge]),
      'GET /api/lessons/categories/c-cam': () =>
        jsonResponse({ categoryId: 'c-cam', levels, nodes: [biology, cells, molecules] }),
    });
    renderRoute('/learn/cambridge');
    expect(await screen.findByRole('heading', { level: 1, name: 'Cambridge' })).toBeInTheDocument();
    const subject = screen.getByRole('region', { name: 'Biology' });
    const chapters = within(subject).getByRole('list', { name: 'Chapters' });
    const links = within(chapters).getAllByRole('link');
    expect(links.map((l) => l.textContent)).toEqual(['1Cell structureFree', '2Biological molecules With a plan']);
    expect(links[0]).toHaveAttribute('href', '/learn/cambridge/chapters/n-c01');
  });

  it('shows a chapter with its subtopics', async () => {
    mockApi({
      'GET /api/lessons/categories': () => jsonResponse([{ categoryId: 'c-cam' }]),
      'GET /api/categories': () => jsonResponse([cambridge]),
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
    expect(screen.getByRole('navigation', { name: 'Breadcrumb' })).toHaveTextContent('Learn / Cambridge / Biology');
    expect(screen.getByText('Free')).toBeInTheDocument();
    const list = screen.getByRole('heading', { name: 'Subtopics' }).parentElement;
    expect(list).toHaveTextContent('MicroscopesMagnification');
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
