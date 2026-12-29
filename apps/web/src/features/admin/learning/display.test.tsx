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
const level = (depth: number, key: string, name: string) => ({
  id: `t${depth}`,
  depth,
  key,
  name,
  pluralName: `${name}s`,
  holdsDisplaySettings: depth === 1,
  holdsSections: depth === 2,
});
const levels = [level(0, 'subject', 'Subject'), level(1, 'chapter', 'Chapter'), level(2, 'subtopic', 'Subtopic')];
const node = (id: string, parentId: string | null, depth: number, title: string) => ({
  id,
  parentId,
  typeId: `t${depth}`,
  depth,
  title,
  slug: title.toLowerCase().replace(/\s+/g, '-'),
  description: null,
  position: 0,
  externalId: null,
  state: 'DRAFT',
  freeOverride: null,
  version: 0,
});
const nodes = [
  node('n-bio', null, 0, 'Biology'),
  node('n-c01', 'n-bio', 1, 'Cell structure'),
  node('n-s01', 'n-c01', 2, 'Microscopes'),
];
const itemSection = (id: string, key: string, name: string, position: number) => ({
  sectionId: id,
  key,
  categoryName: name,
  iconKey: 'book-open',
  categoryEnabled: true,
  studentVisible: true,
  inherited: { enabled: true, name, position },
  inheritedFrom: null,
  own: null,
  effective: { enabled: true, name, position },
});
const settings = {
  categoryId: 'c-cam',
  enabled: true,
  freeChapterCount: 1,
  defaultDisplayMode: 'SCROLL',
  defaultAccordionSingleOpen: false,
  version: 3,
  levels: 3,
  nodes: 3,
  publishedNodes: 0,
  inheritingChapters: 4,
};

function base(extra: Record<string, Parameters<typeof mockApi>[0][string]> = {}) {
  return {
    ...signedIn(admin),
    'GET /api/admin/catalog/categories': () => jsonResponse([cambridge]),
    'GET /api/admin/lessons/categories/c-cam/tree': () => jsonResponse({ categoryId: 'c-cam', levels, nodes }),
    'GET /api/admin/lessons/nodes/n-c01/sections': () =>
      jsonResponse({
        nodeId: 'n-c01',
        categoryId: 'c-cam',
        title: 'Cell structure',
        depth: 1,
        holdsSections: false,
        sections: [itemSection('s-learn', 'learn', 'Learn', 0), itemSection('s-mem', 'memory-booster', 'Memory Booster', 1)],
      }),
    ...extra,
  };
}

