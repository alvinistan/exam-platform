import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const examList = (count: number) => ({ items: [], page: { number: 0, size: 10, totalElements: count, totalPages: count } });
const plansReply = (provider: string, count: number) => ({
  provider,
  testPayments: false,
  plans: Array.from({ length: count }, (_, i) => ({ id: `p${i}` })),
});
const attemptless = { 'GET /api/lessons/categories': () => jsonResponse([]), 'GET /api/categories': () => jsonResponse([]) };

const labels = (name: string) =>
  within(screen.getByRole('navigation', { name }))
    .getAllByRole('link')
    .map((l) => l.textContent);

describe('site navigation', () => {
  it('shows visitors only Courses while there is nothing to practise or buy', async () => {
    mockApi({ 'GET /api/exams': () => jsonResponse(examList(0)), 'GET /api/plans': () => jsonResponse(plansReply('PAYHERE', 0)) });
    renderRoute('/signin');
    await screen.findByRole('button', { name: 'Continue with Google' });
    expect(labels('Main')).toEqual(['Courses']);
    expect(screen.queryByRole('navigation', { name: 'Shortcuts' })).toBeNull();
  });

  it('adds Practice and Pricing once exams are published and plans are on sale', async () => {
    mockApi({ 'GET /api/exams': () => jsonResponse(examList(1)), 'GET /api/plans': () => jsonResponse(plansReply('PAYHERE', 1)) });
    renderRoute('/signin');
    expect(await screen.findByRole('link', { name: 'Practice' })).toHaveAttribute('href', '/exams');
    expect(await screen.findByRole('link', { name: 'Pricing' })).toHaveAttribute('href', '/plans');
  });

  it('keeps Pricing out while the server takes no payments', async () => {
    mockApi({ 'GET /api/exams': () => jsonResponse(examList(1)), 'GET /api/plans': () => jsonResponse(plansReply('NONE', 1)) });
    renderRoute('/signin');
    await screen.findByRole('link', { name: 'Practice' });
    expect(screen.queryByRole('link', { name: 'Pricing' })).toBeNull();
  });

  it('gives signed-in students the same four places in the header and the bottom bar', async () => {
    mockApi({ ...signedIn(), ...attemptless });
    renderRoute('/learn');
    await screen.findByRole('button', { name: /Amaya Perera/ });
    const four = ['Dashboard', 'Courses', 'Practice', 'Progress'];
    expect(labels('Main')).toEqual(four);
    expect(labels('Shortcuts')).toEqual(four);
    await userEvent.click(screen.getByRole('button', { name: /Amaya Perera/ }));
    expect(screen.getByRole('link', { name: 'Saved for revision' })).toHaveAttribute('href', '/learn/saved');
  });

  it('leaves the bottom bar out while a question set is open', async () => {
    mockApi({ ...signedIn(), ...attemptless });
    renderRoute('/attempts/a-1');
    await screen.findByRole('button', { name: /Amaya Perera/ });
    expect(screen.queryByRole('navigation', { name: 'Shortcuts' })).toBeNull();
  });

  it('names the product and the operating company in the footer', () => {
    mockApi({});
    renderRoute('/');
    const footer = screen.getByRole('contentinfo');
    expect(footer).toHaveTextContent('Edubito · Understand more. Remember better.');
    expect(footer).toHaveTextContent(`© ${new Date().getFullYear()} Leenex Labs`);
  });
});
