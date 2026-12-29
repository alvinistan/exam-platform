import { expect, test } from '@playwright/test';
import { audit } from './audit';
import { ADMIN_EMAIL, apiJson, chooseFirstAnswer, newStudentEmail, sampleExam, signIn } from './support';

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
  await expect(page.getByRole('heading', { name: 'Start topic practice', level: 1 })).toBeVisible();
  await audit(page, 'start');

  await page.getByRole('radio', { name: 'Number of questions' }).click();
  await page.getByRole('radiogroup', { name: 'Questions' }).getByRole('radio', { name: '5', exact: true }).click();
  await page.getByRole('button', { name: 'Start topic practice' }).click();
  await page.waitForURL(/\/attempts\/[0-9a-f-]+$/);
  await expect(page.getByText('Question 1 of 5', { exact: true })).toBeVisible();
  await audit(page, 'question');

  await chooseFirstAnswer(page);
      await page.getByRole('button', { name: 'Check answer' }).click();
  await expect(page.getByText(/^(Your answer · Correct|Correct answer)$/).first()).toBeVisible();
  await audit(page, 'feedback');

  await page.getByRole('button', { name: 'Finish' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'See results' }).click();
  await expect(page.getByRole('heading', { name: 'Session results', level: 1 })).toBeVisible();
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

/**
 * Learning Phase 12: the Learn pages, the lesson admin screens, the studio and lesson review, with a published lesson
 * and a second version waiting for review — all made through the API so the pages show real content.
 */
