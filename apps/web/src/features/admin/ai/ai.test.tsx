import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const admin = signedIn({ roles: ['ADMIN', 'STUDENT'] });

const key = { keySource: 'NONE', keyHint: null as string | null, keyUpdatedAt: null as string | null, unreadable: false };
const openai = {
  provider: 'OPENAI',
  name: 'OpenAI',
  configured: true,
  baseUrl: 'https://api.openai.com/v1',
  ...key,
  keySource: 'ENVIRONMENT',
};
const providers = [
  openai,
  {
    provider: 'GEMINI',
    name: 'Google Gemini',
    configured: false,
    baseUrl: 'https://generativelanguage.googleapis.com/v1beta',
    ...key,
  },
  { provider: 'COMPATIBLE', name: 'Other (OpenAI-compatible)', configured: false, baseUrl: '', ...key },
];

const embedModel = {
  id: 'm-emb',
  provider: 'OPENAI',
  model: 'text-embedding-3-small',
  displayName: 'OpenAI small embeddings',
  forEmbedding: true,
  forText: false,
  free: false,
  inputPricePerMtok: 0.02,
  outputPricePerMtok: null,
  enabled: true,
  notes: null,
  version: 0,
  createdAt: '2026-11-29T00:00:00Z',
  updatedAt: '2026-11-29T00:00:00Z',
};

const task = (t: string, extra: Record<string, unknown> = {}) => ({
  task: t,
  modelId: null,
  model: null,
  allowSameProvider: false,
  version: 0,
  updatedBy: null,
  updatedAt: '2026-11-29T00:00:00Z',
  ...extra,
});

const tasks = ['EMBEDDING', 'EXTRACTION', 'GENERATION', 'IMAGE', 'VALIDATION'].map((t) => task(t));

const budgets = (month = 0) => [
  { scope: 'DAY', limitUsd: 0, spentUsd: 0, version: 0, updatedAt: '2026-11-29T00:00:00Z' },
  { scope: 'JOB', limitUsd: 0, spentUsd: null, version: 0, updatedAt: '2026-11-29T00:00:00Z' },
  { scope: 'MONTH', limitUsd: month, spentUsd: 0.0123, version: month > 0 ? 1 : 0, updatedAt: '2026-11-29T00:00:00Z' },
];

const usage = {
  summary: { monthUsd: 0.0123, todayUsd: 0, monthCalls: 3, monthBlocked: 1, monthFailed: 0, monthStart: '', dayStart: '' },
  items: [
    {
      id: 'u1',
      createdAt: '2026-11-29T02:00:00Z',
      finishedAt: '2026-11-29T02:00:00Z',
      jobId: null,
      task: 'EMBEDDING',
      modelId: 'm-emb',
      provider: 'OPENAI',
      model: 'text-embedding-3-small',
      status: 'BLOCKED',
      tokensIn: 1200,
      tokensOut: 0,
      tokensEstimated: true,
      costUsd: 0,
      latencyMs: null,
      error: 'Paid AI calls are blocked: the monthly budget is $0.',
    },
  ],
  page: 0,
  size: 25,
  totalElements: 1,
};

function settingsRoutes(extra: Record<string, Parameters<typeof mockApi>[0][string]> = {}) {
  return {
    ...admin,
    'GET /api/admin/ai/providers': () => jsonResponse(providers),
    'GET /api/admin/ai/models': () => jsonResponse([embedModel]),
    'GET /api/admin/ai/settings/tasks': () => jsonResponse(tasks),
    'GET /api/admin/ai/budgets': () => jsonResponse(budgets()),
    'GET /api/admin/ai/usage': () => jsonResponse(usage),
    ...extra,
  };
}

