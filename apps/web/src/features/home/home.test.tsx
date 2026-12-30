import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { categoryIt, categoryNursing, examSummary } from '@/test/fixtures';
import { applyTheme, DEFAULT_APPEARANCE } from '@/features/appearance/theme';
import { jsonResponse, mockApi, renderRoute } from '@/test/render';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
  localStorage.clear();
  applyTheme(DEFAULT_APPEARANCE);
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
      nodes: subjects.flatMap((s) => [node(s, null, 0, s), node(`${s}-1`, s, 1, '1. First chapter')]),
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
    // the three types are explained before there is an exam, and say that they aren't open
    const types = screen.getByRole('region', { name: 'Three types of exam' });
    expect(within(types).getAllByRole('heading', { level: 3 }).map((h) => h.textContent)).toEqual([
      'Topic Practice',
      'Timed Mock Exam',
      'Adaptive Practice',
    ]);
    expect(within(types).getAllByText('Not open yet')).toHaveLength(3);
    const steps = within(screen.getByRole('region', { name: 'How it works' })).getAllByRole('listitem');
    expect(steps).toHaveLength(2);
  });

  it('offers the list once there are several courses', async () => {
    mockApi({ ...courses('Biology', 'Chemistry'), ...exams() });
    renderRoute('/');
    expect(await screen.findByRole('link', { name: 'Explore courses' })).toHaveAttribute('href', '/learn');
    const topics = screen.getByRole('region', { name: 'Learning topics' });
    expect(within(topics).getByRole('heading', { level: 3, name: 'Nursing Biology' })).toBeInTheDocument();
    await userEvent.click(within(topics).getByRole('button', { name: 'Chemistry' }));
    expect(within(topics).getByRole('heading', { level: 3, name: 'Nursing Chemistry' })).toBeInTheDocument();
    expect(within(topics).getByRole('link', { name: 'First chapter' })).toHaveAttribute('href', '/learn/nursing/chapters/Chemistry-1');
  });

  it('adds a category to choose from as soon as a second one has chapters', async () => {
    mockApi({
      ...courses('Biology'),
      ...exams(),
      'GET /api/categories': () => jsonResponse([categoryNursing, categoryIt]),
      'GET /api/lessons/categories': () =>
        jsonResponse([
          { categoryId: categoryNursing.id, sections: [] },
          { categoryId: categoryIt.id, sections: [] },
        ]),
      [`GET /api/lessons/categories/${categoryIt.id}`]: () =>
        jsonResponse({ categoryId: categoryIt.id, levels, nodes: [node('Net', null, 0, 'Networks'), node('n1', 'Net', 1, 'Routing')] }),
    });
    renderRoute('/');
    const topics = await screen.findByRole('region', { name: 'Learning topics' });
    const picker = within(topics).getByRole('group', { name: 'Category' });
    expect(within(picker).getAllByRole('button')).toHaveLength(2);
    await userEvent.click(within(picker).getByRole('button', { name: categoryIt.name }));
    expect(within(topics).getByRole('link', { name: 'Routing' })).toBeInTheDocument();
    expect(within(topics).queryByRole('link', { name: 'First chapter' })).toBeNull();
  });

  it('marks the types that no published exam offers', async () => {
    mockApi({ ...courses('Biology'), ...exams(examSummary({ modes: ['PRACTICE'] })) });
    renderRoute('/');
    const modes = await screen.findByRole('region', { name: 'Three types of exam' });
    const open = within(modes)
      .getAllByRole('listitem')
      .filter((li) => !within(li).queryByText('Not open yet'));
    expect(open.map((li) => within(li).getByRole('heading', { level: 3 }).textContent)).toEqual(['Topic Practice']);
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

  it('shows real reviews and the number of students once the server gives one', async () => {
    mockApi({
      ...courses('Biology'),
      ...exams(),
      'GET /api/users/total': () => jsonResponse({ students: 14 }),
      'GET /api/appearance': () => jsonResponse({ ...DEFAULT_APPEARANCE, version: 2, homeColor: '#6432d9', earlierStudents: 67 }),
      'GET /api/reviews': () => jsonResponse([{ id: 'r1', name: 'Test name', about: 'Test', body: 'Test review text.', rating: 4 }]),
    });
    renderRoute('/');
    const reviews = await screen.findByRole('region', { name: 'What students say' });
    expect(within(reviews).getByText('Test review text.')).toBeInTheDocument();
    expect(within(reviews).getByRole('img', { name: '4 out of 5 stars' })).toBeInTheDocument();
    const numbers = await screen.findByRole('region', { name: 'Edubito in numbers' });
    await waitFor(() => expect(numbers).toHaveTextContent(/81\+.*students/));
    expect(document.documentElement.style.getPropertyValue('--home-color')).toBe('#6432d9');
  });

  it('leaves reviews and the number of students out while there are none', async () => {
    mockApi({
      ...courses('Biology'),
      ...exams(),
      'GET /api/users/total': () => jsonResponse({ students: 66 }),
      'GET /api/reviews': () => jsonResponse([]),
    });
    renderRoute('/');
    const numbers = await screen.findByRole('region', { name: 'Edubito in numbers' });
    expect(numbers).toHaveTextContent('chapter');
    expect(numbers).not.toHaveTextContent('student');
    expect(screen.queryByRole('region', { name: 'What students say' })).toBeNull();
  });

  it('asks for the newest exams and shows five of them', async () => {
    const items = Array.from({ length: 7 }, (_, i) => examSummary({ id: `e${i}`, slug: `exam-${i}`, title: `Exam ${i}` }));
    let asked = '';
    mockApi({
      ...courses('Biology'),
      'GET /api/exams': ({ url }) => {
        asked += url.search;
        return jsonResponse({ items, page: { number: 0, size: 10, totalElements: 7, totalPages: 1 } });
      },
    });
    renderRoute('/');
    const latest = await screen.findByRole('region', { name: 'Latest exams' });
    expect(within(latest).getAllByRole('heading', { level: 3 }).map((h) => h.textContent)).toEqual([0, 1, 2, 3, 4].map((n) => `Exam ${n}`));
    expect(within(latest).getByRole('link', { name: 'See all 7 exams' })).toBeInTheDocument();
    expect(asked).toContain('newest=true');
  });

  it('lists the chapters without repeating a number that is in the title', async () => {
    mockApi({ ...courses('Biology'), ...exams() });
    renderRoute('/');
    const topics = await screen.findByRole('region', { name: 'Learning topics' });
    expect(within(topics).getByRole('link', { name: 'First chapter' })).toHaveAttribute('href', '/learn/nursing/chapters/Biology-1');
  });

  it('shows AS and A Level as two cards of one subject', async () => {
    mockApi({
      ...courses('Biology'),
      ...exams(),
      [`GET /api/lessons/categories/${categoryNursing.id}`]: () =>
        jsonResponse({
          categoryId: categoryNursing.id,
          levels: [
            { ...levels[0] },
            { depth: 1, key: 'level', name: 'Level', pluralName: 'Levels', chapter: false, sections: false, part: true },
            { ...levels[1], depth: 2 },
          ],
          nodes: [
            node('b', null, 0, 'Biology'),
            node('as', 'b', 1, 'AS Level'),
            node('c1', 'as', 2, '1. Cells'),
            node('a', 'b', 1, 'A Level'),
            node('c2', 'a', 2, '2. Energy'),
          ],
        }),
    });
    renderRoute('/');
    // one subject, so its page opens by name
    expect(await screen.findByRole('link', { name: 'Explore Biology' })).toHaveAttribute('href', '/learn/nursing');
    const topics = screen.getByRole('region', { name: 'Learning topics' });
    const cards = within(topics).getByRole('group', { name: 'Nursing Biology' });
    expect(within(cards).getAllByRole('button')).toHaveLength(2);
    expect(within(topics).getByRole('link', { name: 'Cells' })).toBeInTheDocument();
    await userEvent.click(within(cards).getByRole('button', { name: /^A Level/ }));
    const energy = within(topics).getByRole('link', { name: 'Energy' });
    expect(energy.closest('li')).toHaveTextContent('2');
    expect(within(topics).queryByRole('link', { name: 'Cells' })).toBeNull();
  });
});