test('learning pages: reading, admin, studio and review', async ({ page, browser }) => {
  const stamp = Date.now().toString(36);
  const name = `A11y learning ${stamp}`;
  await signIn(page, ADMIN_EMAIL, 'E2E Admin', '/admin/learning');
  const category = await apiJson<{ id: string; slug: string }>(page, 'POST', '/admin/catalog/categories', {
    name,
    slug: `a11y-learning-${stamp}`,
    description: 'Lesson pages checked for accessibility',
    displayOrder: 905,
  });
  const c = category.id;
  await apiJson(page, 'PUT', `/admin/lessons/categories/${c}/settings`, {
    enabled: true,
    freeChapterCount: 1,
    defaultDisplayMode: 'SCROLL',
    defaultAccordionSingleOpen: false,
    version: null,
  });
  await apiJson(page, 'PUT', `/admin/lessons/categories/${c}/levels`, {
    levels: [
      { key: 'subject', name: 'Subject', pluralName: 'Subjects' },
      { key: 'chapter', name: 'Chapter', pluralName: 'Chapters' },
      { key: 'subtopic', name: 'Subtopic', pluralName: 'Subtopics' },
    ],
    chapterLevel: 'chapter',
  });
  type Item = { id: string; title: string; slug: string; version: number };
  const add = (parentId: string | null, title: string) =>
    apiJson<Item>(page, 'POST', `/admin/lessons/categories/${c}/nodes`, { parentId, title });
  const biology = await add(null, 'Biology');
  const cells = await add(biology.id, 'Cell structure');
  const microscopes = await add(cells.id, 'Microscopes');
  for (const n of [biology, cells, microscopes])
    await apiJson(page, 'PUT', `/admin/lessons/nodes/${n.id}`, {
      version: n.version,
      title: n.title,
      slug: n.slug,
      description: null,
      externalId: null,
      state: 'PUBLISHED',
      freeOverride: null,
    });

  const sections = await apiJson<{ sections: { id: string; key: string }[] }>(
    page,
    'GET',
    `/admin/lessons/categories/${c}/sections`,
  );
  const learnSection = sections.sections.find((s) => s.key === 'learn');
  expect(learnSection, 'the default Learn section').toBeDefined();
  const topic = await apiJson<{ id: string }>(page, 'POST', `/admin/lessons/nodes/${microscopes.id}/topics`, {
    sectionId: learnSection?.id,
    title: 'Core Explanation',
  });
  const body = (text: string) => ({
    body: {
      type: 'doc',
      content: [
        { type: 'heading', attrs: { level: 2 }, content: [{ type: 'text', text: 'Magnification' }] },
        { type: 'paragraph', content: [{ type: 'text', text }] },
      ],
    },
  });
  const opened = await apiJson<{ document: { id: string } }>(page, 'POST', `/admin/lessons/topics/${topic.id}/draft`);
  const d = opened.document.id;
  await apiJson(page, 'PUT', `/admin/lessons/documents/${d}/draft`, body('Light microscopes magnify up to about 1500 times.'), {
    'If-Match': '"0"',
  });
  await apiJson(page, 'POST', `/admin/lessons/documents/${d}/submit`, undefined, { 'If-Match': '"1"' });
  await apiJson(page, 'POST', `/review/lessons/documents/${d}/versions/1/approve`);
  await apiJson(page, 'POST', `/admin/lessons/documents/${d}/versions/1/publish`);
  // a second version waits for review
  await apiJson(page, 'POST', `/admin/lessons/topics/${topic.id}/draft`);
  await apiJson(page, 'PUT', `/admin/lessons/documents/${d}/draft`, body('Electron microscopes resolve far finer detail.'), {
    'If-Match': '"0"',
  });
  await apiJson(page, 'POST', `/admin/lessons/documents/${d}/submit`, undefined, { 'If-Match': '"1"' });

  for (const [label, path] of [
    ['admin-learning', '/admin/learning'],
    ['admin-learning-category', `/admin/learning/${c}`],
    ['admin-learning-topics', `/admin/learning/${c}/items/${microscopes.id}`],
    ['admin-learning-display', `/admin/learning/${c}/chapters/${cells.id}/display`],
    ['admin-learning-preview', `/admin/learning/${c}/items/${microscopes.id}/preview`],
    ['admin-learning-prompts', `/admin/learning/${c}/prompts`],
    ['admin-learning-media', `/admin/learning/${c}/media`],
    ['content-studio', `/admin/learning/${c}/studio`],
    ['lesson-review-queue', '/review/lessons'],
    ['lesson-review', `/review/lessons/${d}/2`],
  ] as const) {
    await page.goto(path);
    await expect(page.locator('h1').first()).toBeVisible();
    await audit(page, label, { soft: true });
  }

  const student = await browser.newContext({ baseURL: test.info().project.use.baseURL });
  const studentPage = await student.newPage();
  await signIn(studentPage, newStudentEmail('a11y-reader'), 'Accessible Reader');
  const subtopic = `/learn/${category.slug}/chapters/${cells.id}/subtopics/${microscopes.id}`;
  for (const [label, path] of [
    ['learn', '/learn'],
    ['learn-category', `/learn/${category.slug}`],
    ['learn-chapter', `/learn/${category.slug}/chapters/${cells.id}`],
    ['learn-subtopic', subtopic],
  ] as const) {
    await studentPage.goto(path);
    await expect(studentPage.locator('h1').first()).toBeVisible();
    await audit(studentPage, label, { soft: true });
  }
  await expect(studentPage.getByText('Light microscopes magnify')).toBeVisible();
  // marked done and saved, then the saved list
  await studentPage.getByRole('button', { name: 'Mark as complete' }).click();
  await expect(studentPage.getByRole('button', { name: 'Completed', pressed: true })).toBeVisible();
  await studentPage.getByRole('button', { name: 'Save for revision: Microscopes' }).click();
  await expect(studentPage.getByRole('button', { name: 'Saved for revision: Microscopes' })).toBeVisible();
  await studentPage.goto('/learn/saved');
  await expect(studentPage.getByRole('link', { name: /Microscopes/ }).first()).toBeVisible();
  await audit(studentPage, 'learn-saved', { soft: true });
  await student.close();
});