describe('AI settings', () => {
  it('shows which providers have keys, that paid calls are blocked, and every call made', async () => {
    mockApi(settingsRoutes());
    renderRoute('/admin/ai');
    const list = await screen.findByRole('list', { name: 'Providers' });
    expect(within(list).getAllByRole('listitem')[0]).toHaveTextContent('OpenAIKey set in the server’s .env');
    expect(within(list).getAllByRole('listitem')[1]).toHaveTextContent('Google GeminiNo key');
    expect(await screen.findByText('Paid AI calls are blocked')).toBeInTheDocument();
    const calls = await screen.findByRole('table', { name: 'AI calls, newest first' });
    expect(within(calls).getByText('Blocked')).toBeInTheDocument();
    expect(within(calls).getByText(/monthly budget is \$0/)).toBeInTheDocument();
    expect(screen.getByText('This month').nextSibling).toHaveTextContent('$0.0123');
  });

  it('saves a provider key, which is checked first and never shown again', async () => {
    const puts: unknown[] = [];
    let list: typeof providers = providers;
    mockApi(
      settingsRoutes({
        'GET /api/admin/ai/providers': () => jsonResponse(list),
        'PUT /api/admin/ai/providers/OPENAI/key': ({ body }) => {
          puts.push(body);
          if (puts.length === 1) {
            return jsonResponse(
              {
                type: 'about:blank',
                title: 'Bad Request',
                status: 400,
                code: 'VALIDATION_FAILED',
                detail: 'The key wasn’t saved: OpenAI refused the key.',
              },
              400,
            );
          }
          const saved = { ...openai, keySource: 'SAVED', keyHint: 'abcd', keyUpdatedAt: '2026-12-09T09:00:00Z' };
          list = [saved, ...providers.slice(1)];
          return jsonResponse(saved);
        },
      }),
    );
    renderRoute('/admin/ai');
    await userEvent.click(await screen.findByRole('button', { name: 'Add the key: OpenAI' }));
    const dialog = await screen.findByRole('dialog', { name: 'OpenAI API key' });
    const field = within(dialog).getByLabelText('API key');
    expect(field).toHaveAttribute('type', 'password');
    await userEvent.type(field, 'sk-wrong-1234');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save the key' }));
    expect(await within(dialog).findByText(/OpenAI refused the key/)).toBeInTheDocument();

    await userEvent.clear(field);
    await userEvent.type(field, 'sk-right-abcd');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save the key' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(puts[1]).toEqual({ apiKey: 'sk-right-abcd', baseUrl: null, name: null, test: true });
    const items = within(await screen.findByRole('list', { name: 'Providers' })).getAllByRole('listitem');
    await waitFor(() => expect(items[0]).toHaveTextContent(/Key saved here \(…abcd/));
    expect(document.body).not.toHaveTextContent('sk-right-abcd');
  });

  it('chooses the embedding model for a task with the version it was read at', async () => {
    let sent: { body: unknown; ifMatch: string | null } | null = null;
    mockApi(
      settingsRoutes({
        'PUT /api/admin/ai/settings/tasks/EMBEDDING': ({ body, init }) => {
          sent = { body, ifMatch: new Headers(init?.headers).get('If-Match') };
          return jsonResponse(
            tasks.map((t) => (t.task === 'EMBEDDING' ? { ...t, modelId: 'm-emb', model: embedModel, version: 1 } : t)),
          );
        },
      }),
    );
    renderRoute('/admin/ai');
    const select = await screen.findByLabelText('Embeddings');
    // only embedding models are offered
    expect(
      within(select)
        .getAllByRole('option')
        .map((o) => o.textContent),
    ).toEqual(['Not set', 'OpenAI small embeddings · OpenAI']);
    await userEvent.selectOptions(select, 'm-emb');
    const row = select.closest('li') as HTMLElement;
    await userEvent.click(within(row).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(sent).toEqual({ body: { modelId: 'm-emb', allowSameProvider: false }, ifMatch: '"0"' }));
  });

  it('sets the monthly budget', async () => {
    let sent: unknown = null;
    mockApi(
      settingsRoutes({
        'PUT /api/admin/ai/budgets/MONTH': ({ body }) => {
          sent = body;
          return jsonResponse(budgets(20));
        },
      }),
    );
    renderRoute('/admin/ai');
    const field = await screen.findByLabelText('Each month (USD)');
    await userEvent.clear(field);
    await userEvent.type(field, 'abc');
    const form = field.closest('form') as HTMLElement;
    await userEvent.click(within(form).getByRole('button', { name: 'Save' }));
    expect(await within(form).findByText('Enter an amount from 0 to 100,000.')).toBeInTheDocument();
    await userEvent.clear(field);
    await userEvent.type(field, '20');
    await userEvent.click(within(form).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(sent).toEqual({ limitUsd: 20 }));
    await waitFor(() => expect(screen.queryByText('Paid AI calls are blocked')).not.toBeInTheDocument());
  });

  it('adds a paid model only with its prices', async () => {
    let sent: unknown = null;
    mockApi(
      settingsRoutes({
        'POST /api/admin/ai/models': ({ body }) => {
          sent = body;
          return jsonResponse({ ...embedModel, id: 'm-gpt', model: 'gpt-test', displayName: 'GPT test', forText: true }, 201);
        },
      }),
    );
    renderRoute('/admin/ai');
    await userEvent.click(await screen.findByRole('button', { name: 'Add a model' }));
    const dialog = await screen.findByRole('dialog', { name: 'Add a model' });
    await userEvent.type(within(dialog).getByLabelText('Model ID'), 'gpt-test');
    await userEvent.type(within(dialog).getByLabelText('Name shown here'), 'GPT test');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save model' }));
    expect(await within(dialog).findByText('Enter the input price, or mark the model free.')).toBeInTheDocument();
    expect(within(dialog).getByText('Enter the output price, or mark the model free.')).toBeInTheDocument();
    await userEvent.type(within(dialog).getByLabelText('Input price (USD per million tokens)'), '0.4');
    await userEvent.type(within(dialog).getByLabelText('Output price (USD per million tokens)'), '1.6');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save model' }));
    await waitFor(() =>
      expect(sent).toEqual({
        provider: 'OPENAI',
        model: 'gpt-test',
        displayName: 'GPT test',
        forEmbedding: false,
        forText: true,
        free: false,
        inputPricePerMtok: 0.4,
        outputPricePerMtok: 1.6,
        enabled: true,
        notes: null,
      }),
    );
    expect(await screen.findByText('“GPT test” added.')).toBeInTheDocument();
  });
});

describe('material search', () => {
  it('shows each piece with its material, chapter and pages, and says when it is keywords only', async () => {
    let sent: unknown = null;
    mockApi({
      ...admin,
      'GET /api/admin/ai/curricula': () => jsonResponse([]),
      'POST /api/admin/ai/retrieval/search': ({ body }) => {
        sent = body;
        return jsonResponse({
          mode: 'KEYWORD_ONLY',
          notice: 'Keyword search only: no embedding model is set up in AI settings.',
          hits: [
            {
              chunkId: 'c1',
              materialId: 'mat-1',
              materialTitle: 'Biology Coursebook',
              versionNo: 1,
              sectionId: 's2',
              sectionTitle: 'Chapter 2 Plants',
              pageFrom: 3,
              pageTo: 4,
              text: 'Photosynthesis uses light energy.',
              keywordRank: 1,
              meaningRank: null,
              graphRank: null,
              similarity: null,
              score: 0.016,
            },
          ],
        });
      },
    });
    renderRoute('/admin/ai/search');
    await userEvent.click(await screen.findByRole('button', { name: 'Search' }));
    expect(await screen.findByText('Type what to look for.')).toBeInTheDocument();
    await userEvent.type(screen.getByLabelText('Search for'), 'photosynthesis');
    await userEvent.click(screen.getByRole('button', { name: 'Search' }));
    expect(await screen.findByRole('heading', { name: '1 piece found' })).toBeInTheDocument();
    expect(sent).toEqual({ query: 'photosynthesis', curriculumId: null, nodeId: null, limit: 10 });
    expect(screen.getByText('Keywords only')).toBeInTheDocument();
    expect(screen.getByText(/no embedding model is set up/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Biology Coursebook' })).toHaveAttribute('href', '/admin/library/mat-1');
    expect(screen.getByText(/Chapter 2 Plants · pp. 3–4/)).toBeInTheDocument();
    expect(screen.getByText('Keyword #1')).toBeInTheDocument();
  });
});
