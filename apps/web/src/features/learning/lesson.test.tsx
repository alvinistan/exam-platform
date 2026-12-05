import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { categoryNursing } from '@/test/fixtures';
import { clearSession } from '@/lib/auth/session';
import type { SubtopicPage } from './api';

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
    ...overrides,
  };
}

function routes(data: SubtopicPage | null, status = 200) {
  return {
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
      'Learn / Cambridge / Biology / Cell structure',
    );
    const index = screen.getByRole('navigation', { name: 'Sections' });
    expect(
      within(index)
        .getAllByRole('link')
        .map((a) => a.getAttribute('href')),
    ).toEqual(['#section-learn', '#section-memory-booster', '#section-exam-practice']);
    const learn = screen.getByRole('region', { name: 'Learn' });
    expect(within(learn).getByRole('heading', { level: 3, name: 'Core Explanation' })).toBeInTheDocument();
    expect(within(learn).getByText('How light microscopes work.')).toBeInTheDocument();
    expect(
      within(screen.getByRole('region', { name: 'Exam Practice' })).getByText('No topics in this section yet.'),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Next\s*Organelles/ })).toHaveAttribute(
      'href',
      '/learn/cambridge/chapters/n-c01/subtopics/n-s02',
    );
    expect(screen.queryByText(/included with a plan/)).toBeNull();
  });

  it('opens and closes sections with buttons and the keyboard (Accordion, one at a time)', async () => {
    mockApi(routes(page({ display: { mode: 'ACCORDION', accordionSingleOpen: true, defaultExpandedSectionId: 's-mem' } })));
    renderRoute(url);
    const learn = await screen.findByRole('button', { name: /^Learn/ });
    const memory = screen.getByRole('button', { name: /^Memory Booster/ });
    const exam = screen.getByRole('button', { name: /^Exam Practice/ });
    // the chosen section starts open
    expect(memory).toHaveAttribute('aria-expanded', 'true');
    expect(learn).toHaveAttribute('aria-expanded', 'false');
    expect(learn).toHaveAttribute('aria-controls', 'accordion-learn-panel');
    expect(screen.getByText('Quick recall')).toBeVisible();

    await userEvent.click(learn);
    expect(learn).toHaveAttribute('aria-expanded', 'true');
    expect(memory).toHaveAttribute('aria-expanded', 'false'); // one at a time
    expect(screen.getByRole('heading', { level: 3, name: 'Core Explanation' })).toBeInTheDocument();

    learn.focus();
    await userEvent.keyboard('{ArrowDown}');
    expect(memory).toHaveFocus();
    await userEvent.keyboard('{End}');
    expect(exam).toHaveFocus();
    await userEvent.keyboard('{ArrowDown}');
    expect(learn).toHaveFocus();
    await userEvent.keyboard('{Enter}');
    expect(learn).toHaveAttribute('aria-expanded', 'false');
  });

  it('lets several sections stay open when the chapter allows it', async () => {
    mockApi(routes(page({ display: { mode: 'ACCORDION', accordionSingleOpen: false, defaultExpandedSectionId: null } })));
    renderRoute(url);
    const learn = await screen.findByRole('button', { name: /^Learn/ });
    expect(learn).toHaveAttribute('aria-expanded', 'true'); // the first by default
    await userEvent.click(screen.getByRole('button', { name: /^Memory Booster/ }));
    expect(learn).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getByRole('button', { name: /^Memory Booster/ })).toHaveAttribute('aria-expanded', 'true');
  });

  it('shows a locked chapter’s titles with a way to a plan, never its content', async () => {
    const locked = page({
      access: 'LOCKED',
      reason: 'NO_PLAN',
      chapter: node('n-c01', 'n-bio', 1, 'Cell structure', false),
      sections: [section('s-learn', 'learn', 'Learn', [{ id: 't1', title: 'Core Explanation', description: null }])],
    });
    mockApi(routes(locked));
    renderRoute(url);
    expect(await screen.findByText('This chapter is included with a plan')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'See plans' })).toHaveAttribute('href', '/plans');
    expect(screen.getByRole('heading', { level: 3, name: 'Locked: Core Explanation' })).toBeInTheDocument();
    expect(screen.queryByText(/being written/)).toBeNull();
  });

  it('says when the plan couldn’t be checked', async () => {
    mockApi(routes(page({ access: 'LOCKED', reason: 'UNAVAILABLE' })));
    renderRoute(url);
    expect(await screen.findByText('We couldn’t check your plan just now')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'See plans' })).toBeNull();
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
    await waitFor(() => expect(within(chapters).getByRole('link', { name: /Molecules/ })).toHaveTextContent('With a plan'));
    expect(within(chapters).getByRole('link', { name: /Cell structure/ })).not.toHaveTextContent('With a plan');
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
    await waitFor(() => expect(within(chapters).getByRole('link', { name: /Molecules/ })).not.toHaveTextContent('With a plan'));
  });
});
