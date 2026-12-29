import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { mockApi, renderRoute } from '@/test/render';
import { routes } from '@/app/routes';
import { AuthProvider } from '@/lib/auth/AuthProvider';
import { QuestionImage } from '@/features/questions/QuestionImage';

afterEach(() => vi.unstubAllGlobals());

describe('weak connections', () => {
  it('says when the browser is offline, and stops saying it afterwards', async () => {
    mockApi({});
    const online = vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false);
    renderRoute('/signin');
    expect(await screen.findByText(/You’re offline/)).toBeInTheDocument();
    online.mockReturnValue(true);
    act(() => void window.dispatchEvent(new Event('online')));
    expect(screen.queryByText(/You’re offline/)).toBeNull();
  });

  it('keeps the menu and offers a retry when a page can’t be downloaded', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {});
    mockApi({});
    const Broken = () => {
      throw new TypeError('Failed to fetch dynamically imported module');
    };
    const [frame] = routes;
    const children = (frame?.children ?? []).map((r) => (r.path === 'plans' ? { ...r, element: <Broken /> } : r));
    const router = createMemoryRouter([{ ...frame, children } as (typeof routes)[number]], { initialEntries: ['/plans'] });
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <AuthProvider>
          <RouterProvider router={router} />
        </AuthProvider>
      </QueryClientProvider>,
    );
    expect(await screen.findByRole('heading', { name: 'This page didn’t load' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Try again' })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('link', { name: 'Courses' }));
    await waitFor(() => expect(screen.queryByText('This page didn’t load')).toBeNull());
  });

  it('tells the student when a question’s picture is missing, and can load it again', async () => {
    render(<QuestionImage src="/x.png" alt="A leaf in section" className="" retry />);
    act(() => void screen.getByRole('img').dispatchEvent(new Event('error')));
    expect(screen.getByText(/It shows: A leaf in section/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Load the picture again' }));
    expect(screen.getByRole('img', { name: 'A leaf in section' })).toHaveAttribute('src', '/x.png');
  });
});
