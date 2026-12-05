import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const admin = signedIn({ roles: ['ADMIN', 'STUDENT'] });

const category = (extra: Record<string, unknown> = {}) => ({
  id: 'cat-1',
  name: 'Cambridge',
  slug: 'cambridge',
  description: 'Cambridge International exams',
  displayOrder: 1,
  status: 'ACTIVE',
  version: 0,
  examCount: 1,
  publishedExamCount: 1,
  ...extra,
});

const model = (id: string, provider: string, displayName: string) => ({
  id,
  provider,
  model: id,
  displayName,
  forEmbedding: false,
  forText: true,
  free: true,
  inputPricePerMtok: null,
  outputPricePerMtok: null,
  enabled: true,
  notes: null,
  version: 0,
  createdAt: '2026-11-29T00:00:00Z',
  updatedAt: '2026-11-29T00:00:00Z',
});
const gemini = model('m-gem', 'GEMINI', 'Gemini Flash');
const gpt = model('m-gpt', 'OPENAI', 'GPT mini');

const overview = (extra: Record<string, unknown> = {}) => ({
  settings: {
    categoryId: 'cat-1',
    generationModelId: null,
    validationModelId: null,
    allowSameProvider: false,
    writerInstructions: null,
    checkerInstructions: null,
    guidance: 'Upload the 2025 syllabus first.',
    version: 0,
    updatedAt: null,
  },
  generation: { model: gemini, fromCategory: false },
  validation: { model: null, fromCategory: false },
  counts: {
    curricula: 2,
    books: 3,
    papers: 4,
    images: 5,
    otherMaterials: 0,
    approvedMaterials: 2,
    paperReadings: 1,
    writingRequests: 6,
    drafts: 7,
  },
  ...extra,
});

const curriculum = (id: string, subject: string, categoryId: string | null) => ({
  id,
  board: 'Cambridge International',
  level: 'IGCSE',
  subject,
  subjectCode: null,
  subjectLabel: subject,
  categoryId,
  status: 'ACTIVE',
  materialCount: 1,
  version: 2,
  createdAt: '2026-11-29T00:00:00Z',
  updatedAt: '2026-11-29T00:00:00Z',
});

const base = {
  ...admin,
  'GET /api/admin/catalog/categories': () => jsonResponse([category()]),
  'GET /api/admin/ai/categories/cat-1': () => jsonResponse(overview()),
};

