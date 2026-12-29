import { readFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';
import { ADMIN_EMAIL, SAMPLE_TITLE, apiJson, sampleExam, signIn, upload } from './support';

/**
 * Setup project: the admin builds the test exam (category, subject, ten topics, 90 imported questions, all three exam
 * types) through the admin API, then publishes it through the admin screens. The other journeys use this exam. New
 * exams need no code: the public page and its address come from the catalogue alone.
 */
test('admin builds an exam and publishes it; its public page appears', async ({ page }) => {
  await signIn(page, ADMIN_EMAIL, 'E2E Admin', '/admin/exams');
  const examId = await buildExam(page);

  await page.goto(`/admin/exams/${examId}/publish`);
  await page.getByRole('button', { name: 'Publish exam' }).click();
  const dialog = page.getByRole('dialog', { name: `Publish ${SAMPLE_TITLE}?` });
  await expect(dialog).toBeVisible();
  const address = (await dialog.textContent())?.match(/\/exams\/([a-z0-9-]+)/)?.[1];
  expect(address, 'the dialog names the exam’s address').toBeTruthy();
  await dialog.getByRole('button', { name: 'Publish', exact: true }).click();
  await expect(dialog).toBeHidden();

  // Anyone can open the new address, signed in or not.
  await page.context().clearCookies();
  await page.goto(`/exams/${address}`);
  await expect(page.getByRole('heading', { name: SAMPLE_TITLE, level: 1 })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Topic Practice' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Mock exam' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Sign in to start' }).first()).toBeVisible();

  // subscription-service learns about the publication from the catalogue's event feed (polled every 2 s); until
  // then it treats the exam as unavailable. Wait for that, so the journeys don't race it.
  const exam = await sampleExam(page);
  await expect
    .poll(async () => (await page.request.get(`/api/access/exams?examIds=${exam.id}`)).text(), { timeout: 30_000 })
    .toContain('PRACTICE');
});

const QUESTIONS = new URL('../fixtures/science-questions.csv', import.meta.url);

/** The exam the journeys use, as a draft with everything ready to publish. */
async function buildExam(page: Page): Promise<string> {
  const csv = readFileSync(QUESTIONS, 'utf8');
  const topics = [...new Set(csv.split(/\r?\n/).slice(1).filter(Boolean).map((line) => line.split(',')[2]))];
  const suffix = Date.now().toString(36);

  const category = await apiJson<{ id: string }>(page, 'POST', '/admin/catalog/categories', {
    name: `E2E Sciences ${suffix}`,
    slug: `e2e-sciences-${suffix}`,
  });
  const subject = await apiJson<{ id: string }>(page, 'POST', '/admin/catalog/subjects', { title: 'Science' });
  const module = await apiJson<{ id: string }>(page, 'POST', '/admin/catalog/modules', {
    subjectId: subject.id,
    title: 'Science',
  });
  for (const [i, title] of topics.entries()) {
    await apiJson(page, 'POST', '/admin/catalog/topics', { moduleId: module.id, title, displayOrder: i + 1 });
  }
  const exam = await apiJson<{ id: string }>(page, 'POST', '/admin/catalog/exams', {
    title: SAMPLE_TITLE,
    slug: `science-revision-${suffix}`,
    categoryId: category.id,
    shortDescription: 'Science questions on ten topics, each at Easy, Medium and Hard level.',
    instructions: 'Read each question carefully.',
    subjectIds: [subject.id],
  });

  const report = await upload(page, `/admin/catalog/question-imports?examId=${exam.id}`, {
    name: 'science-questions.csv',
    type: 'text/csv',
    base64: Buffer.from(csv, 'utf8').toString('base64'),
  });
  expect(report.status, report.body.slice(0, 500)).toBe(201);
  const { importId, errors } = JSON.parse(report.body) as { importId: string; errors: unknown[] };
  expect(errors).toEqual([]);
  const { createdQuestionIds } = await apiJson<{ createdQuestionIds: string[] }>(
    page,
    'POST',
    `/admin/catalog/question-imports/${importId}/confirm`,
  );
  for (const id of createdQuestionIds) {
    await apiJson(page, 'POST', `/admin/catalog/questions/${id}/transitions`, { to: 'PUBLISHED' });
  }

  const mode = (extra: Record<string, unknown>) => ({
    enabled: true,
    defaultCount: 10,
    minCount: 1,
    maxCount: 30,
    difficultyMix: { simple: 30, medium: 50, hard: 20 },
    shuffleQuestions: true,
    shuffleOptions: true,
    feedbackTiming: 'IMMEDIATE',
    resultVisibility: 'FULL',
    negativeMark: 0,
    allowTopicChoice: true,
    freeAttempts: 3,
    ...extra,
  });
  await apiJson(page, 'PUT', `/admin/catalog/exams/${exam.id}/modes/PRACTICE`, mode({}));
  await apiJson(
    page,
    'PUT',
    `/admin/catalog/exams/${exam.id}/modes/MOCK`,
    mode({ defaultCount: 30, timeLimitSeconds: 3600, feedbackTiming: 'AFTER_SUBMIT', passMarkPct: 50, freeAttempts: 1 }),
  );
  await apiJson(page, 'PUT', `/admin/catalog/exams/${exam.id}/modes/USER_FRIENDLY`, mode({ adaptiveEnabled: true }));
  return exam.id;
}
