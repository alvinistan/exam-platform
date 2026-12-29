import { expect, test } from '@playwright/test';
import { ADMIN_EMAIL, apiJson, newStudentEmail, signIn } from './support';

/**
 * Learning area Phase 2 (ADR-021): an admin sets up Learning for a new category through the admin screens (levels,
 * tree, publishing) with no code change, students then find it under Learn, and the category can no longer be
 * deleted while lessons are published.
 */
test('admin builds a lesson tree; students find it under Learn', async ({ page, browser }) => {
  const stamp = Date.now().toString(36);
  const name = `Learning e2e ${stamp}`;
  await signIn(page, ADMIN_EMAIL, 'E2E Admin', '/admin/learning');
  const category = await apiJson<{ id: string; slug: string }>(page, 'POST', '/admin/catalog/categories', {
    name,
    slug: `learning-e2e-${stamp}`,
    description: 'Lessons built by the end-to-end tests',
    displayOrder: 900,
  });

  await page.goto('/admin/learning');
  await page.getByRole('link', { name: `Set up Learning for ${name}` }).click();
  await page.getByRole('button', { name: 'Set up Learning' }).click();
  await expect(page.getByRole('button', { name: 'Save settings' })).toBeVisible();
  // the suggested levels: Subject → Chapter → Subtopic
  await page.getByRole('button', { name: 'Save levels' }).click();
  await expect(page.getByText('Levels saved.')).toBeVisible();

  await page.getByRole('button', { name: 'Add subject' }).click();
  let dialog = page.getByRole('dialog', { name: 'Add a subject' });
  await dialog.getByLabel('Title').fill('Biology');
  await dialog.getByRole('button', { name: 'Add' }).click();
  await expect(page.getByText('“Biology” added as a draft.')).toBeVisible();

  for (const chapter of ['Cell structure', 'Biological molecules']) {
    await page.getByRole('button', { name: 'Add chapter to Biology' }).click();
    dialog = page.getByRole('dialog', { name: 'Add a chapter' });
    await dialog.getByLabel('Title').fill(chapter);
    await dialog.getByRole('button', { name: 'Add' }).click();
    await expect(page.getByText(`“${chapter}” added as a draft.`)).toBeVisible();
  }
  for (const item of ['Biology', 'Cell structure', 'Biological molecules']) {
    await page.getByRole('button', { name: `Edit ${item}` }).click();
    dialog = page.getByRole('dialog', { name: /^Edit / });
    await dialog.getByLabel('State').selectOption('PUBLISHED');
    await dialog.getByRole('button', { name: 'Save' }).click();
    await expect(page.getByText(`“${item}” saved.`)).toBeVisible();
  }

  // A student (any visitor, in fact) finds it under Courses in the main navigation.
  const student = await browser.newContext({ baseURL: test.info().project.use.baseURL });
  const studentPage = await student.newPage();
  await signIn(studentPage, newStudentEmail('learner'), 'E2E Learner');
  await studentPage.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Courses' }).click();
  await studentPage.getByRole('link', { name: new RegExp(name) }).click();
  await expect(studentPage.getByRole('heading', { level: 1, name })).toBeVisible();
  const chapters = studentPage.getByRole('list', { name: 'Chapters' });
  // the first chapter of the subject is free (owner decision, 5 Dec 2026)
  await expect(chapters.getByRole('link', { name: /Cell structure/ })).toContainText('Free');
  await expect(chapters.getByRole('link', { name: /Biological molecules/ })).not.toContainText('Free');
  await chapters.getByRole('link', { name: /Cell structure/ }).click();
  await expect(studentPage.getByRole('heading', { level: 1, name: 'Cell structure' })).toBeVisible();
  await student.close();

  // Published lessons keep the category from being deleted.
  const preview = await apiJson<{ lessons: { nodes: number; publishedNodes: number }; blockers: string[] }>(
    page,
    'GET',
    `/admin/catalog/categories/${category.id}/deletion`,
  );
  expect(preview.lessons).toEqual({ nodes: 3, publishedNodes: 3 });
  expect(preview.blockers.join(' ')).toContain('published lesson item');
});

