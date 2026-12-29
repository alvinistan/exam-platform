import { expect, test, type APIRequestContext, type Page } from '@playwright/test';
import { audit } from './audit';
import { ADMIN_EMAIL, apiJson, newStudentEmail, signIn } from './support';

// Apple, email with a password, and the keys an administrator saves (ADR-024). Google, Apple and the mail server are the
// stand-ins in e2e/fake-google and e2e/fake-mail.

const MAIL = process.env.E2E_MAIL_URL ?? 'http://localhost:8097';
const FAKE_APPLE = process.env.E2E_APPLE_URL ?? 'http://localhost:8099/apple';
/** The mail server's name as identity-service sees it. */
const MAIL_HOST = process.env.E2E_MAIL_HOST ?? 'fake-mail';
const PASSWORD = 'green kettle river';

test.describe.configure({ mode: 'serial' });

/** The newest message to an address with a link in it. */
async function linkFor(request: APIRequestContext, email: string, count = 1): Promise<string> {
  let texts: string[] = [];
  await expect
    .poll(async () => {
      texts = (await (await request.get(`${MAIL}/messages?to=${encodeURIComponent(email)}`)).json()) as string[];
      return texts.length;
    })
    .toBeGreaterThanOrEqual(count);
  const link = /https?:\/\/\S+\/set-password#[\w-]+/.exec(texts.at(-1) ?? '')?.[0];
  expect(link, texts.at(-1)).toBeTruthy();
  return link!;
}

/** The label next to a card's heading: On, Off, Not set up… */
const state = (page: Page, card: string) =>
  page.getByRole('heading', { level: 2, name: card, exact: true }).locator('xpath=following-sibling::*[1]');

async function continueWithApple(page: Page, email: string, name: string) {
  await page.getByRole('button', { name: 'Continue with Apple' }).click();
  await expect(page.getByRole('heading', { name: 'Test sign-in (not Apple)' })).toBeVisible();
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Name').fill(name);
  await page.getByRole('button', { name: 'Continue', exact: true }).click();
  await page.waitForURL((u) => !u.pathname.startsWith('/api/') && u.port !== '8099');
}

