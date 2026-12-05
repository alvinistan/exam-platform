import { readFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';
import { audit } from './audit';
import {
  ADMIN_EMAIL,
  SAMPLE_TITLE,
  api,
  apiJson,
  chooseFirstAnswer,
  newStudentEmail,
  questionTotal,
  sampleExam,
  signIn,
  upload,
} from './support';

/**
 * AI extension Phase 14: the AI content layer from a textbook to a guest answering its questions, on the whole stack.
 * The AI provider is e2e/fake-ai (OpenAI API, free models, no budget): writing and checking follow the same rules,
 * prompts and limits as with a real provider. The steps an administrator takes on screen are done on screen; set-up
 * the test isn't about goes through the API.
 *
 * Textbook → read → chapters approved → indexed with meaning search → question writing → independent answer check →
 * sent to the Free Public bank → reviewed and published → a labelled diagram adds picture questions → the exam is
 * opened to guests → a guest, not signed in, practises with those questions → the AI overview shows what it cost.
 */

// The second test uses the guest exam and Free Public questions the first one makes.
test.describe.configure({ mode: 'serial' });

const FIXTURES = new URL('../fixtures/', import.meta.url);
const TARGET_TOPIC = 'Plant Biology';

interface Id {
  id: string;
}
interface Version {
  version: number;
}
interface Model extends Id {
  provider: string;
}
interface TaskSetting extends Version {
  task: string;
}
interface Structure {
  version: { processingStatus: string; processingError?: string | null };
  sections: { id: string; title: string }[];
  approvalBlockers: string[];
}
interface Graph {
  nodes: { id: string; name: string; kind: string; status: string }[];
}
interface Labels extends Version {
  revision: number;
}

function file(name: string, type: string) {
  return { name, type, base64: readFileSync(new URL(name, FIXTURES)).toString('base64') };
}

/** Registers a free model, or finds it when an earlier run already did. */
async function addModel(page: Page, body: { provider: string; model: string } & Record<string, unknown>): Promise<Model> {
  const known = (await apiJson<(Model & { model: string })[]>(page, 'GET', '/admin/ai/models')).find(
    (m) => m.provider === body.provider && m.model === body.model,
  );
  return known ?? apiJson<Model>(page, 'POST', '/admin/ai/models', { free: true, ...body });
}

async function useModel(page: Page, task: string, modelId: string) {
  const tasks = await apiJson<TaskSetting[]>(page, 'GET', '/admin/ai/settings/tasks');
  const current = tasks.find((t) => t.task === task);
  await apiJson(page, 'PUT', `/admin/ai/settings/tasks/${task}`, { modelId }, { 'If-Match': String(current?.version ?? 0) });
}

/** Uploads a material and waits until it has been read. */
async function addMaterial(page: Page, curriculumId: string, title: string, type: string, f: ReturnType<typeof file>) {
  const r = await upload(page, '/admin/ai/materials', f, {
    curriculumId,
    title,
    type,
    source: 'Written for the tests',
    licence: 'Own work',
  });
  expect(r.status, r.body).toBe(201);
  const { id } = JSON.parse(r.body) as Id;
  await expect
    .poll(async () => (await apiJson<Structure>(page, 'GET', `/admin/ai/materials/${id}/structure`)).version.processingStatus, {
      timeout: 60_000,
      message: `${title} is read`,
    })
    .toBe('COMPLETED');
  return id;
}

test('AI content: a textbook becomes checked, reviewed questions that a guest can practise', async ({ page }) => {
  test.setTimeout(300_000);
  const exam = await sampleExam(page);
  await signIn(page, ADMIN_EMAIL, 'E2E Admin', '/admin');

  const bank = await apiJson<{ configured: boolean }>(page, 'GET', '/admin/ai/question-bank/status');
  expect(bank.configured, 'KNOWLEDGE_SERVICE_CLIENT_SECRET is set for the e2e stack').toBe(true);

  let curriculumId = '';
  let bookId = '';
  await test.step('free models: embeddings and writing from one provider, checking from another', async () => {
    const embedding = await addModel(page, {
      provider: 'OPENAI',
      model: 'e2e-embedding',
      displayName: 'E2E embeddings',
      forEmbedding: true,
    });
    const writer = await addModel(page, { provider: 'OPENAI', model: 'e2e-writer', displayName: 'E2E writer', forText: true });
    const checker = await addModel(page, {
      provider: 'COMPATIBLE',
      model: 'e2e-checker',
      displayName: 'E2E checker',
      forText: true,
    });
    await useModel(page, 'EMBEDDING', embedding.id);
    await useModel(page, 'GENERATION', writer.id);
    await useModel(page, 'VALIDATION', checker.id);
  });

  await test.step('upload a textbook; its chapters are found, approved, and the book is indexed', async () => {
    curriculumId = (
      await apiJson<Id>(page, 'POST', '/admin/ai/curricula', {
        board: 'E2E Board',
        level: 'O/L',
        subject: `Biology ${Date.now()}`,
      })
    ).id;
    bookId = await addMaterial(page, curriculumId, 'E2E Biology Notes', 'TEXTBOOK', file('biology-notes.pdf', 'application/pdf'));
    const structure = await apiJson<Structure>(page, 'GET', `/admin/ai/materials/${bookId}/structure`);
    expect(structure.sections.map((s) => s.title)).toEqual(
      expect.arrayContaining([expect.stringContaining('Photosynthesis'), expect.stringContaining('Respiration')]),
    );
    await apiJson(page, 'POST', `/admin/ai/materials/${bookId}/sections/approve-proposed`);
    await apiJson(page, 'POST', `/admin/ai/materials/${bookId}/approve`);
    await expect
      .poll(
        async () => {
          const idx = await apiJson<{ chunks?: number; embedded?: number; pieces?: number }>(
            page,
            'GET',
            `/admin/ai/materials/${bookId}/index`,
          );
          return JSON.stringify(idx);
        },
        { timeout: 60_000, message: 'the book is indexed with embeddings' },
      )
      .toMatch(/"embedded":\s*[1-9]/);
  });

  await test.step('material search finds the book by keywords and meaning', async () => {
    await page.goto('/admin/ai/search');
    await expect(page.getByRole('heading', { name: 'Material search', level: 1 })).toBeVisible();
    await page.getByLabel('Search for').fill('where does photosynthesis happen in a leaf');
    await page.getByRole('button', { name: 'Search' }).click();
    await expect(page.getByRole('heading', { name: /pieces? found/ })).toBeVisible();
    await expect(page.getByText('Keywords and meaning')).toBeVisible();
    await expect(page.getByText(/chloroplasts of leaf cells/).first()).toBeVisible();
  });

  let requestId = '';
  await test.step('AI writes four questions about the photosynthesis chapter', async () => {
    const graph = await apiJson<Graph>(page, 'GET', `/admin/ai/graph?curriculumId=${curriculumId}`);
    const chapter = graph.nodes.find((n) => n.name.includes('Photosynthesis'));
    expect(chapter, 'the knowledge map has the chapter').toBeTruthy();
    if (chapter!.status !== 'APPROVED')
      await apiJson(page, 'POST', `/admin/ai/graph/approve-proposed?curriculumId=${curriculumId}`);
    requestId = (
      await apiJson<{ request: Id }>(page, 'POST', '/admin/ai/generation', {
        nodeId: chapter!.id,
        mode: 'NEW',
        count: 4,
        difficulty: 'SIMPLE',
        subject: 'Science',
        module: 'Science',
        topic: TARGET_TOPIC,
      })
    ).request.id;
    await page.goto(`/admin/ai/writing/${requestId}`);
    await expect(page.getByText(/4 of 4 written/)).toBeVisible({ timeout: 60_000 });
    await expect(page.getByText(/Which word completes this sentence from the textbook\?/).first()).toBeVisible();
    await audit(page, 'writing-request');
  });

  await test.step('a different model checks every answer blind, and agrees', async () => {
    await page.getByRole('button', { name: 'Check answers (4)' }).click();
    const dialog = page.getByRole('dialog', { name: 'Check answers' });
    await dialog.getByRole('button', { name: 'Start checking' }).click();
    await expect(dialog).toBeHidden();
    await expect(page.getByRole('button', { name: 'Send ready questions (4)' })).toBeEnabled({ timeout: 60_000 });
  });

  await test.step('the checked questions go to the Free Public bank as drafts', async () => {
    await page.getByRole('button', { name: 'Send ready questions (4)' }).click();
    const dialog = page.getByRole('dialog', { name: 'Send to the question bank' });
    await dialog.getByLabel('Exam topic').selectOption({ label: TARGET_TOPIC });
    await dialog.getByLabel('Bank').selectOption('TRIAL');
    await dialog.getByRole('button', { name: 'Send 4' }).click();
    await expect(page.getByText('4 sent to the question bank.')).toBeVisible();
  });

  await test.step('a labelled diagram adds picture questions, with no AI', async () => {
    const imageId = await addMaterial(page, curriculumId, 'E2E Leaf cell', 'IMAGE', file('leaf-cell.png', 'image/png'));
    const base = `/admin/ai/images/${imageId}/labels`;
    const markers = [
      { letter: 'A', x: 0.2, y: 0.3, text: 'cell wall' },
      { letter: 'B', x: 0.5, y: 0.5, text: 'nucleus' },
      { letter: 'C', x: 0.7, y: 0.3, text: 'chloroplast' },
      { letter: 'D', x: 0.4, y: 0.75, text: 'vacuole' },
    ];
    const saved = await apiJson<Labels>(page, 'PUT', base, { markers }, { 'If-Match': '0' });
    const approved = await apiJson<Labels>(
      page,
      'POST',
      `${base}/approve`,
      { revision: saved.revision },
      { 'If-Match': String(saved.version) },
    );
    expect(approved.revision).toBe(1);
    const topicId = await examTopicId(page);
    const sent = await apiJson<{ sent: number }>(page, 'POST', `${base}/1/send`, { topicId, bank: 'TRIAL' });
    expect(sent.sent).toBe(8);

    await page.goto(`/admin/ai/images/${imageId}`);
    await expect(page.locator('h1').first()).toBeVisible();
    await expect(page.getByRole('img').first()).toBeVisible();
    await audit(page, 'label-editor');
    await page.goto(`/admin/library/${bookId}`);
    await expect(page.getByRole('heading', { name: 'E2E Biology Notes', level: 1 })).toBeVisible();
    await audit(page, 'material');
  });

  await test.step('a person reviews and publishes every question', async () => {
    let published = 0;
    let sawPicture = false;
    for (;;) {
      await page.goto('/review');
      await expect(page.getByRole('heading', { name: 'Review AI-written questions', level: 1 })).toBeVisible();
      const next = page.getByRole('link', { name: /completes this sentence|which letter shows|part labelled/i });
      await expect(next.first().or(page.getByText('Nothing to review'))).toBeVisible();
      if ((await next.count()) === 0) break;
      await next.first().click();
      await expect(page.getByRole('heading', { name: 'AI-written question', exact: true, level: 1 })).toBeVisible();
      if (published === 0) {
        // what the reviewer sees: the evidence it was written from
        await expect(page.getByText(/E2E Biology Notes|E2E Leaf cell/).first()).toBeVisible();
        await audit(page, 'review-question');
      }
      const picture = page.getByRole('img', { name: /^Diagram/ });
      if (!sawPicture && (await page.getByText(/In the diagram/).count()) > 0) {
        // a label question shows its picture, with letters only, described without naming a part
        await expect(picture).toBeVisible();
        await audit(page, 'review-picture-question');
        sawPicture = true;
      }
      await page.getByRole('button', { name: 'Approve' }).click();
      await expect(page.getByText('Approved. An administrator can publish it now.')).toBeVisible();
      await page.getByRole('button', { name: 'Publish' }).click();
      await expect(page.getByText('Published. Students can get this question now.')).toBeVisible();
      published++;
      expect(published).toBeLessThanOrEqual(12);
    }
    expect(published).toBe(12);
    expect(sawPicture).toBe(true);
  });

  await test.step('the exam is opened to guests', async () => {
    await apiJson(page, 'PUT', `/admin/catalog/exams/${exam.id}/guest-access`, { enabled: true });
  });

  await test.step('a guest, not signed in, practises with the published AI and diagram questions', async () => {
    await page.context().clearCookies();
    await page.goto(`/exams/${exam.slug}`);
    await expect(page.getByRole('heading', { name: SAMPLE_TITLE, level: 1 })).toBeVisible();
    await page.getByRole('link', { name: 'Try it free, no sign-in' }).first().click();
    await expect(page.getByRole('heading', { name: 'Start a practice', level: 1 })).toBeVisible();
    await expect(page.getByText(/No sign-in needed/)).toBeVisible();
    await audit(page, 'guest-start');
    await page.getByRole('button', { name: 'Start practice' }).click();
    await page.waitForURL(/\/try\/attempts\/[0-9a-f-]+$/);
    const total = await questionTotal(page);
    expect(total).toBeGreaterThan(0);
    const seen: string[] = [];
    for (let n = 1; n <= total; n++) {
      await expect(page.getByText(`Question ${n} of ${total}`, { exact: true })).toBeVisible();
      seen.push((await page.locator('body').textContent()) ?? '');
      if (n === 1) await audit(page, 'guest-question');
      if ((await chooseFirstAnswer(page)) === 'multi') await page.getByRole('button', { name: 'Check answer' }).click();
      await expect(page.getByText(/^(Correct — your answer|Correct answer)$/).first()).toBeVisible();
      if (n < total) await page.getByRole('button', { name: 'Next question' }).click();
    }
    // Guests only ever get Free Public bank questions: here, the ones this journey wrote and published.
    expect(seen.every((t) => /completes this sentence|which letter shows|part labelled/i.test(t))).toBe(true);
    await page.getByRole('button', { name: 'See results' }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'See results' }).click();
    await expect(page.getByText('You’re trying this as a guest')).toBeVisible();
    await audit(page, 'guest-result');
  });

  await test.step('the AI overview shows the calls, free of charge, and nothing waiting', async () => {
    await signIn(page, ADMIN_EMAIL, 'E2E Admin', '/admin/ai/overview');
    await page.goto('/admin/ai/overview');
    await expect(page.getByRole('heading', { name: 'AI overview', level: 1 })).toBeVisible();
    const usage = await apiJson<{ byTask: { key: string; calls: number; costUsd: number }[]; jobs: { failed: number }[] }>(
      page,
      'GET',
      '/admin/ai/overview?days=7',
    );
    const calls = Object.fromEntries(usage.byTask.map((t) => [t.key, t.calls]));
    expect(calls.GENERATION).toBeGreaterThanOrEqual(1);
    expect(calls.VALIDATION).toBe(4);
    expect(calls.EMBEDDING).toBeGreaterThanOrEqual(1);
    expect(usage.byTask.every((t) => t.costUsd === 0)).toBe(true);
    expect(usage.jobs.reduce((n, j) => n + j.failed, 0)).toBe(0);
  });
});