/**
 * Learning Phase 4 (DESIGN §3.3): a new category starts with the default sections as data; a chapter can hide one
 * for everything inside it, and a subtopic gets its own topics.
 */
test('admin configures sections and a subtopic’s topics', async ({ page }) => {
  const stamp = Date.now().toString(36);
  const name = `Sections e2e ${stamp}`;
  await signIn(page, ADMIN_EMAIL, 'E2E Admin', '/admin/learning');
  await apiJson(page, 'POST', '/admin/catalog/categories', {
    name,
    slug: `sections-e2e-${stamp}`,
    description: 'Sections set up by the end-to-end tests',
    displayOrder: 901,
  });
  await page.goto('/admin/learning');
  await page.getByRole('link', { name: `Set up Learning for ${name}` }).click();
  await page.getByRole('button', { name: 'Set up Learning' }).click();
  await page.getByRole('button', { name: 'Save levels' }).click();
  await expect(page.getByText('Levels saved.')).toBeVisible();

  const sections = page.getByRole('list', { name: 'Sections' });
  await expect(sections.getByRole('listitem')).toHaveCount(9);
  await expect(sections.getByRole('listitem').first()).toContainText('Learn');
  await expect(sections.getByRole('listitem').last()).toContainText('Mistake Revision');

  for (const [button, dialogName, title] of [
    ['Add subject', 'Add a subject', 'Biology'],
    ['Add chapter to Biology', 'Add a chapter', 'Cell structure'],
    ['Add subtopic to Cell structure', 'Add a subtopic', 'Microscopes'],
  ] as const) {
    await page.getByRole('button', { name: button }).click();
    const dialog = page.getByRole('dialog', { name: dialogName });
    await dialog.getByLabel('Title').fill(title);
    await dialog.getByRole('button', { name: 'Add' }).click();
    await expect(page.getByText(`“${title}” added as a draft.`)).toBeVisible();
  }

  // the chapter hides Calculation Master for everything inside it
  await page.getByRole('button', { name: 'Sections in Cell structure' }).click();
  const overrides = page.getByRole('dialog', { name: 'Sections in “Cell structure”' });
  await overrides.getByLabel('Show Calculation Master').selectOption('off');
  await overrides.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText('Sections in “Cell structure” saved.')).toBeVisible();

  await page.getByRole('link', { name: 'Topics of Microscopes' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Microscopes' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Calculation Master' }).locator('..')).toContainText('Hidden here');
  await page.getByLabel('New topic in Learn').fill('Core Explanation');
  await page.getByLabel('New topic in Learn').press('Enter');
  await expect(page.getByRole('list', { name: 'Topics in Learn' })).toContainText('Core Explanation');

  // Learning Phase 7: write the topic's lesson in the Content Studio; it saves itself and is there after a reload
  await page.getByRole('link', { name: 'Write the lesson for Core Explanation' }).click();
  await page.getByRole('button', { name: 'Start writing' }).click();
  const editor = page.getByRole('textbox', { name: 'Lesson for Core Explanation' });
  await editor.click();
  await editor.pressSequentially('A light microscope magnifies up to about 1500 times.');
  await expect(page.getByRole('status').filter({ hasText: /Saved at/ })).toBeVisible({ timeout: 15_000 });
  await page.reload();
  await expect(page.getByRole('textbox', { name: 'Lesson for Core Explanation' })).toContainText('about 1500 times');
  await expect(page.getByRole('list', { name: 'Topics in Learn' })).toContainText('Draft');

  // Learning Phase 9: send it for review, approve it in the review screen, and publish it
  await page.getByRole('button', { name: 'Send for review' }).click();
  await expect(page.getByText('Version 1 is in review')).toBeVisible();
  await page.getByRole('link', { name: 'Open it in review' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Core Explanation' })).toBeVisible();
  await expect(page.getByLabel(/Lesson for Core Explanation, version 1/)).toContainText('about 1500 times');
  await page.getByRole('button', { name: 'Approve' }).click();
  await page.getByRole('dialog', { name: 'Approve this lesson?' }).getByRole('button', { name: 'Approve' }).click();
  await page.getByRole('button', { name: 'Publish' }).click();
  await page.getByRole('dialog', { name: 'Publish version 1?' }).getByRole('button', { name: 'Publish' }).click();
  await expect(page.getByText('Students now see version 1.')).toBeVisible();
});

