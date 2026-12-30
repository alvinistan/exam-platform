import { expect, test, type Page } from '@playwright/test';
import { ADMIN_EMAIL, apiJson, newStudentEmail, sampleExam, signIn } from './support';

/**
 * The design review's own journeys (batch 6): the whole study path, weak connections, keyboard use, narrow and
 * enlarged pages, the site's appearance, and deleting an account. Ids in brackets are the review's checklist.
 */

const main = (page: Page) => page.getByRole('main');

async function startPractice(page: Page, slug: string) {
  await page.goto(`/exams/${slug}/start/practice`);
  await page.getByRole('radio', { name: 'Number of questions' }).click();
  await page.getByRole('radiogroup', { name: 'Questions' }).getByRole('radio', { name: '5', exact: true }).click();
  await page.getByRole('button', { name: 'Start topic practice' }).click();
  await page.waitForURL(/\/attempts\/[0-9a-f-]+$/);
  await expect(page.getByText('Question 1 of 5', { exact: true })).toBeVisible();
}

/** A category with one free chapter, one page and one published lesson, made through the API. */
async function publishLesson(page: Page, stamp: string) {
  const category = await apiJson<{ id: string; slug: string }>(page, 'POST', '/admin/catalog/categories', {
    name: `Journey ${stamp}`,
    slug: `journey-${stamp}`,
    description: 'Lessons for the end-to-end study journey',
    displayOrder: 910,
  });
  const c = category.id;
  await apiJson(page, 'PUT', `/admin/lessons/categories/${c}/settings`, {
    enabled: true,
    freeChapterCount: 1,
    defaultDisplayMode: 'TABS',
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
  const subject = await add(null, 'Biology');
  const chapter = await add(subject.id, 'C01 - Transport in mammals');
  const subtopic = await add(chapter.id, 'C01-S01 - Blood vessels');
  for (const n of [subject, chapter, subtopic])
    await apiJson(page, 'PUT', `/admin/lessons/nodes/${n.id}`, {
      version: n.version,
      title: n.title,
      slug: n.slug,
      description: null,
      externalId: null,
      state: 'PUBLISHED',
      freeOverride: null,
    });
  const { sections } = await apiJson<{ sections: { id: string; key: string }[] }>(page, 'GET', `/admin/lessons/categories/${c}/sections`);
  const topic = async (key: string, title: string, text: string) => {
    const t = await apiJson<{ id: string }>(page, 'POST', `/admin/lessons/nodes/${subtopic.id}/topics`, {
      sectionId: sections.find((s) => s.key === key)?.id,
      title,
    });
    const { document } = await apiJson<{ document: { id: string } }>(page, 'POST', `/admin/lessons/topics/${t.id}/draft`);
    const body = { type: 'doc', content: [{ type: 'paragraph', content: [{ type: 'text', text }] }] };
    await apiJson(page, 'PUT', `/admin/lessons/documents/${document.id}/draft`, { body }, { 'If-Match': '"0"' });
    await apiJson(page, 'POST', `/admin/lessons/documents/${document.id}/submit`, undefined, { 'If-Match': '"1"' });
    await apiJson(page, 'POST', `/review/lessons/documents/${document.id}/versions/1/approve`);
    await apiJson(page, 'POST', `/admin/lessons/documents/${document.id}/versions/1/publish`);
  };
  await topic('learn', 'Arteries and veins', 'Arteries carry blood away from the heart.');
  await topic('memory-booster', 'A for away', 'Arteries: A for away.');
  return { ...category, chapterId: chapter.id, subtopicId: subtopic.id };
}

test('course → lesson → memory booster → saved → practice → results → dashboard [R04 R06 R08 R17 R26]', async ({ page, browser }) => {
  await signIn(page, ADMIN_EMAIL, 'E2E Admin', '/admin/learning');
  const course = await publishLesson(page, Date.now().toString(36));
  const exam = await sampleExam(page);

  const context = await browser.newContext({ baseURL: test.info().project.use.baseURL, viewport: { width: 390, height: 844 }, reducedMotion: 'reduce' });
  const student = await context.newPage();
  await signIn(student, newStudentEmail('journey'), 'Journey Student');
  await expect(student.getByRole('heading', { name: 'Start learning' })).toBeVisible(); // a new student's dashboard

  await student.goto(`/learn/${course.slug}`);
  // the content team's codes stay out of sight
  await expect(main(student).getByText('C01 -')).toHaveCount(0);
  await main(student).getByRole('link', { name: /Transport in mammals/ }).last().click();
  await main(student).getByRole('link', { name: 'Blood vessels' }).last().click();
  await expect(student.getByRole('heading', { level: 1, name: 'Blood vessels' })).toBeVisible();
  await expect(student.getByText('Arteries carry blood away from the heart.')).toBeVisible();
  await student.getByRole('button', { name: 'Mark as complete' }).click();
  await expect(student.getByRole('button', { name: 'Completed', pressed: true })).toBeVisible();
  await student.getByRole('button', { name: 'Save for revision: Blood vessels' }).click();
  await expect(student.getByRole('button', { name: 'Saved for revision: Blood vessels' })).toBeVisible();

  // both survive a reload: they are on the server
  await student.reload();
  await expect(student.getByRole('button', { name: 'Saved for revision: Blood vessels' })).toBeVisible();
  await expect(student.getByRole('progressbar', { name: 'Published lessons completed' })).toHaveAttribute('aria-valuetext', /^1 of 2/);

  // back and forward return to the same pages; a direct link opens its own resource
  const lesson = student.url();
  await student.getByRole('navigation', { name: 'Breadcrumb' }).getByRole('link', { name: /Transport in mammals/ }).click();
  await expect(student.getByRole('heading', { level: 1, name: /Transport in mammals/ })).toBeVisible();
  await student.goBack();
  await expect(student.getByRole('heading', { level: 1, name: 'Blood vessels' })).toBeVisible();
  await student.goForward();
  await expect(student.getByRole('heading', { level: 1, name: /Transport in mammals/ })).toBeVisible();
  await student.goto(`${lesson.split('?')[0]}?section=memory-booster`);
  await expect(student.getByText('Arteries: A for away.')).toBeVisible();

  await startPractice(student, exam.slug);
  // choosing an answer doesn't send it
  await student.getByRole('radio').or(student.getByRole('checkbox')).first().click();
  await expect(student.getByRole('progressbar', { name: 'Questions answered' })).toHaveAttribute('aria-valuenow', '0');
  await student.getByRole('button', { name: 'Check answer' }).click();
  await expect(student.getByRole('progressbar', { name: 'Questions answered' })).toHaveAttribute('aria-valuenow', '1');

  // left half-way, the session waits on the dashboard
  await student.goto('/dashboard');
  const open = student.getByRole('region', { name: 'Unfinished sessions' });
  await open.getByRole('link', { name: 'Continue' }).click();
  await expect(student.getByRole('progressbar', { name: 'Questions answered' })).toHaveAttribute('aria-valuenow', '1');
  await student.getByRole('button', { name: 'Finish' }).click();
  await student.getByRole('dialog').getByRole('button', { name: 'See results' }).click();
  await expect(student.getByRole('heading', { name: 'Session results', level: 1 })).toBeVisible();
  await expect(student.getByText(/^[01] of 5 correct$/)).toBeVisible();

  await student.goto('/dashboard');
  await expect(student.getByText(/^[01] of 1 correct$/).first()).toBeVisible();
  await expect(student.getByRole('region', { name: 'Unfinished sessions' })).toHaveCount(0);
  await student.getByRole('region', { name: 'Saved for revision' }).getByRole('link', { name: 'Blood vessels' }).click();
  await expect(student.getByRole('heading', { level: 1, name: 'Blood vessels' })).toBeVisible();
  await context.close();
});

test('a dropped connection loses no answer and sends none twice [R10 R11 R14 R24]', async ({ page, context }) => {
  const exam = await sampleExam(page);
  await signIn(page, newStudentEmail('offline'), 'Offline Student');
  await startPractice(page, exam.slug);
  const sent: string[] = [];
  page.on('request', (r) => {
    if (r.method() === 'PUT' && /\/attempts\//.test(r.url())) sent.push(r.url());
  });
  const chosen = page.getByRole('radio').or(page.getByRole('checkbox')).first();
  await chosen.click();

  // the server can't be reached: the choice stays, and the student is told
  await page.route('**/api/attempts/**', (r) => r.abort());
  await page.getByRole('button', { name: 'Check answer' }).click();
  await expect(page.getByText('Your answer wasn’t checked')).toBeVisible();
  await expect(chosen).toBeChecked();
  await page.unroute('**/api/attempts/**');

  // the browser itself is offline: the page says so and carries on by itself
  await context.setOffline(true);
  await expect(page.getByText(/You’re offline/)).toBeVisible();
  sent.length = 0;
  await page.getByRole('button', { name: 'Check answer' }).dblclick();
  await context.setOffline(false);
  await expect(page.getByText(/You’re offline/)).toHaveCount(0);
  await expect(page.getByText(/^(Your answer · Correct|Correct answer)$/).first()).toBeVisible();
  expect(sent, 'one answer, sent once').toHaveLength(1);
});

test('a page that can’t be downloaded says so and keeps the menu [R24]', async ({ page }) => {
  await page.goto('/signin');
  await page.route(/\/assets\/LearnPages-.*\.js/, (r) => r.abort());
  await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Courses' }).click();
  await expect(page.getByRole('heading', { name: 'This page didn’t load' })).toBeVisible();
  await expect(page.getByRole('navigation', { name: 'Main' })).toBeVisible();
  await page.unroute(/\/assets\/LearnPages-.*\.js/);
  await page.getByRole('button', { name: 'Try again' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Explore courses' })).toBeVisible();
});

test('a question can be answered with the keyboard alone [R23]', async ({ page }) => {
  const exam = await sampleExam(page);
  await signIn(page, newStudentEmail('keyboard'), 'Keyboard Student');
  await startPractice(page, exam.slug);
  const focused = (selector: string) => page.evaluate((s) => document.activeElement?.matches(s) ?? false, selector);
  const tabTo = async (what: string, done: () => Promise<boolean>) => {
    for (let i = 0; i < 40; i++) {
      await page.keyboard.press('Tab');
      if (await done()) return;
    }
    throw new Error(`Tab never reached ${what}`);
  };
  // a fresh page, so Tab starts from the top
  await page.reload();
  await expect(page.getByText('Question 1 of 5', { exact: true })).toBeVisible();
  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Skip to content' })).toBeFocused();
  await page.keyboard.press('Enter');
  await tabTo('an answer', () => focused('input[type=radio], input[type=checkbox], [role=radio], [role=checkbox]'));
  await page.keyboard.press('Space');
  const check = page.getByRole('button', { name: 'Check answer' });
  await tabTo('Check answer', () => check.evaluate((b) => b === document.activeElement));
  await page.keyboard.press('Enter');
  const next = page.getByRole('button', { name: 'Next question' });
  await expect(next, 'the next step takes the focus').toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByText('Question 2 of 5', { exact: true })).toBeVisible();
});

/** How far the page scrolls sideways, measured once it has stopped changing: content that comes late counts too. */
async function sideways(page: Page): Promise<number> {
  return page.evaluate(async () => {
    await document.fonts.ready;
    const pause = () => new Promise((r) => setTimeout(r, 100));
    const now = () => `${document.body.innerText.length} ${document.documentElement.scrollWidth} ${document.documentElement.scrollHeight}`;
    let last = '';
    for (let same = 0, i = 0; same < 5 && i < 60; i++) {
      const next = document.querySelector('[aria-busy="true"], .animate-shimmer') ? '' : now();
      same = next !== '' && next === last ? same + 1 : 0;
      last = next;
      await pause();
    }
    return document.documentElement.scrollWidth - window.innerWidth;
  });
}

test('no page scrolls sideways when narrow or with text at 200% [R22]', async ({ page }) => {
  test.setTimeout(180_000);
  const exam = await sampleExam(page);
  await signIn(page, newStudentEmail('narrow'), 'Narrow Student');
  await startPractice(page, exam.slug);
  const attempt = new URL(page.url()).pathname;
  const tooWide: string[] = [];
  for (const path of ['/dashboard', '/learn', '/learn/saved', '/exams', `/exams/${exam.slug}`, `/exams/${exam.slug}/start/mock`, attempt, '/progress', '/plans', '/account', '/forgot-password']) {
    for (const [width, zoom] of [[320, 1], [360, 2], [1024, 1], [1024, 2]] as const) {
      await page.setViewportSize({ width, height: 700 });
      await page.goto(path);
      await expect(page.locator('h1').first()).toBeVisible();
      await expect(page.locator('[aria-busy="true"], .animate-shimmer')).toHaveCount(0);
      if (zoom > 1) await page.evaluate((z) => (document.documentElement.style.fontSize = `${z * 100}%`), zoom);
      const extra = await sideways(page);
      if (extra > 0) tooWide.push(`${path} at ${width}px, text ×${zoom}: ${extra}px too wide`);
    }
  }
  expect(tooWide).toEqual([]);
});

test('an administrator’s colour reaches visitors; a pale one is refused [R25]', async ({ page, browser }) => {
  await signIn(page, ADMIN_EMAIL, 'E2E Admin', '/admin/appearance');
  await expect(page.getByRole('heading', { level: 1, name: 'Appearance' })).toBeVisible();
  type Saved = { version: number } & Record<string, unknown>;
  const { logoUrl: _logo, version, ...before } = await apiJson<Saved>(page, 'GET', '/appearance');
  const put = (primaryColor: string, v: number, ok = [200]) =>
    apiJson<Saved>(page, 'PUT', '/admin/catalog/appearance', { ...before, primaryColor }, { 'If-Match': `"${v}"` }, ok);
  await put('#ffe9a8', version, [400, 422]);
  const saved = await put('#0f5f73', version);
  try {
    const visitor = await browser.newPage();
    await visitor.goto('/');
    await expect
      .poll(() => visitor.evaluate(() => getComputedStyle(document.documentElement).getPropertyValue('--color-primary').trim().toLowerCase()))
      .toBe('#0f5f73');
    await visitor.close();
  } finally {
    await put(String(before.primaryColor), saved.version);
  }
});

test('deleting an account asks first, and signing in again starts afresh [R20 R21]', async ({ page }) => {
  const email = newStudentEmail('leaver');
  await signIn(page, email, 'Leaving Student', '/account');
  await expect(page.getByRole('heading', { level: 1, name: 'Account settings' })).toBeVisible();
  const { id } = await apiJson<{ id: string }>(page, 'GET', '/users/me');
  await page.getByRole('button', { name: 'Delete my account' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Keep my account' }).click();
  await expect(page.getByRole('dialog')).toBeHidden();
  await page.getByRole('button', { name: 'Delete my account' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Delete account' }).click();
  await expect(page.getByRole('button', { name: 'Sign in' }).first()).toBeVisible();
  // a page that needs an account asks for one, then comes back to it
  await page.goto('/progress');
  await expect(page.getByRole('heading', { level: 1, name: 'Sign in to Edubito' })).toBeVisible();
  await signIn(page, email, 'Returning Student', '/progress');
  await expect(page).toHaveURL(/\/progress$/);
  expect((await apiJson<{ id: string }>(page, 'GET', '/users/me')).id).not.toBe(id);
});

test('the home page shows an administrator’s confirmed review, keeps its width and reveals every part', async ({ page, browser }) => {
  test.setTimeout(90_000);
  await signIn(page, ADMIN_EMAIL, 'E2E Admin', '/admin/reviews');
  const words = `Test text ${Date.now().toString(36)}, not a real review.`;
  await page.getByRole('button', { name: 'Add a review' }).click();
  const dialog = page.getByRole('dialog', { name: 'Add a review' });
  await dialog.getByLabel(/^Name/).fill('Test name');
  await dialog.getByLabel(/^What they said/).fill(words);
  await expect(dialog.getByRole('button', { name: 'Save' })).toBeDisabled();
  await dialog.getByRole('checkbox', { name: /A real person wrote this/ }).check();
  await dialog.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText(words)).toBeVisible();

  const visitor = await browser.newPage({ baseURL: test.info().project.use.baseURL });
  try {
    for (const [width, zoom] of [[1280, 1], [320, 1], [360, 2]] as const) {
      await visitor.setViewportSize({ width, height: 700 });
      await visitor.goto('/');
      await expect(visitor.getByRole('region', { name: 'Common questions' })).toBeAttached();
      if (zoom > 1) await visitor.evaluate((z) => (document.documentElement.style.fontSize = `${z * 100}%`), zoom);
      expect(await sideways(visitor), `home at ${width}px, text ×${zoom}`).toBeLessThanOrEqual(0);
    }
    await visitor.setViewportSize({ width: 1280, height: 700 });
    await visitor.goto('/');
    const review = visitor.getByText(words);
    await review.scrollIntoViewIfNeeded();
    // sliding in has ended: the whole card is there
    await expect.poll(() => review.evaluate((el) => getComputedStyle(el.closest('[data-reveal]') ?? el).opacity)).toBe('1');
  } finally {
    await visitor.close();
    await page.getByRole('listitem').filter({ hasText: words }).getByRole('button', { name: /^Edit/ }).click();
    await page.getByRole('button', { name: 'Remove' }).click();
    await expect(page.getByRole('listitem').filter({ hasText: words })).toHaveCount(0);
  }
});

test('splitting a subject into AS and A Level keeps links, free chapters and progress', async ({ page, browser }) => {
  test.setTimeout(120_000);
  await signIn(page, ADMIN_EMAIL, 'E2E Admin', '/admin/learning');
  const course = await publishLesson(page, `parts-${Date.now().toString(36)}`);
  const context = await browser.newContext({ baseURL: test.info().project.use.baseURL });
  const student = await context.newPage();
  const lesson = `/learn/${course.slug}/chapters/${course.chapterId}/subtopics/${course.subtopicId}`;
  await signIn(student, newStudentEmail('parts'), 'Parts Student', lesson);
  await student.getByRole('button', { name: 'Mark as complete' }).click();
  await expect(student.getByRole('button', { name: 'Completed', pressed: true })).toBeVisible();

  await page.goto(`/admin/learning/${course.id}`);
  await page.getByRole('button', { name: 'Split into AS and A Level' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Split', exact: true }).click();
  await expect(page.getByText(/^The subject is split/)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Split into AS and A Level' })).toHaveCount(0);

  // the same address, the same tick
  await student.goto(lesson);
  await expect(student.getByRole('button', { name: 'Completed', pressed: true })).toBeVisible();
  // a card for the level that has chapters, with this student's progress
  await student.goto('/learn');
  await expect(student.getByRole('progressbar', { name: new RegExp(`${course.slug.slice(8)} Biology: AS Level`, 'i') })).toHaveAttribute('aria-valuenow', '1');
  await student.getByRole('link', { name: new RegExp(`^View course: .*${course.slug.slice(8)} Biology: AS Level`, 'i') }).click();
  await expect(main(student).getByRole('link', { name: /Transport in mammals/ }).last()).toContainText('Free');
  await context.close();
});
