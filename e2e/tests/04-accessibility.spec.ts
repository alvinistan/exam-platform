import { expect, test } from '@playwright/test';
import { audit } from './audit';
import { ADMIN_EMAIL, chooseFirstAnswer, newStudentEmail, sampleExam, signIn } from './support';

/**
 * Automated WCAG 2.2 A/AA checks with axe-core on the main screens, with real data (see audit.ts). Pages with ids
 * made during a journey (a writing request, a review, a label editor, guest pages) are checked in that journey.
 */
test('public pages', async ({ page }) => {
  const exam = await sampleExam(page);
  for (const [name, path] of [
    ['home', '/'],
    ['catalogue', '/exams'],
    ['exam', `/exams/${exam.slug}`],
    ['plans', '/plans'],
    ['signin', '/signin'],
  ] as const) {
    await page.goto(path);
    await expect(page.locator('h1').first()).toBeVisible();
    await audit(page, name);
  }
});

test('student pages, including a question and a result', async ({ page }) => {
  const exam = await sampleExam(page);
  await signIn(page, newStudentEmail('a11y'), 'Accessible Student');
  await page.goto('/dashboard');
  await expect(page.locator('h1').first()).toBeVisible();
  await audit(page, 'dashboard');

  await page.goto(`/exams/${exam.slug}/start/practice`);
  await expect(page.getByRole('heading', { name: 'Start a practice', level: 1 })).toBeVisible();
  await audit(page, 'start');

  await page.getByRole('radio', { name: 'Number of questions' }).click();
  await page.getByRole('radiogroup', { name: 'Questions' }).getByRole('radio', { name: '5', exact: true }).click();
  await page.getByRole('button', { name: 'Start practice' }).click();
  await page.waitForURL(/\/attempts\/[0-9a-f-]+$/);
  await expect(page.getByText('Question 1 of 5', { exact: true })).toBeVisible();
  await audit(page, 'question');

  if ((await chooseFirstAnswer(page)) === 'multi') await page.getByRole('button', { name: 'Check answer' }).click();
  await expect(page.getByText(/^(Correct — your answer|Correct answer)$/).first()).toBeVisible();
  await audit(page, 'feedback');

  await page.getByRole('button', { name: 'Finish' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'See results' }).click();
  await expect(page.getByRole('heading', { name: 'Your result', level: 1 })).toBeVisible();
  await audit(page, 'result');

  await page.goto('/progress');
  await expect(page.locator('h1').first()).toBeVisible();
  await audit(page, 'progress');

  await page.goto('/account');
  await expect(page.locator('h1').first()).toBeVisible();
  await audit(page, 'account');
});

test('admin pages', async ({ page }) => {
  await signIn(page, ADMIN_EMAIL, 'E2E Admin');
  for (const [name, path] of [
    ['admin-exams', '/admin/exams'],
    ['admin-questions', '/admin/questions'],
    ['admin-plans', '/admin/plans'],
    ['admin-finance', '/admin/finance'],
    ['admin-payments', '/admin/payments'],
    ['admin-users', '/admin/users'],
    ['admin-library', '/admin/library'],
    ['admin-ai-settings', '/admin/ai'],
    ['admin-material-search', '/admin/ai/search'],
    ['admin-knowledge-map', '/admin/ai/map'],
    ['admin-past-papers', '/admin/ai/papers'],
    ['admin-question-writing', '/admin/ai/writing'],
    ['review-ai-questions', '/review'],
    ['topic-needs', '/admin/ai/needs'],
    ['ai-overview', '/admin/ai/overview'],
  ] as const) {
    await page.goto(path);
    await expect(page.locator('h1').first()).toBeVisible();
    await audit(page, name);
  }
});
