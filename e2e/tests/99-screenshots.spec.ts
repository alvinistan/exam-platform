import { readdirSync, readFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';
import { ADMIN_EMAIL, apiJson, chooseFirstAnswer, newStudentEmail, questionTotal, sampleExam, signIn } from './support';

/**
 * Screenshots of the built system for the owner (not a test of behaviour). Runs after the other specs, makes sample
 * lessons through the API and saves full-page PNGs to test-results/screenshots/, which CI uploads as e2e-report.
 */
const OUT = 'test-results/screenshots';

async function shot(page: Page, name: string) {
  await page.waitForLoadState('load');
  await expect(page.locator('[aria-busy="true"], .animate-shimmer')).toHaveCount(0);
  await page.waitForTimeout(400);
  await page.screenshot({ path: `${OUT}/${name}.png`, fullPage: true });
}

/** Opens a page and photographs it; one page failing doesn't stop the rest. */
async function visit(page: Page, path: string, name: string) {
  try {
    await page.goto(path);
    await expect(page.locator('h1').first()).toBeVisible();
    await shot(page, name);
  } catch (e) {
    console.log(`screenshot ${name} skipped: ${String(e).slice(0, 200)}`);
  }
}

const t = (text: string, marks?: string[]) => ({
  type: 'text',
  text,
  ...(marks ? { marks: marks.map((m) => ({ type: m })) } : {}),
});
const p = (...content: object[]) => ({ type: 'paragraph', content });
const h = (level: number, text: string) => ({ type: 'heading', attrs: { level }, content: [t(text)] });
const bullets = (...items: string[]) => ({
  type: 'bulletList',
  content: items.map((i) => ({ type: 'listItem', content: [p(t(i))] })),
});
const cell = (type: string, text: string) => ({ type, content: [p(t(text))] });
const table = (head: string[], ...rows: string[][]) => ({
  type: 'table',
  content: [
    { type: 'tableRow', content: head.map((x) => cell('tableHeader', x)) },
    ...rows.map((r) => ({ type: 'tableRow', content: r.map((x) => cell('tableCell', x)) })),
  ],
});

const microscopes = {
  type: 'doc',
  content: [
    h(2, 'Magnification and resolution'),
    p(
      t('Magnification', ['bold']),
      t(' is how many times larger the image is than the real object. '),
      t('Resolution', ['bold']),
      t(' is the smallest distance between two points that can still be seen as separate.'),
    ),
    { type: 'equation', attrs: { latex: '\\text{magnification} = \\frac{\\text{image size}}{\\text{actual size}}' } },
    table(
      ['Feature', 'Light microscope', 'Electron microscope'],
      ['Maximum magnification', 'about ×1500', 'about ×250 000'],
      ['Resolution', '200 nm', '0.5 nm'],
      ['Specimens', 'living or dead', 'dead only (vacuum)'],
    ),
    {
      type: 'callout',
      attrs: { tone: 'misconception' },
      content: [p(t('A higher magnification does not show more detail unless the resolution also improves.'))],
    },
    h(3, 'Units you will use'),
    bullets('1 mm = 1000 µm', '1 µm = 1000 nm', 'Cells are usually measured in micrometres (µm)'),
    {
      type: 'question',
      attrs: {
        kind: 'MCQ',
        prompt: 'An image of a cell is 50 mm long. The cell is 25 µm long. What is the magnification?',
        options: [
          { text: '×200', correct: false },
          { text: '×2000', correct: true },
          { text: '×20 000', correct: false },
        ],
        hint: 'Convert both lengths to µm first.',
        feedback: '50 mm = 50 000 µm, and 50 000 ÷ 25 = 2000.',
      },
    },
    {
      type: 'summary',
      content: [bullets('Magnification enlarges; resolution separates', 'Electron microscopes resolve far finer detail')],
    },
  ],
};

const memory = {
  type: 'doc',
  content: [
    h(2, 'Remember it'),
    p(t('M = I / A', ['bold']), t(' — "I Am Magnified": Image over Actual.')),
    bullets('Light: colour, living cells, low resolution', 'Electron: black and white, dead cells, high resolution'),
  ],
};

test('screenshots of the developed system', async ({ page, browser }) => {
  test.setTimeout(600_000);
  const stamp = Date.now().toString(36);

  // ---- admin: a Biology category with lessons ----
  await signIn(page, ADMIN_EMAIL, 'E2E Admin', '/admin');
  const category = await apiJson<{ id: string; slug: string }>(page, 'POST', '/admin/catalog/categories', {
    name: 'Cambridge Biology',
    slug: `cambridge-biology-${stamp}`,
    description: 'Cambridge International AS & A Level Biology 9700',
    displayOrder: 1,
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
  const publishItem = (n: Item) =>
    apiJson(page, 'PUT', `/admin/lessons/nodes/${n.id}`, {
      version: n.version,
      title: n.title,
      slug: n.slug,
      description: null,
      externalId: null,
      state: 'PUBLISHED',
      freeOverride: null,
    });
  const biology = await add(null, 'AS Level Biology');
  const cells = await add(biology.id, '1 Cell structure');
  const subtopics = [
    await add(cells.id, '1.1 The microscope in cell studies'),
    await add(cells.id, '1.2 Cells as the basic units of living organisms'),
    await add(cells.id, '1.3 Viruses'),
  ];
  const molecules = await add(biology.id, '2 Biological molecules');
  const paid = [await add(molecules.id, '2.1 Testing for biological molecules'), await add(molecules.id, '2.2 Carbohydrates')];
  for (const n of [biology, cells, ...subtopics, molecules, ...paid]) await publishItem(n);

  const sections = await apiJson<{ sections: { id: string; key: string }[] }>(
    page,
    'GET',
    `/admin/lessons/categories/${c}/sections`,
  );
  const section = (key: string) => sections.sections.find((s) => s.key === key)?.id;
  const topic = (node: string, key: string, title: string) =>
    apiJson<{ id: string }>(page, 'POST', `/admin/lessons/nodes/${node}/topics`, { sectionId: section(key), title });
  const write = async (topicId: string, body: object, publish: boolean) => {
    const opened = await apiJson<{ document: { id: string } }>(page, 'POST', `/admin/lessons/topics/${topicId}/draft`);
    const d = opened.document.id;
    await apiJson(page, 'PUT', `/admin/lessons/documents/${d}/draft`, { body }, { 'If-Match': '"0"' });
    await apiJson(page, 'POST', `/admin/lessons/documents/${d}/submit`, undefined, { 'If-Match': '"1"' });
    if (publish) {
      await apiJson(page, 'POST', `/review/lessons/documents/${d}/versions/1/approve`);
      await apiJson(page, 'POST', `/admin/lessons/documents/${d}/versions/1/publish`);
    }
    return d;
  };
  const first = subtopics[0]!;
  const core = await topic(first.id, 'learn', 'Core explanation');
  const coreDoc = await write(core.id, microscopes, true);
  const boost = await topic(first.id, 'memory-booster', 'Quick memory hooks');
  await write(boost.id, memory, true);
  for (const s of [subtopics[1]!, subtopics[2]!, ...paid]) {
    const tp = await topic(s.id, 'learn', 'Core explanation');
    await write(
      tp.id,
      { type: 'doc', content: [h(2, s.title.replace(/^[\d.]+ /, '')), p(t('Lesson text for this subtopic.'))] },
      true,
    );
  }
  // a second version waiting for review, to show the review screen and its changes
  await apiJson(page, 'POST', `/admin/lessons/topics/${core.id}/draft`);
  const edited = structuredClone(microscopes);
  edited.content.splice(
    2,
    0,
    p(t('Light microscopes use visible light; electron microscopes use a beam of electrons.')) as never,
  );
  await apiJson(page, 'PUT', `/admin/lessons/documents/${coreDoc}/draft`, { body: edited }, { 'If-Match': '"0"' });
  await apiJson(page, 'POST', `/admin/lessons/documents/${coreDoc}/submit`, undefined, { 'If-Match': '"1"' });

  await page.setViewportSize({ width: 1440, height: 900 });
  const exam = await sampleExam(page);
  for (const [path, name] of [
    ['/admin', '20-admin-overview'],
    ['/admin/exams', '21-admin-exams'],
    [`/admin/exams/${exam.id}`, '22-admin-exam-settings'],
    ['/admin/questions', '23-admin-question-bank'],
    ['/admin/categories', '24-admin-categories'],
    ['/admin/plans', '25-admin-plans'],
    ['/admin/payments', '26-admin-payments'],
    ['/admin/users', '27-admin-users'],
    ['/admin/ai', '28-admin-ai'],
    ['/admin/learning', '40-admin-learning'],
    [`/admin/learning/${c}`, '41-admin-learning-category'],
    [`/admin/learning/${c}/items/${first.id}`, '42-admin-learning-topics'],
    [`/admin/learning/${c}/chapters/${cells.id}/display`, '43-admin-learning-layout'],
    [`/admin/learning/${c}/prompts`, '44-admin-learning-prompts'],
    [`/admin/learning/${c}/media`, '45-admin-learning-media'],
    [`/admin/learning/${c}/studio?node=${first.id}&topic=${core.id}`, '46-content-studio'],
    ['/review/lessons', '47-lesson-review-queue'],
    [`/review/lessons/${coreDoc}/2`, '48-lesson-review'],
  ] as const)
    await visit(page, path, name);
  try {
    await page.goto(`/review/lessons/${coreDoc}/2`);
    await page.getByRole('tab', { name: 'Changes' }).click();
    await shot(page, '49-lesson-review-changes');
  } catch (e) {
    console.log(`review changes skipped: ${String(e).slice(0, 200)}`);
  }

  // ---- a visitor and a student ----
  const visitor = await browser.newContext({ baseURL: test.info().project.use.baseURL, viewport: { width: 1440, height: 900 } });
  const v = await visitor.newPage();
  await visit(v, '/', '01-home');
  await visit(v, '/exams', '02-exam-catalogue');
  await visit(v, `/exams/${exam.slug}`, '03-exam-page');
  await visit(v, '/plans', '04-plans');
  await visitor.close();

  const student = await browser.newContext({ baseURL: test.info().project.use.baseURL, viewport: { width: 1440, height: 900 } });
  const s = await student.newPage();
  await signIn(s, newStudentEmail('shots'), 'Nimal Perera');
  // practice: answer two questions, then results
  try {
    await s.goto(`/exams/${exam.slug}/start/practice`);
    await shot(s, '05-practice-setup');
    await s.getByRole('button', { name: 'Start practice' }).click();
    await expect(s.getByText(/^Question 1 of \d+$/).first()).toBeVisible();
    await shot(s, '06-practice-question');
    const total = await questionTotal(s);
    for (let n = 1; n <= total; n++) {
      await expect(s.getByText(`Question ${n} of ${total}`, { exact: true })).toBeVisible();
      if ((await chooseFirstAnswer(s)) === 'multi') await s.getByRole('button', { name: 'Check answer' }).click();
      await expect(s.getByText(/^(Correct — your answer|Correct answer)$/).first()).toBeVisible();
      if (n === 1) await shot(s, '07-practice-feedback');
      if (n < total) await s.getByRole('button', { name: 'Next question' }).click();
    }
    await s.getByRole('button', { name: 'See results' }).click();
    await s.getByRole('dialog').getByRole('button', { name: 'See results' }).click();
    await expect(s.locator('h1').first()).toBeVisible();
    await shot(s, '08-practice-results');
  } catch (e) {
    console.log(`practice skipped: ${String(e).slice(0, 200)}`);
  }
  await visit(s, `/exams/${exam.slug}/start/mock`, '09-mock-exam-setup');
  await visit(s, '/dashboard', '10-student-dashboard');
  await visit(s, '/progress', '11-progress');
  await visit(s, '/account', '12-account');

  const subtopicPath = `/learn/${category.slug}/chapters/${cells.id}/subtopics/${first.id}`;
  await visit(s, '/learn', '30-learn');
  await visit(s, `/learn/${category.slug}`, '31-learn-category');
  await visit(s, `/learn/${category.slug}/chapters/${cells.id}`, '32-learn-chapter');
  await visit(s, subtopicPath, '33-learn-lesson');
  try {
    await s.getByLabel('×2000', { exact: true }).first().check();
    await s.getByRole('button', { name: 'Check answer' }).first().click();
    await s.getByRole('button', { name: 'Mark as done' }).first().click();
    await s
      .getByRole('button', { name: /^Save / })
      .first()
      .click();
    await shot(s, '34-learn-lesson-answered-done-saved');
  } catch (e) {
    console.log(`lesson actions skipped: ${String(e).slice(0, 200)}`);
  }
  await visit(s, `/learn/${category.slug}/chapters/${molecules.id}`, '35-learn-locked-chapter');
  await visit(s, '/learn/saved', '36-learn-saved');

  // the navbar's Learning menu, a section's page, and the lesson in tabs
  try {
    await s.goto('/dashboard');
    await s.getByRole('navigation', { name: 'Main' }).getByRole('button', { name: 'Learning' }).click();
    await expect(s.getByRole('navigation', { name: 'Learning' })).toBeVisible();
    await s.waitForTimeout(400);
    await s.screenshot({ path: `${OUT}/50-navbar-learning-menu.png` });
    await s.keyboard.press('Escape');
  } catch (e) {
    console.log(`menu skipped: ${String(e).slice(0, 200)}`);
  }
  await visit(s, `/learn/${category.slug}/sections/memory-booster`, '51-section-memory-booster');
  await visit(s, subtopicPath, '52-lesson-tabs-learn');
  await visit(s, `${subtopicPath}?section=memory-booster`, '53-lesson-tabs-memory-booster');

  await s.setViewportSize({ width: 390, height: 844 });
  await visit(s, subtopicPath, '37-mobile-lesson');
  await visit(s, '/dashboard', '13-mobile-dashboard');
  try {
    await s.getByRole('navigation', { name: 'Main' }).getByRole('button', { name: 'Learning' }).click();
    await expect(s.getByRole('navigation', { name: 'Learning' })).toBeVisible();
    await s.waitForTimeout(400);
    await s.screenshot({ path: `${OUT}/54-mobile-learning-menu.png` });
  } catch (e) {
    console.log(`mobile menu skipped: ${String(e).slice(0, 200)}`);
  }
  await student.close();

  // the pictures also go into the log as text, for readers that can't download the artifact
  for (const f of readdirSync(OUT).sort()) {
    const b64 = readFileSync(`${OUT}/${f}`).toString('base64');
    for (let i = 0; i < b64.length; i += 3000) console.log(`SHOT ${f} ${i / 3000} ${b64.slice(i, i + 3000)}`);
  }
});
