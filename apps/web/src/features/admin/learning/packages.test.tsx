import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { categoryNursing } from '@/test/fixtures';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const admin = { id: 'admin-1', roles: ['ADMIN', 'STUDENT'], displayName: 'Kani Admin', email: 'kani@example.com' };
const cambridge = { ...categoryNursing, id: 'c-cam', name: 'Cambridge', slug: 'cambridge', status: 'ACTIVE', version: 0 };
const settings = {
  categoryId: 'c-cam',
  enabled: true,
  freeChapterCount: 1,
  defaultDisplayMode: 'SCROLL',
  defaultAccordionSingleOpen: false,
  version: 0,
  levels: 3,
  nodes: 1,
  publishedNodes: 0,
};
const level = (depth: number, key: string, name: string, chapter = false) => ({
  id: `t${depth}`,
  depth,
  key,
  name,
  pluralName: `${name}s`,
  holdsDisplaySettings: chapter,
  holdsSections: depth === 2,
});
const levels = [level(0, 'subject', 'Subject'), level(1, 'chapter', 'Chapter', true), level(2, 'subtopic', 'Subtopic')];
const biology = {
  id: 'n-bio',
  parentId: null,
  typeId: 't0',
  depth: 0,
  title: 'Biology',
  slug: 'biology',
  description: null,
  position: 0,
  externalId: null,
  state: 'DRAFT',
  freeOverride: null,
  version: 0,
};
const pkg = (id: string, version: string, status: 'ACTIVE' | 'SUPERSEDED') => ({
  id,
  categoryId: 'c-cam',
  code: 'cambridge-biology-9700',
  name: 'Cambridge Biology 9700',
  version,
  status,
  chapters: 19,
  subtopics: 67,
  knowledgeUnits: 391,
  importedBy: 'admin-1',
  importedAt: '2026-12-05T10:00:00Z',
  activatedAt: status === 'ACTIVE' ? '2026-12-05T10:00:00Z' : null,
});
const report = {
  passed: true,
  version: '1.1',
  counts: { chapters: 19 },
  checks: [{ id: 'COUNTS', title: 'Counts match the manifest', passed: true, problemCount: 0, problems: [] }],
};

function baseRoutes() {
  return {
    ...signedIn(admin),
    'GET /api/admin/catalog/categories': () => jsonResponse([cambridge]),
    'GET /api/admin/lessons/categories/c-cam/settings': () => jsonResponse(settings),
    'GET /api/admin/lessons/categories/c-cam/levels': () =>
      jsonResponse({ categoryId: 'c-cam', levels, chapterLevel: 'chapter', inUse: true }),
    'GET /api/admin/lessons/categories/c-cam/tree': () => jsonResponse({ categoryId: 'c-cam', levels, nodes: [biology] }),
  };
}