describe('Admin → Learning → display settings', () => {
  it('saves a chapter’s own layout and resets it to the category default', async () => {
    const calls: { method: string; body: unknown }[] = [];
    let stored: unknown = null;
    let version = 0;
    const display = () => ({
      nodeId: 'n-c01',
      categoryId: 'c-cam',
      title: 'Cell structure',
      stored,
      configVersion: version,
      categoryDefault: { mode: 'SCROLL', accordionSingleOpen: false },
      effective: { mode: stored ? 'ACCORDION' : 'SCROLL', accordionSingleOpen: Boolean(stored), defaultExpandedSectionId: null },
    });
    mockApi(
      base({
        'GET /api/admin/lessons/nodes/n-c01/display': () => jsonResponse(display()),
        'PUT /api/admin/lessons/nodes/n-c01/display': ({ body }) => {
          calls.push({ method: 'PUT', body });
          stored = { mode: 'ACCORDION', accordionSingleOpen: true, defaultExpandedSectionId: 's-mem' };
          version = 1;
          return jsonResponse(display());
        },
        'DELETE /api/admin/lessons/nodes/n-c01/display': () => {
          calls.push({ method: 'DELETE', body: null });
          stored = null;
          version = 0;
          return jsonResponse(display());
        },
      }),
    );
    renderRoute('/admin/learning/c-cam/chapters/n-c01/display');
    expect(await screen.findByText('Never changed: follows the category')).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: 'Category default' })).toBeChecked();
    expect(screen.getByRole('link', { name: 'Preview as a student' })).toHaveAttribute(
      'href',
      '/admin/learning/c-cam/items/n-s01/preview',
    );
    expect(screen.getByRole('button', { name: 'Save layout' })).toBeDisabled();
    expect(screen.queryByLabelText('Sections open at a time')).toBeNull(); // Scroll has no accordion choices

    await userEvent.click(screen.getByRole('radio', { name: 'Accordion' }));
    expect(screen.getByText('Unsaved changes')).toBeInTheDocument();
    await userEvent.selectOptions(screen.getByLabelText('Sections open at a time'), 'ONE');
    await userEvent.selectOptions(await screen.findByLabelText('Open when the page loads'), 's-mem');
    await userEvent.click(screen.getByRole('button', { name: 'Save layout' }));
    expect(await screen.findByText('Version 1')).toBeInTheDocument();
    expect(calls[0]).toEqual({
      method: 'PUT',
      body: { mode: 'ACCORDION', accordionSingleOpen: true, defaultExpandedSectionId: 's-mem', configVersion: 0 },
    });

    await userEvent.click(screen.getByRole('button', { name: 'Reset to the category default' }));
    await waitFor(() => expect(calls.map((c) => c.method)).toContain('DELETE'));
    expect(await screen.findByText('Never changed: follows the category')).toBeInTheDocument();
    // the chapter's sections are edited on the same page
    expect(screen.getByRole('heading', { name: 'Sections in this chapter' })).toBeInTheDocument();
    expect(screen.getByRole('list', { name: 'Sections for this item' })).toBeInTheDocument();
  });

  it('asks before changing the default layout that chapters follow', async () => {
    let saved: unknown;
    mockApi(
      base({
        'GET /api/admin/lessons/categories/c-cam/settings': () => jsonResponse(settings),
        'GET /api/admin/lessons/categories/c-cam/levels': () =>
          jsonResponse({ categoryId: 'c-cam', levels, chapterLevel: 'chapter', inUse: true }),
        'GET /api/admin/lessons/categories/c-cam/sections': () =>
          jsonResponse({ categoryId: 'c-cam', sections: [], missingDefaults: [], blockTypes: [], icons: [] }),
        'GET /api/admin/ai/packages': () => jsonResponse([]),
        'PUT /api/admin/lessons/categories/c-cam/settings': ({ body }) => {
          saved = body;
          return jsonResponse({ ...settings, defaultDisplayMode: 'ACCORDION', version: 4 });
        },
      }),
    );
    renderRoute('/admin/learning/c-cam');
    await userEvent.selectOptions(await screen.findByLabelText('Default page layout'), 'ACCORDION');
    await userEvent.click(screen.getByRole('button', { name: 'Save settings' }));
    const dialog = await screen.findByRole('dialog', { name: 'Change the default layout?' });
    expect(dialog).toHaveTextContent('4 chapters follow the default page layout');
    expect(saved).toBeUndefined();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Change the default' }));
    await waitFor(() => expect(saved).toMatchObject({ defaultDisplayMode: 'ACCORDION', version: 3 }));
    // chapters get a Layout link in the tree
    expect(await screen.findByRole('link', { name: 'Page layout of Cell structure' })).toHaveAttribute(
      'href',
      '/admin/learning/c-cam/chapters/n-c01/display',
    );
  });

  it('previews a subtopic as a student would see it', async () => {
    mockApi(
      base({
        'GET /api/admin/lessons/nodes/n-s01/preview': () =>
          jsonResponse({
            categoryId: 'c-cam',
            levels: levels.map((l) => ({ ...l, chapter: l.holdsDisplaySettings, sections: l.holdsSections })),
            path: [node('n-bio', null, 0, 'Biology'), node('n-c01', 'n-bio', 1, 'Cell structure')],
            chapter: { ...node('n-c01', 'n-bio', 1, 'Cell structure'), free: true },
            subtopic: { ...node('n-s01', 'n-c01', 2, 'Microscopes'), free: null },
            display: { mode: 'SCROLL', accordionSingleOpen: false, defaultExpandedSectionId: null },
            access: 'OPEN',
            reason: null,
            preview: true,
            sections: [{ id: 's-learn', key: 'learn', name: 'Learn', iconKey: 'book-open', topics: [] }],
            previous: null,
            next: null,
          }),
      }),
    );
    renderRoute('/admin/learning/c-cam/items/n-s01/preview');
    expect(await screen.findByRole('heading', { level: 1, name: 'Microscopes' })).toBeInTheDocument();
    expect(screen.getByText('Preview as a student')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Chapter layout' })).toHaveAttribute(
      'href',
      '/admin/learning/c-cam/chapters/n-c01/display',
    );
    expect(screen.getByRole('region', { name: 'Concept Notes' })).toBeInTheDocument();
  });
});