test('an administrator enters the keys and sees which work', async ({ page, request }) => {
  await signIn(page, ADMIN_EMAIL, 'E2E Admin', '/admin/keys');
  await expect(page.getByRole('heading', { level: 1, name: 'Sign-in & payment keys' })).toBeVisible();

  const apple = page.getByRole('form', { name: 'Apple' });
  await apple.getByLabel('Services ID').fill('com.edubito.e2e');
  await apple.getByLabel('Team ID').fill('E2ETEAM123');
  await apple.getByLabel('Key ID').fill('E2EKEY9999');
  await apple.getByLabel('Private key (.p8 file)').fill(await (await request.get(`${FAKE_APPLE}/key.p8`)).text());
  await apple.getByLabel('Let people continue with Apple').check();
  await apple.getByRole('button', { name: 'Save' }).click();
  await expect(apple.getByText(/Apple doesn't accept these keys/)).toBeVisible();
  await apple.getByLabel('Key ID').fill('E2EKEY1234');
  await apple.getByRole('button', { name: 'Save' }).click();
  await expect(state(page, 'Apple')).toHaveText('On');
  await expect(apple.getByLabel('Private key (.p8 file)')).toHaveValue('');

  const mail = page.getByRole('form', { name: 'Registration by email' });
  await mail.getByLabel('Mail server').fill(MAIL_HOST);
  await mail.getByLabel('Port').fill('2525');
  await mail.getByLabel('User name').fill('e2e');
  await mail.getByLabel('Mail password').fill('e2e-mail-password');
  await mail.getByLabel('Messages come from').fill('hello@e2e.test');
  await mail.getByRole('button', { name: 'Save' }).click();
  await mail.getByRole('button', { name: 'Send me a test message' }).click();
  await expect(mail.getByText(`Sent to ${ADMIN_EMAIL}. Check that it arrived.`)).toBeVisible();
  await mail.getByLabel('Let people register and sign in with email').check();
  await mail.getByRole('button', { name: 'Save' }).click();
  await expect(state(page, 'Registration by email')).toHaveText('On');

  // left alone, so the other journeys go on paying with the built-in test provider
  await expect(state(page, 'PayHere')).toHaveText('Built-in test payments');
  await audit(page, 'sign-in and payment keys');
});

test('someone registers by email, then changes the password', async ({ page, request }) => {
  const email = newStudentEmail('by-email');
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).first().click();
  await expect(page.getByRole('heading', { level: 1, name: 'Sign in to Edubito' })).toBeVisible();
  await audit(page, 'sign-in page with every way');
  await page.goto('/signin?returnTo=%2Fprogress');
  await page.getByRole('link', { name: 'Register with your email address' }).click();
  await page.getByLabel('Your name').fill('Nila Register');
  await page.getByLabel('Email address').fill(email);
  await page.getByLabel('I am 16 or over').check();
  await audit(page, 'registration');
  await page.getByRole('button', { name: 'Send me the link' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Check your email' })).toBeVisible();

  const link = await linkFor(request, email);
  await page.goto(link);
  await expect(page.getByRole('heading', { level: 1, name: 'Finish registering' })).toBeVisible();
  await audit(page, 'choosing a password');
  await page.getByLabel('Password', { exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Create my account' }).click();
  await expect(page).toHaveURL(/\/progress$/);
  expect(await apiJson<object>(page, 'GET', '/users/me')).toMatchObject({ email, displayName: 'Nila Register', signInMethods: ['PASSWORD'] });

  // the link worked once
  await page.goto('/');
  await page.goto(link);
  await expect(page.getByRole('heading', { level: 1, name: 'This link doesn’t work any more' })).toBeVisible();

  await page.goto('/account');
  await page.getByRole('button', { name: 'Change my password' }).click();
  await expect(page.getByText(/We sent a link to/)).toBeVisible();
  await page.goto(await linkFor(request, email, 2));
  await expect(page.getByRole('heading', { level: 1, name: 'Choose a new password' })).toBeVisible();
  await page.getByLabel('Password', { exact: true }).fill(`${PASSWORD} 2`);
  await page.getByRole('button', { name: 'Save and sign in' }).click();
  await page.waitForURL((u) => u.pathname !== '/set-password');

  await page.context().clearCookies();
  await page.goto('/signin?returnTo=%2Faccount');
  await page.getByLabel('Email address').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in with email' }).click();
  await expect(page.getByRole('alert')).toBeVisible();
  await page.getByLabel('Password', { exact: true }).fill(`${PASSWORD} 2`);
  await page.getByRole('button', { name: 'Sign in with email' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Account settings' })).toBeVisible();
});

test('Apple opens an account, and Google joins the same one', async ({ page }) => {
  const email = newStudentEmail('by-apple');
  await page.goto('/signin?returnTo=%2Fprogress');
  await continueWithApple(page, email, 'Kavi Apple');
  await expect(page).toHaveURL(/\/progress$/);
  const first = await apiJson<{ id: string }>(page, 'GET', '/users/me');
  expect(first).toMatchObject({ email, displayName: 'Kavi Apple', signInMethods: ['APPLE'] });
  await page.context().clearCookies();
  await signIn(page, email, 'Kavi Google', '/account');
  expect((await apiJson<{ id: string }>(page, 'GET', '/users/me')).id).toBe(first.id);
  await expect(page.getByText(`Google, Apple (${email})`)).toBeVisible();
});

test('stopping at Apple comes back with an explanation', async ({ page }) => {
  await page.goto('/signin');
  await page.getByRole('button', { name: 'Continue with Apple' }).click();
  await page.getByLabel('Email').fill('nobody@e2e.test');
  await page.getByLabel('Name').fill('Nobody');
  await page.getByRole('button', { name: 'Cancel' }).click();
  await expect(page.getByText('Sign-in cancelled')).toBeVisible();
});