test('AI access: students and visitors are kept out, reviewers can’t publish, guests see only their own visit', async ({
  page,
  browser,
  request,
}) => {
  const exam = await sampleExam(page);

  // Signed out: nothing of the AI layer or the review queue; internal routes don't exist from outside.
  for (const path of ['/api/admin/ai/overview', '/api/admin/ai/models', '/api/admin/ai/materials', '/api/review/ai-questions']) {
    expect((await request.get(path)).status(), path).toBe(401);
  }
  for (const path of ['/api/internal/ai-drafts', '/api/internal/guest/question-versions']) {
    expect((await request.post(path, { data: {} })).status(), path).toBe(404);
  }

  // A student: 403 on every AI and review endpoint.
  await signIn(page, newStudentEmail('ai-nosy'), 'Nosy Student');
  for (const [method, path] of [
    ['GET', '/admin/ai/overview'],
    ['GET', '/admin/ai/models'],
    ['GET', '/admin/ai/usage'],
    ['GET', '/admin/ai/materials'],
    ['POST', '/admin/ai/retrieval/search'],
    ['POST', '/admin/ai/generation'],
    ['GET', '/review/ai-questions'],
  ] as const) {
    const r = await api(page, method, path, method === 'POST' ? {} : undefined);
    expect(r.status, `${method} ${path}: ${r.body}`).toBe(403);
  }

  // A reviewer: can read the review queue, can't publish, can't reach AI settings or spending.
  const reviewerPage = await (await browser.newContext({ baseURL: test.info().project.use.baseURL })).newPage();
  await signIn(reviewerPage, newStudentEmail('reviewer'), 'E2E Reviewer');
  const me = await apiJson<{ id: string }>(reviewerPage, 'GET', '/users/me');
  const adminPage = await (await browser.newContext({ baseURL: test.info().project.use.baseURL })).newPage();
  await signIn(adminPage, ADMIN_EMAIL, 'E2E Admin', '/admin');
  expect((await api(adminPage, 'PUT', `/admin/users/${me.id}/roles/REVIEWER`)).status).toBe(204);
  const queue = await apiJson<{ items: { questionId: string }[] }>(reviewerPage, 'GET', '/review/ai-questions?state=PUBLISHED');
  expect(queue.items.length).toBeGreaterThan(0);
  const one = queue.items[0]!.questionId;
  expect((await api(reviewerPage, 'POST', `/review/ai-questions/${one}/publish`)).status).toBe(403);
  for (const path of ['/admin/ai/overview', '/admin/ai/models', '/admin/catalog/exams']) {
    expect((await api(reviewerPage, 'GET', path)).status, path).toBe(403);
  }
  await reviewerPage.context().close();
  await adminPage.context().close();

  // Guests: a visit sees only its own attempts, and no answer or explanation before answering.
  const visit = async () => {
    const r = await request.post('/api/guest/sessions');
    expect(r.status()).toBe(201);
    return ((await r.json()) as { token: string }).token;
  };
  const a = await visit();
  const b = await visit();
  const started = await request.post('/api/guest/attempts', {
    headers: { 'X-Guest-Token': a },
    data: { examId: exam.id, mode: 'PRACTICE', topicIds: [], sizeBy: 'COUNT', questionCount: 5 },
  });
  expect(started.status(), await started.text()).toBe(201);
  const attemptId = ((await started.json()) as { id: string }).id;
  const own = await request.get(`/api/guest/attempts/${attemptId}`, { headers: { 'X-Guest-Token': a } });
  expect(own.status()).toBe(200);
  const body = await own.text();
  expect(body).not.toContain('The textbook says');
  expect(body).not.toMatch(/"correct"\s*:\s*\[?"[A-D]/);
  expect((await request.get(`/api/guest/attempts/${attemptId}`, { headers: { 'X-Guest-Token': b } })).status()).toBe(404);
  expect((await request.get(`/api/guest/attempts/${attemptId}`)).status()).toBe(401);
  const answer = await request.put(`/api/guest/attempts/${attemptId}/answers/1`, {
    headers: { 'X-Guest-Token': b },
    data: { selected: ['A'] },
  });
  expect(answer.status()).toBe(404);
});

/** The id of the target topic, from the content library (the same list the Send dialog offers). */
async function examTopicId(page: Page): Promise<string> {
  const subjects = await apiJson<{ modules: { topics: { id: string; title: string }[] }[] }[]>(
    page,
    'GET',
    '/admin/catalog/subjects',
  );
  const topic = subjects
    .flatMap((s) => s.modules)
    .flatMap((m) => m.topics)
    .find((t) => t.title === TARGET_TOPIC);
  expect(topic, `the content library has the topic ${TARGET_TOPIC}`).toBeTruthy();
  return topic!.id;
}
