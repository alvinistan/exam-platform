import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import * as session from '@/lib/auth/session';

vi.mock('@/lib/auth/session', async (importOriginal) => {
  const actual = await importOriginal<typeof session>();
  return { ...actual, startSignIn: vi.fn(), openPage: vi.fn() };
});

afterEach(() => {
  vi.unstubAllGlobals();
  vi.clearAllMocks();
  session.clearSession();
});

const all = { 'GET /api/auth/options': () => jsonResponse({ google: true, apple: true, password: true }) };
const accepted = () => new Response(null, { status: 202 });
const problem = (status: number, code: string, detail: string, errors?: { field: string; message: string }[]) =>
  jsonResponse({ type: 'about:blank', title: code, status, code, detail, errors }, status);
const calls = (mock: ReturnType<typeof mockApi>, path: string) => mock.mock.calls.filter((c) => c[0] === `/api/auth/password/${path}`);

describe('sign-in page', () => {
  it('opens from the header when there is more than one way', async () => {
    mockApi(all);
    renderRoute('/');
    await userEvent.click(await screen.findByRole('button', { name: 'Sign in' }));
    await waitFor(() => expect(session.openPage).toHaveBeenCalledWith('/signin?returnTo=%2F'));
    expect(session.startSignIn).not.toHaveBeenCalled();
  });

  it('shows only the ways that work', async () => {
    mockApi({ 'GET /api/auth/options': () => jsonResponse({ google: false, apple: true, password: false }) });
    renderRoute('/signin?returnTo=/learn');
    await userEvent.click(await screen.findByRole('button', { name: 'Continue with Apple' }));
    expect(session.startSignIn).toHaveBeenCalledWith('/learn', 'apple');
    expect(screen.queryByRole('button', { name: 'Continue with Google' })).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Password')).not.toBeInTheDocument();
  });

  it('signs in with an email address and returns to the page', async () => {
    let tries = 0;
    const api = mockApi({
      ...all,
      'POST /api/auth/password/login': () =>
        tries++ === 0 ? problem(401, 'UNAUTHENTICATED', 'The email address or password is wrong.') : new Response(null, { status: 200 }),
    });
    renderRoute('/signin?returnTo=/progress');
    await userEvent.click(await screen.findByRole('button', { name: 'Sign in with email' }));
    expect(await screen.findByText('Enter your password.')).toBeInTheDocument();
    expect(calls(api, 'login')).toHaveLength(0);
    await userEvent.type(screen.getByLabelText('Email address'), 'amaya@example.com');
    await userEvent.type(screen.getByLabelText('Password'), 'green kettle river');
    await userEvent.click(screen.getByRole('button', { name: 'Sign in with email' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('The email address or password is wrong.');
    await userEvent.click(screen.getByRole('button', { name: 'Sign in with email' }));
    await waitFor(() => expect(session.openPage).toHaveBeenCalledWith('/progress'));
    expect(new Headers(calls(api, 'login')[0]?.[1]?.headers).get('X-Requested-With')).toBe('fetch');
  });
});

describe('registering by email', () => {
  it('needs a name, an address and 16 or over, then says to check the email', async () => {
    const api = mockApi({ ...all, 'POST /api/auth/password/register': accepted });
    renderRoute('/register?returnTo=/learn');
    await userEvent.type(await screen.findByLabelText('Your name'), 'Amaya');
    await userEvent.type(screen.getByLabelText('Email address'), 'amaya@example.com');
    await userEvent.click(screen.getByRole('button', { name: 'Send me the link' }));
    expect(await screen.findByText(/need to be 16 or over/)).toBeInTheDocument();
    expect(calls(api, 'register')).toHaveLength(0);
    await userEvent.click(screen.getByLabelText('I am 16 or over'));
    await userEvent.click(screen.getByRole('button', { name: 'Send me the link' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Check your email' })).toBeInTheDocument();
    expect(calls(api, 'register')[0]?.[1]?.body).toBe(
      '{"displayName":"Amaya","email":"amaya@example.com","ageConfirmed":true,"returnTo":"/learn"}',
    );
  });

  it('is closed when the site has no mail account', async () => {
    mockApi({ 'GET /api/auth/options': () => jsonResponse({ google: true, apple: false, password: false }) });
    renderRoute('/register');
    expect(await screen.findByText('Registering by email isn’t open right now')).toBeInTheDocument();
    expect(screen.queryByLabelText('Email address')).not.toBeInTheDocument();
  });

  it('chooses the password from the link, with the code from after the #', async () => {
    const api = mockApi({
      ...all,
      'POST /api/auth/password/check': () => jsonResponse({ purpose: 'REGISTER', email: 'amaya@example.com' }),
      'POST /api/auth/password/set': ({ body }) =>
        (body as { password: string }).password === 'password123'
          ? problem(400, 'VALIDATION_FAILED', 'Check the form.', [{ field: 'password', message: 'This password is too common.' }])
          : jsonResponse({ returnTo: '/learn' }),
    });
    renderRoute('/set-password#the-code');
    const box = await screen.findByLabelText('Password');
    expect(screen.getByRole('heading', { level: 1, name: 'Finish registering' })).toBeInTheDocument();
    await userEvent.type(box, 'password123');
    await userEvent.click(screen.getByRole('button', { name: 'Create my account' }));
    expect(await screen.findByText('This password is too common.')).toBeInTheDocument();
    await userEvent.clear(box);
    await userEvent.type(box, 'green kettle river');
    await userEvent.click(screen.getByRole('button', { name: 'Create my account' }));
    await waitFor(() => expect(session.openPage).toHaveBeenCalledWith('/learn'));
    expect(calls(api, 'check')[0]?.[1]?.body).toBe('{"code":"the-code"}');
  });

  it('explains a used link', async () => {
    mockApi(all);
    renderRoute('/set-password#used');
    expect(await screen.findByRole('heading', { level: 1, name: 'This link doesn’t work any more' })).toBeInTheDocument();
  });
});

describe('forgotten passwords and the account page', () => {
  it('gives the same answer whether or not there is an account', async () => {
    mockApi({ ...all, 'POST /api/auth/password/forgot': accepted });
    renderRoute('/forgot-password');
    await userEvent.type(await screen.findByLabelText('Email address'), 'who@example.com');
    await userEvent.click(screen.getByRole('button', { name: 'Send me the link' }));
    expect(await screen.findByText(/If who@example.com has an account here/)).toBeInTheDocument();
  });

  it('lets a student add a password, but not an administrator', async () => {
    const api = mockApi({ ...signedIn({ signInMethods: ['GOOGLE', 'APPLE'] }), ...all, 'POST /api/auth/password/forgot': accepted });
    const view = renderRoute('/account');
    expect(await screen.findByText('Google, Apple (amaya@example.com)')).toBeInTheDocument();
    await userEvent.click(await screen.findByRole('button', { name: 'Add a password' }));
    expect(await screen.findByText(/We sent a link to amaya@example.com/)).toBeInTheDocument();
    expect(calls(api, 'forgot')[0]?.[1]?.body).toBe('{"email":"amaya@example.com"}');
    view.unmount();

    session.clearSession();
    const admin = mockApi({ ...signedIn({ roles: ['STUDENT', 'ADMIN'] }), ...all });
    renderRoute('/account');
    await screen.findByText('Administrator');
    await waitFor(() => expect(admin.mock.calls.some((c) => c[0] === '/api/auth/options')).toBe(true));
    expect(screen.queryByRole('button', { name: 'Add a password' })).not.toBeInTheDocument();
  });
});
