import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { applyTheme, DEFAULT_APPEARANCE, type Appearance } from '@/features/appearance/theme';
import { clearSession } from '@/lib/auth/session';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
  localStorage.clear();
  applyTheme(DEFAULT_APPEARANCE);
});

const stored = (overrides: Partial<Appearance> = {}): Appearance => ({ ...DEFAULT_APPEARANCE, version: 1, ...overrides });
const KEY = '0123456789abcdef0123456789abcdef.png';

function server(start = stored()) {
  let now = start;
  return mockApi({
    ...signedIn({ roles: ['ADMIN', 'STUDENT'] }),
    'GET /api/appearance': () => jsonResponse(now),
    'POST /api/admin/catalog/media': () =>
      jsonResponse({ key: KEY, contentType: 'image/png', width: 64, height: 64, url: `/api/media/${KEY}?expires=1&sig=x` }, 201),
    'PUT /api/admin/catalog/appearance': ({ body }) => {
      const input = body as Partial<Appearance>;
      now = { ...now, ...input, logoUrl: input.logoKey ? `/api/media/${KEY}?expires=2&sig=y` : null, version: now.version + 1 };
      return jsonResponse(now);
    },
  });
}

describe('Admin → Appearance', () => {
  it('tries a colour in the preview and changes the site only when saved', async () => {
    const fetchMock = server();
    renderRoute('/admin/appearance');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('radio', { name: 'Navy' }));
    await user.click(screen.getByRole('radio', { name: 'Pill' }));
    expect(screen.getByRole('region', { name: 'Preview' }).style.getPropertyValue('--color-primary')).toBe('#1e3a8a');
    expect(document.documentElement.style.getPropertyValue('--color-primary')).toBe('');

    await user.click(screen.getByRole('button', { name: 'Save appearance' }));
    expect(await screen.findByText(/^Saved\./)).toBeInTheDocument();
    await waitFor(() => expect(document.documentElement.style.getPropertyValue('--color-primary')).toBe('#1e3a8a'));
    const put = fetchMock.mock.calls.find((c) => c[1]?.method === 'PUT');
    expect(new Headers(put?.[1]?.headers).get('If-Match')).toBe('"1"');
    expect(JSON.parse(put?.[1]?.body as string)).toEqual({
      primaryColor: '#1e3a8a',
      buttonShape: 'PILL',
      pageWidth: 'STANDARD',
      chapterLayout: 'LIST',
      homeLayout: 'SPLIT',
      homeColor: null,
      earlierStudents: 0,
      logoKey: null,
      showName: true,
    });
  });

  it('won’t save a colour white text can’t be read on', async () => {
    server();
    renderRoute('/admin/appearance');
    const user = userEvent.setup();
    const hex = await screen.findByLabelText('Your own colour');
    await user.clear(hex);
    await user.type(hex, '#17d2fc');
    expect(screen.getByText('Too light for white button text. Choose a darker colour.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save appearance' })).toBeDisabled();
    await user.clear(hex);
    await user.type(hex, 'blue');
    expect(screen.getByText('Enter a colour like #0a52d6.')).toBeInTheDocument();
  });

  it('puts an uploaded logo in the header, with or without the name', async () => {
    server();
    renderRoute('/admin/appearance');
    const user = userEvent.setup();
    const name = await screen.findByRole('checkbox', { name: /Show the name Edubito/ });
    expect(name).toBeDisabled();
    await user.upload(screen.getByLabelText('Upload a logo'), new File(['x'], 'logo.png', { type: 'image/png' }));
    await waitFor(() => expect(name).toBeEnabled());
    await user.click(name);
    await user.click(screen.getByRole('button', { name: 'Save appearance' }));
    await screen.findByText(/^Saved\./);
    const home = within(screen.getByRole('banner')).getByRole('link', { name: 'Edubito' });
    expect(within(home).getByRole('img', { name: 'Edubito' })).toHaveAttribute('src', `/api/media/${KEY}?expires=2&sig=y`);
  });

  it('is for administrators only', async () => {
    mockApi({ ...signedIn(), 'GET /api/appearance': () => jsonResponse(stored()) });
    renderRoute('/admin/appearance');
    expect(await screen.findByRole('heading', { name: "You don't have access to this page" })).toBeInTheDocument();
  });

  it('gives the home page its own colour and saves the students taught before', async () => {
    const fetchMock = server();
    renderRoute('/admin/appearance');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('checkbox', { name: /Use the main colour on the home page/ }));
    await user.click(screen.getByRole('button', { name: 'Violet' }));
    expect(screen.getByRole('region', { name: 'Preview' }).style.getPropertyValue('--home-color')).toBe('#6432d9');
    const students = screen.getByLabelText(/Students you taught before/);
    await user.clear(students);
    await user.type(students, '120');
    await user.click(screen.getByRole('button', { name: 'Save appearance' }));
    expect(await screen.findByText(/^Saved\./)).toBeInTheDocument();
    const put = fetchMock.mock.calls.find((c) => c[1]?.method === 'PUT');
    expect(JSON.parse(String(put?.[1]?.body))).toMatchObject({ homeColor: '#6432d9', earlierStudents: 120, primaryColor: '#0b3efb' });
  });
});