/**
 * Learning Phase 5 (DESIGN §3.4, §4): a chapter's page layout is set in its Display Settings; a signed-in student reads
 * a free chapter's subtopic in that layout, and a paid chapter shows its titles locked with a way to the plans.
 */
test('students read a free chapter in its layout; a paid chapter stays locked', async ({ page, browser }) => {
  const stamp = Date.now().toString(36);
  const name = `Layout e2e ${stamp}`;
  await signIn(page, ADMIN_EMAIL, 'E2E Admin', '/admin/learning');
  const category = await apiJson<{ id: string; slug: string }>(page, 'POST', '/admin/catalog/categories', {
    name,
    slug: `layout-e2e-${stamp}`,
    description: 'Layouts checked by the end-to-end tests',
    displayOrder: 902,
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
  const publish = (n: Item) =>
    apiJson(page, 'PUT', `/admin/lessons/nodes/${n.id}`, {
      version: n.version,
      title: n.title,
      slug: n.slug,
      description: null,
      externalId: null,
      state: 'PUBLISHED',
      freeOverride: null,
    });
  const biology = await add(null, 'Biology');
  const cells = await add(biology.id, 'Cell structure');
  const molecules = await add(biology.id, 'Biological molecules');
  const microscopes = await add(cells.id, 'Microscopes');
  const foodTests = await add(molecules.id, 'Food tests');
  for (const n of [biology, cells, molecules, microscopes, foodTests]) await publish(n);
  // students are offered only the resources that have a topic in them
  const { sections } = await apiJson<{ sections: { id: string; key: string }[] }>(page, 'GET', `/admin/lessons/categories/${c}/sections`);
  for (const n of [microscopes, foodTests]) {
    for (const key of ['learn', 'memory-booster']) {
      const sectionId = sections.find((s) => s.key === key)?.id;
      await apiJson(page, 'POST', `/admin/lessons/nodes/${n.id}/topics`, { sectionId, title: `Topic for ${key}` });
    }
  }

  // the admin gives the free chapter an Accordion layout, one section open at a time
  await page.goto(`/admin/learning/${c}/chapters/${cells.id}/display`);
  await page.getByRole('radio', { name: 'Accordion' }).check();
  await page.getByLabel('Sections open at a time').selectOption('ONE');
  await page.getByRole('button', { name: 'Save layout' }).click();
  await expect(page.getByText('Version 1')).toBeVisible();

  const student = await browser.newContext({ baseURL: test.info().project.use.baseURL });
  const studentPage = await student.newPage();
  await signIn(studentPage, newStudentEmail('reader'), 'E2E Reader');
  await studentPage.goto(`/learn/${category.slug}/chapters/${cells.id}`);
  await studentPage.getByRole('link', { name: 'Microscopes' }).last().click(); // the list (the sidebar has it too)
  await expect(studentPage.getByRole('heading', { level: 1, name: 'Microscopes' })).toBeVisible();
  const lesson = studentPage.getByRole('main');
  const learn = lesson.getByRole('button', { name: /^Concept Notes/ });
  const memory = lesson.getByRole('button', { name: /^Memory Boosters/ });
  await expect(learn).toHaveAttribute('aria-expanded', 'true');
  await memory.click();
  await expect(memory).toHaveAttribute('aria-expanded', 'true');
  await expect(learn).toHaveAttribute('aria-expanded', 'false');

  // the paid chapter: titles only, locked, with a way to the plans
  await studentPage.goto(`/learn/${category.slug}/chapters/${molecules.id}/subtopics/${foodTests.id}`);
  await expect(studentPage.getByRole('heading', { level: 1, name: 'Food tests' })).toBeVisible();
  await expect(studentPage.getByText('This chapter is included with a plan')).toBeVisible();
  await expect(studentPage.getByRole('link', { name: 'View eligible plans' })).toHaveAttribute('href', '/plans');
  await expect(studentPage.getByRole('navigation', { name: 'Sections' })).toBeAttached(); // Scroll, the category default
  await student.close();
});
