import { screen, waitFor, within } from '@testing-library/react';
import { categoryNursing, examSummary } from '@/test/fixtures';
import { jsonResponse, mockApi, renderRoute } from '@/test/render';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const levels = [
  { depth: 0, key: 'subject', name: 'Subject', pluralName: 'Subjects', chapter: false, sections: false },
  { depth: 1, key: 'chapter', name: 'Chapter', pluralName: 'Chapters', chapter: true, sections: false },
];
const node = (id: string, parentId: string | null, depth: number, title: string) => ({
  id, parentId, depth, title, slug: id, description: null, position: 0, externalId: null, free: depth === 1 ? true : null,
});
const courses = (...subjects: string[]) => ({
  'GET /api/categories': () => jsonResponse([categoryNursing]),
  'GET /api/lessons/categories': () => jsonResponse([{ categoryId: categoryNursing.id, sections: [] }]),
  [`GET /api/lessons/categories/${categoryNursing.id}`]: () =>
    jsonResponse({
      categoryId: categoryNursing.id,
      levels,
      nodes: subjects.flatMap((s) => [node(s, null, 0, s), node(`${s}-1`, s, 1, 'First chapter')]),
    }),
});
const exams = (...items: unknown[]) => ({
  'GET /api/exams': () => jsonResponse({ items, page: { number: 0, size: 10, totalElements: items.length, totalPages: 1 } }),
});

describe('public home page', () => {
  it('leads to the one course by name, with nothing about practice while no exam is published', async () => {
    mockApi({ ...courses('Biology'), ...exams() });
    renderRoute('/');
    expect(await screen.findByRole('link', { name: 'Explore Biology' })).toHaveAttribute('href', '/learn/nursing');
    expect(screen.getByRole('link', { name: 'View course: Nursing Biology' })).toBeInTheDocument();
    expect(screen.queryByText(/exam-style questions/)).toBeNull();
    expect(screen.queryByRole('link', { name: 'Practise questions' })).toBeNull();
    expect(screen.queryByRole('heading', { name: 'Choose how to practise' })).toBeNull();
    const steps = within(screen.getByRole('region', { name: 'How it works' })).getAllByRole('listitem');
    expect(steps).toHaveLength(2);
  });

  it('offers the list once there are several courses', async () => {
    mockApi({ ...courses('Biology', 'Chemistry'), ...exams() });
    renderRoute('/');
    expect(await screen.findByRole('link', { name: 'Explore courses' })).toHaveAttribute('href', '/learn');
    expect(within(screen.getByRole('region', { name: 'Available courses' })).getAllByRole('link')).toHaveLength(2);
  });

  it('shows only the modes published exams offer', async () => {
    mockApi({ ...courses('Biology'), ...exams(examSummary({ modes: ['PRACTICE'] })) });
    renderRoute('/');
    const modes = await screen.findByRole('region', { name: 'Choose how to practise' });
    expect(within(modes).getAllByRole('heading', { level: 3 }).map((h) => h.textContent)).toEqual(['Topic Practice']);
    expect(await screen.findByRole('link', { name: 'Practise questions' })).toHaveAttribute('href', '/exams');
  });

  it('moves to "How it works" from the header link’s address', async () => {
    const scroll = vi.fn();
    Element.prototype.scrollIntoView = scroll;
    mockApi({ ...courses('Biology'), ...exams() });
    renderRoute('/#how-it-works');
    await waitFor(() => expect(scroll).toHaveBeenCalled());
    expect(screen.getByRole('region', { name: 'How it works' })).toHaveFocus();
    expect(screen.getByRole('link', { name: 'How it works' })).toHaveAttribute('href', '/#how-it-works');
  });
});