describe('exam category workspace', () => {
  it('opens a category from the list', async () => {
    mockApi({ ...base });
    renderRoute('/admin/categories');
    await userEvent.click(await screen.findByRole('link', { name: 'Open Cambridge' }));
    expect(await screen.findByRole('heading', { name: 'Cambridge', level: 1 })).toBeInTheDocument();
  });

  it('shows what is filed under the category, its guidance, AI models and exams', async () => {
    mockApi({
      ...base,
      'GET /api/admin/catalog/exams': ({ url }) => {
        expect(url.searchParams.get('categoryId')).toBe('cat-1');
        return jsonResponse({
          items: [{ id: 'e1', title: 'IGCSE Biology', status: 'PUBLISHED', publishedQuestionCount: 120 }],
          page: { number: 0, size: 25, totalElements: 1, totalPages: 1 },
        });
      },
    });
    renderRoute('/admin/categories/cat-1');
    expect(await screen.findByText('Upload the 2025 syllabus first.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Images\s*5/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /AI writing requests\s*6\s*7 drafts waiting/ })).toBeInTheDocument();
    expect(screen.getByText('Writes questions:').closest('p')).toHaveTextContent('Gemini Flash (site default)');
    expect(screen.getByText('Checks questions:').closest('p')).toHaveTextContent('no model chosen');
    expect(await screen.findByRole('link', { name: 'IGCSE Biology' })).toHaveAttribute('href', '/admin/exams/e1');

    await userEvent.click(screen.getByRole('button', { name: /Past papers and mark schemes/ }));
    const sections = screen.getByRole('navigation', { name: 'Category sections' });
    expect(within(sections).getByRole('link', { name: /Past papers/ })).toHaveAttribute('aria-current', 'page');
  });

  it('lists the category’s books only', async () => {
    let query = new URLSearchParams();
    mockApi({
      ...base,
      'GET /api/admin/ai/curricula': () => jsonResponse([curriculum('cur-1', 'Biology', 'cat-1')]),
      'GET /api/admin/ai/materials': ({ url }) => {
        query = url.searchParams;
        return jsonResponse({
          items: [
            {
              id: 'mat-1',
              curriculumId: 'cur-1',
              title: 'Biology Coursebook',
              type: 'TEXTBOOK',
              status: 'ACTIVE',
              approvalStatus: 'APPROVED',
              currentVersionNo: 1,
              current: { processingStatus: 'COMPLETED' },
            },
          ],
          page: { number: 0, size: 25, totalElements: 1, totalPages: 1 },
        });
      },
    });
    renderRoute('/admin/categories/cat-1?section=books');
    expect(await screen.findByRole('link', { name: 'Biology Coursebook' })).toHaveAttribute('href', '/admin/library/mat-1');
    expect(screen.getByText(/Textbook · Cambridge International · IGCSE · Biology/)).toBeInTheDocument();
    expect(query.get('categoryId')).toBe('cat-1');
    expect(query.get('type')).toBe('TEXTBOOK,NOTES,SYLLABUS');
  });

  it('moves an existing curriculum into the category', async () => {
    let sent: { body: unknown; ifMatch: string | null } | null = null;
    mockApi({
      ...base,
      'GET /api/admin/ai/curricula': ({ url }) =>
        jsonResponse(url.searchParams.get('categoryId') === 'cat-1' ? [] : [curriculum('cur-2', 'Physics', null)]),
      'PUT /api/admin/ai/curricula/cur-2': ({ body, init }) => {
        sent = { body, ifMatch: new Headers(init?.headers).get('If-Match') };
        return jsonResponse(curriculum('cur-2', 'Physics', 'cat-1'));
      },
    });
    renderRoute('/admin/categories/cat-1?section=curricula');
    expect(await screen.findByText('No curricula in this category yet')).toBeInTheDocument();
    await userEvent.selectOptions(await screen.findByLabelText('Move an existing curriculum here'), 'cur-2');
    await userEvent.click(screen.getByRole('button', { name: 'Move here' }));
    await waitFor(() =>
      expect(sent).toEqual({
        ifMatch: '"2"',
        body: {
          board: 'Cambridge International',
          level: 'IGCSE',
          subject: 'Physics',
          subjectCode: null,
          categoryId: 'cat-1',
        },
      }),
    );
    expect(await screen.findByText(/Physics is now in Cambridge/)).toBeInTheDocument();
  });

  it('saves the category’s own models, AI instructions and guidance', async () => {
    let sent: { body: unknown; ifMatch: string | null } | null = null;
    let fail = true;
    mockApi({
      ...base,
      'GET /api/admin/ai/models': () => jsonResponse([gemini, gpt]),
      'GET /api/admin/ai/settings/tasks': () =>
        jsonResponse([
          { task: 'GENERATION', modelId: 'm-gem', model: gemini, allowSameProvider: false, version: 1 },
          { task: 'VALIDATION', modelId: null, model: null, allowSameProvider: false, version: 0 },
        ]),
      'PUT /api/admin/ai/categories/cat-1/settings': ({ body, init }) => {
        sent = { body, ifMatch: new Headers(init?.headers).get('If-Match') };
        if (fail) {
          fail = false;
          return jsonResponse(
            {
              type: 'about:blank',
              title: 'Bad Request',
              status: 400,
              code: 'VALIDATION_FAILED',
              detail: 'One or more fields are invalid.',
              errors: [{ field: 'validationModelId', message: 'The checking model must come from a different provider.' }],
            },
            400,
          );
        }
        return jsonResponse(overview({ generation: { model: gpt, fromCategory: true } }));
      },
    });
    renderRoute('/admin/categories/cat-1?section=ai');
    const writer = await screen.findByLabelText('Model for writing questions');
    expect(within(writer).getByRole('option', { name: 'Site default: Gemini Flash' })).toBeInTheDocument();
    await userEvent.selectOptions(writer, 'm-gpt');
    await userEvent.selectOptions(screen.getByLabelText('Model for checking questions'), 'm-gem');
    await userEvent.type(screen.getByLabelText('For writing questions'), 'Use Cambridge command words.');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('The checking model must come from a different provider.')).toBeInTheDocument();
    expect(sent).toEqual({
      ifMatch: '"0"',
      body: {
        generationModelId: 'm-gpt',
        validationModelId: 'm-gem',
        allowSameProvider: false,
        writerInstructions: 'Use Cambridge command words.',
        checkerInstructions: null,
        guidance: 'Upload the 2025 syllabus first.',
      },
    });
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Saved.')).toBeInTheDocument();
  });
});