describe('Admin → Learning → knowledge packages', () => {
  it('shows what failed when a package doesn’t pass its checks', async () => {
    let form: FormData | undefined;
    mockApi({
      ...baseRoutes(),
      'GET /api/admin/ai/packages': () => jsonResponse([]),
      'POST /api/admin/ai/packages': ({ init }) => {
        form = init?.body as FormData;
        return jsonResponse(
          {
            type: 'about:blank',
            title: 'Validation failed',
            status: 400,
            code: 'VALIDATION_FAILED',
            detail: 'The package wasn’t imported: 1 of 2 checks failed.',
            report: {
              passed: false,
              version: '1.1',
              counts: {},
              checks: [
                ...report.checks,
                {
                  id: 'HASHES',
                  title: 'File hashes match',
                  passed: false,
                  problemCount: 7,
                  problems: ['a.md', 'b.md', 'c.md', 'd.md', 'e.md', 'f.md', 'g.md'],
                },
              ],
            },
          },
          400,
        );
      },
    });
    renderRoute('/admin/learning/c-cam');
    expect(await screen.findByText(/No package yet/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Upload a package' }));
    const dialog = await screen.findByRole('dialog', { name: 'Upload a knowledge package' });
    await userEvent.click(within(dialog).getByRole('button', { name: 'Check and import' }));
    expect(within(dialog).getByText('Choose the package’s zip file.')).toBeInTheDocument();

    const zip = new File(['zip'], 'package.zip', { type: 'application/zip' });
    await userEvent.upload(within(dialog).getByLabelText('Package (.zip, up to 50 MB)'), zip);
    await userEvent.type(within(dialog).getByLabelText('Code'), 'cambridge-biology-9700');
    await userEvent.type(within(dialog).getByLabelText('Name'), 'Cambridge Biology 9700');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Check and import' }));

    expect(await within(dialog).findByText('The package wasn’t imported: 1 of 2 checks failed.')).toBeInTheDocument();
    const checks = within(dialog).getByRole('list', { name: 'Package checks' });
    // the failed check comes first, with its first five problems
    expect(within(checks).getAllByRole('listitem')[0]).toHaveTextContent('FailedFile hashes match(7)');
    expect(within(checks).getByText('and 2 more')).toBeInTheDocument();
    expect(form?.get('code')).toBe('cambridge-biology-9700');
    expect(form?.get('categoryId')).toBe('c-cam');
    expect(form?.get('file')).toBeInstanceOf(File);
  });

  it('imports, switches versions, reads a record and creates the chapters', async () => {
    const posts: { path: string; body: unknown }[] = [];
    let packages = [pkg('p2', '1.1', 'ACTIVE'), pkg('p1', '1.0', 'SUPERSEDED')];
    mockApi({
      ...baseRoutes(),
      'GET /api/admin/ai/packages': () => jsonResponse(packages),
      'POST /api/admin/ai/packages/p1/activate': () => {
        posts.push({ path: 'activate', body: null });
        packages = [pkg('p2', '1.1', 'SUPERSEDED'), pkg('p1', '1.0', 'ACTIVE')];
        return jsonResponse(packages[1]);
      },
      'GET /api/admin/ai/packages/p2': () =>
        jsonResponse({
          summary: packages[0],
          report,
          files: { KNOWLEDGE_BASE: 19 },
          chapters: [
            {
              chapterId: 'C01',
              title: 'Cell structure',
              masterVersion: '1.1',
              subtopics: [{ subtopicId: 'C01-S01', title: 'The microscope', knowledgeUnits: 1 }],
            },
          ],
        }),
      'GET /api/admin/ai/packages/p2/subtopics/C01-S01/knowledge': () =>
        jsonResponse([
          {
            knowledgeId: 'K-C01-S01-001',
            chapterId: 'C01',
            subtopicId: 'C01-S01',
            conceptTitle: 'Magnification',
            qualificationLevel: 'AS',
            classification: 'CORE',
            approvalStatus: 'APPROVED',
            masterPath: 'C01/MASTER.md',
            sourceLine: 12,
            learningUnitId: 'LU-1',
            objectives: ['1.1a'],
          },
        ]),
      'GET /api/admin/ai/categories/c-cam/knowledge/K-C01-S01-001': () =>
        jsonResponse({
          packageId: 'p2',
          packageVersion: '1.1',
          unit: {
            knowledgeId: 'K-C01-S01-001',
            chapterId: 'C01',
            subtopicId: 'C01-S01',
            conceptTitle: 'Magnification',
            qualificationLevel: 'AS',
            classification: 'CORE',
            approvalStatus: 'APPROVED',
            masterPath: 'C01/MASTER.md',
            sourceLine: 12,
            learningUnitId: 'LU-1',
            objectives: ['1.1a'],
          },
          masterLine: 'Magnification is how many times larger the image is.',
          links: [
            {
              kind: 'PREREQUISITE',
              relation: 'REQUIRES',
              mandatory: true,
              direction: 'OUT',
              otherId: 'K-C01-S01-000',
              otherTitle: 'Units of length',
              rationale: null,
            },
          ],
        }),
      'POST /api/admin/ai/packages/p2/tree-import': ({ body }) => {
        posts.push({ path: 'tree-import', body });
        return jsonResponse({ created: 86, retitled: 0, unchanged: 0 });
      },
    });
    renderRoute('/admin/learning/c-cam');
    const versions = await screen.findByRole('list', { name: 'Package versions' });
    expect(within(versions).getAllByRole('listitem')[0]).toHaveTextContent('version 1.1');
    expect(within(versions).getAllByRole('listitem')[0]).toHaveTextContent('Active');

    // read a record with the line it points at
    await userEvent.click(screen.getByRole('button', { name: 'Browse chapters and records' }));
    await userEvent.click(await screen.findByRole('button', { name: 'C01-S01 The microscope (1 records)' }));
    await userEvent.click(await screen.findByRole('button', { name: /Magnification/ }));
    const record = await screen.findByRole('dialog', { name: 'Magnification' });
    expect(within(record).getByText('Magnification is how many times larger the image is.')).toBeInTheDocument();
    expect(within(record).getByText(/must be learned first/)).toBeInTheDocument();
    await userEvent.click(within(record).getByRole('button', { name: /close/i }));

    // create the chapters under the chosen subject
    const create = screen.getByRole('button', { name: 'Create chapters and subtopics' });
    expect(create).toBeDisabled();
    await userEvent.selectOptions(screen.getByLabelText('Put them in this subject'), 'n-bio');
    await userEvent.click(create);
    expect(await screen.findByText('86 created, 0 retitled, 0 already up to date.')).toBeInTheDocument();
    expect(posts).toContainEqual({ path: 'tree-import', body: { parentNodeId: 'n-bio' } });

    // make the older version active
    await userEvent.click(screen.getByRole('button', { name: 'Make version 1.0 of Cambridge Biology 9700 active' }));
    await waitFor(() => expect(posts.map((p) => p.path)).toContain('activate'));
    await waitFor(() =>
      expect(within(screen.getByRole('list', { name: 'Package versions' })).getAllByRole('listitem')[1]).toHaveTextContent(
        'Active',
      ),
    );
  });
});
