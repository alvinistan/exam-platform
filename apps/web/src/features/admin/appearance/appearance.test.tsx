import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { applyTheme, contrast, DEFAULT_APPEARANCE, GRADIENTS, type Appearance } from '@/features/appearance/theme';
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
      homeColorEnd: null,
      homeGradient: 'DIAGONAL',
      homeDarkness: 0,
      homeTint: 0,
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

  it('gives the home page a gradient and saves the students taught before', async () => {
    const fetchMock = server();
    renderRoute('/admin/appearance');
    const user = userEvent.setup();
    expect(await screen.findByRole('button', { name: 'Follow the main colour' })).toHaveAttribute('aria-pressed', 'true');
    await user.click(screen.getByRole('button', { name: 'Violet dusk' }));
    await user.click(screen.getByRole('radio', { name: 'Top to bottom' }));
    fireEvent.change(screen.getByRole('slider', { name: 'Darkness of the bands' }), { target: { value: '50' } });
    fireEvent.change(screen.getByRole('slider', { name: 'Tint behind the rest of the page' }), { target: { value: '8' } });
    expect(screen.getByRole('region', { name: 'Preview' }).style.getPropertyValue('--home-band')).toBe(
      'linear-gradient(180deg, #2e115b, #4f0c27)',
    );
    const students = screen.getByLabelText(/Students you taught before/);
    await user.clear(students);
    await user.type(students, '120');
    await user.click(screen.getByRole('button', { name: 'Save appearance' }));
    expect(await screen.findByText(/^Saved\./)).toBeInTheDocument();
    const put = fetchMock.mock.calls.find((c) => c[1]?.method === 'PUT');
    expect(JSON.parse(String(put?.[1]?.body))).toMatchObject({
      homeColor: '#5b21b6',
      homeColorEnd: '#9d174d',
      homeGradient: 'DOWN',
      homeDarkness: 50,
      homeTint: 8,
      earlierStudents: 120,
      primaryColor: '#0b6e4f',
    });
  });

  it('refuses a gradient colour that hides white text', async () => {
    server();
    renderRoute('/admin/appearance');
    const user = userEvent.setup();
    const second = await screen.findByRole('textbox', { name: /Second colour/ });
    await user.clear(second);
    await user.type(second, '#ffd1a8');
    expect(screen.getByText('Too light for white text.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save appearance' })).toBeDisabled();
  });

  it('offers only ready-made gradients that white text reads well on', () => {
    for (const g of GRADIENTS) for (const c of [g.from, g.to]) expect(contrast(c, '#ffffff'), g.name).toBeGreaterThanOrEqual(5);
  });
});
