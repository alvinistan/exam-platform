import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { clearSession } from '@/lib/auth/session';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const none = { enabled: false, source: 'NONE', secretHint: null, secretReadable: true, updatedAt: null, version: 0 };
const saved = { enabled: true, source: 'SAVED', secretHint: 'wxyz', secretReadable: true, updatedAt: '2026-12-29T10:00:00Z', version: 2 };
const signIn = (over: Record<string, unknown> = {}) => ({
  google: { state: saved, clientId: '123-abc.apps.googleusercontent.com', redirectUri: 'https://e.lk/api/auth/google/callback' },
  apple: { state: none, servicesId: '', teamId: '', keyId: '', redirectUri: 'https://e.lk/api/auth/apple/callback', domain: 'e.lk' },
  email: { state: none, host: '', port: 587, username: '', fromAddress: '', fromName: 'Edubito' },
  savedIgnored: false,
  ...over,
});
const payments = (over: Record<string, unknown> = {}) => ({
  version: 0,
  provider: 'NONE',
  source: 'NONE',
  enabled: false,
  sandbox: true,
  merchantId: '',
  merchantSecretHint: null,
  appId: '',
  appSecretHint: null,
  secretReadable: true,
  savedAt: null,
  domain: 'e.lk',
  notifyUrl: 'https://e.lk/api/payments/webhooks/payhere',
  sandboxBlocked: null,
  liveBlocked: null,
  savedIgnored: false,
  ...over,
});
const base = {
  ...signedIn({ roles: ['STUDENT', 'ADMIN'] }),
  'GET /api/admin/auth/settings': () => jsonResponse(signIn()),
  'GET /api/admin/billing/payment-settings': () => jsonResponse(payments()),
};
const body = (mock: ReturnType<typeof mockApi>, path: string, method = 'PUT') =>
  mock.mock.calls.filter((c) => c[0] === path && c[1]?.method === method).map((c) => JSON.parse(String(c[1]?.body)) as unknown);

describe('sign-in and payment keys', () => {
  it('never shows a secret and keeps the saved one when its box is left empty', async () => {
    const api = mockApi({ ...base, 'PUT /api/admin/auth/settings/google': () => jsonResponse(signIn()) });
    renderRoute('/admin/keys');
    const google = within(await screen.findByRole('form', { name: 'Google' }));
    expect(google.getByLabelText('Client secret')).toHaveValue('');
    expect(google.getByText('Saved, ending …wxyz. Leave empty to keep it.')).toBeInTheDocument();
    expect(google.getByText('https://e.lk/api/auth/google/callback')).toBeInTheDocument();
    expect(google.getByRole('button', { name: 'Save' })).toBeDisabled();
    await userEvent.click(google.getByLabelText('Let people continue with Google'));
    await userEvent.click(google.getByRole('button', { name: 'Save' }));
    await waitFor(() =>
      expect(body(api, '/api/admin/auth/settings/google')).toEqual([
        { clientId: '123-abc.apps.googleusercontent.com', clientSecret: '', enabled: false, check: true, version: 2 },
      ]),
    );
  });

  it('shows Apple’s addresses and puts the server’s message at the right box', async () => {
    mockApi({
      ...base,
      'PUT /api/admin/auth/settings/apple': () =>
        jsonResponse(
          {
            type: 'about:blank',
            title: 'Invalid',
            status: 400,
            code: 'VALIDATION_FAILED',
            errors: [{ field: 'teamId', message: 'The Team ID is 10 capital letters and digits.' }],
          },
          400,
        ),
    });
    renderRoute('/admin/keys');
    const apple = within(await screen.findByRole('form', { name: 'Apple' }));
    expect(apple.getByText('https://e.lk/api/auth/apple/callback')).toBeInTheDocument();
    await userEvent.type(apple.getByLabelText('Team ID'), 'abc');
    await userEvent.click(apple.getByRole('button', { name: 'Save' }));
    expect(await apple.findByText('The Team ID is 10 capital letters and digits.')).toBeInTheDocument();
    expect(apple.getByLabelText('Team ID')).toBeInvalid();
    expect(apple.getByText('Nothing was changed')).toBeInTheDocument();
  });

  it('sends a test message once a mail account is saved', async () => {
    mockApi({
      ...base,
      'GET /api/admin/auth/settings': () =>
        jsonResponse(signIn({ email: { state: { ...saved, enabled: false }, host: 'smtp.e.lk', port: 587, username: 'u', fromAddress: 'hi@e.lk', fromName: 'Edubito' } })),
      'POST /api/admin/auth/settings/email/test': () => jsonResponse({ sentTo: 'amaya@example.com' }),
    });
    renderRoute('/admin/keys');
    const mail = within(await screen.findByRole('form', { name: 'Registration by email' }));
    await userEvent.click(mail.getByRole('button', { name: 'Send me a test message' }));
    expect(await mail.findByText('Sent to amaya@example.com. Check that it arrived.')).toBeInTheDocument();
  });

  it('saves PayHere details and warns about the sandbox on a live site', async () => {
    const api = mockApi({
      ...base,
      'GET /api/admin/billing/payment-settings': () => jsonResponse(payments({ sandboxBlocked: 'This is the live site.' })),
      'PUT /api/admin/billing/payment-settings': () =>
        jsonResponse(payments({ version: 1, provider: 'PAYHERE', source: 'SAVED', enabled: true, sandbox: false, merchantId: '2222222', merchantSecretHint: 'abcd' })),
    });
    renderRoute('/admin/keys');
    const payhere = within(await screen.findByRole('form', { name: 'PayHere' }));
    expect(payhere.queryByText('This is the live site.')).not.toBeInTheDocument();
    await userEvent.selectOptions(payhere.getByLabelText('PayHere account'), 'sandbox');
    expect(payhere.getByText('This is the live site.')).toBeInTheDocument();
    await userEvent.selectOptions(payhere.getByLabelText('PayHere account'), 'live');
    await userEvent.type(payhere.getByLabelText('Merchant ID'), '2222222');
    await userEvent.type(payhere.getByLabelText('Merchant Secret'), 'a-live-secret-abcd');
    await userEvent.click(payhere.getByLabelText('Take payments with these details'));
    await userEvent.click(payhere.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('On, live payments')).toBeInTheDocument();
    expect(body(api, '/api/admin/billing/payment-settings')).toEqual([
      { sandbox: false, merchantId: '2222222', merchantSecret: 'a-live-secret-abcd', appId: '', appSecret: '', enabled: true, check: true, version: 0 },
    ]);
    expect(within(await screen.findByRole('form', { name: 'PayHere' })).getByLabelText('Merchant Secret')).toHaveValue('');
  });

  it('asks before removing saved keys', async () => {
    const api = mockApi({
      ...base,
      'DELETE /api/admin/auth/settings/google': () => jsonResponse(signIn({ google: { state: none, clientId: '', redirectUri: 'x' } })),
    });
    renderRoute('/admin/keys');
    const google = within(await screen.findByRole('form', { name: 'Google' }));
    await userEvent.click(google.getByRole('button', { name: 'Remove' }));
    const dialog = within(await screen.findByRole('dialog'));
    expect(api.mock.calls.some((c) => c[1]?.method === 'DELETE')).toBe(false);
    await userEvent.click(dialog.getByRole('button', { name: 'Remove' }));
    await waitFor(() => expect(api.mock.calls.some((c) => c[1]?.method === 'DELETE')).toBe(true));
  });
});
