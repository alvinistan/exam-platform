import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const admin = { id: 'admin-1', roles: ['ADMIN', 'STUDENT'], displayName: 'Kani Admin', email: 'kani@example.com' };

const biology = {
  id: 'cur-bio',
  board: 'Cambridge International',
  level: 'AS & A Level',
  subject: 'Biology',
  subjectCode: '9700',
  subjectLabel: 'Biology (9700)',
  status: 'ACTIVE',
  materialCount: 1,
  version: 0,
  createdAt: '2026-11-01T08:00:00Z',
  updatedAt: '2026-11-01T08:00:00Z',
};

function version(no: number, extra: Record<string, unknown> = {}) {
  return {
    id: `ver-${no}`,
    versionNo: no,
    originalFilename: `coursebook-v${no}.pdf`,
    fileType: 'PDF',
    sizeBytes: 3_500_000,
    sha256: 'a'.repeat(64),
    processingStatus: 'UPLOADED',
    processingError: null,
    uploadedBy: 'admin-1',
    uploadedAt: '2026-11-02T08:00:00Z',
    ...extra,
  };
}

function material(extra: Record<string, unknown> = {}) {
  return {
    id: 'mat-1',
    curriculumId: 'cur-bio',
    title: 'Biology Coursebook',
    type: 'TEXTBOOK',
    author: 'D. Hayward',
    publisher: null,
    edition: '3rd',
    publicationYear: 2020,
    source: 'Bought from the publisher',
    licence: 'Licensed for the school',
    notes: null,
    status: 'ACTIVE',
    approvalStatus: 'PENDING',
    currentVersionNo: 1,
    current: version(1),
    versions: [],
    version: 1,
    createdBy: 'admin-1',
    createdAt: '2026-11-02T08:00:00Z',
    updatedAt: '2026-11-02T08:00:00Z',
    ...extra,
  };
}

const page = (items: unknown[]) =>
  jsonResponse({ items, page: { page: 0, size: 25, totalElements: items.length, totalPages: items.length ? 1 : 0 } });

const pdf = (name: string) => new File(['%PDF-1.4 test'], name, { type: 'application/pdf' });

describe('material library', () => {
  it('starts by asking for a curriculum when there is none', async () => {
    mockApi({
      ...signedIn(admin),
      'GET /api/admin/ai/curricula': () => jsonResponse([]),
      'GET /api/admin/ai/materials': () => page([]),
    });
    renderRoute('/admin/library');
    expect(await screen.findByRole('heading', { name: 'The library is empty' })).toBeInTheDocument();
    expect(screen.getByText(/Start by adding a curriculum/)).toBeInTheDocument();
    await userEvent.click(screen.getAllByRole('button', { name: 'Upload materials' })[0] as HTMLElement);
    const dialog = await screen.findByRole('dialog', { name: 'Upload materials' });
    await userEvent.click(within(dialog).getByRole('button', { name: 'Add a curriculum' }));
    expect(await screen.findByRole('form', { name: 'New curriculum' })).toBeInTheDocument();
  });

  it('lists materials with their curriculum and status, and filters by type', async () => {
    const fetchMock = mockApi({
      ...signedIn(admin),
      'GET /api/admin/ai/curricula': () => jsonResponse([biology]),
      'GET /api/admin/ai/materials': () => page([material()]),
    });
    renderRoute('/admin/library');
    const table = await screen.findByRole('table', { name: 'Materials, 1 in total' });
    const row = within(table).getAllByRole('row')[1] as HTMLElement;
    expect(within(row).getByRole('link', { name: 'Biology Coursebook' })).toHaveAttribute('href', '/admin/library/mat-1');
    expect(row).toHaveTextContent('Cambridge International · AS & A Level · Biology (9700)');
    expect(row).toHaveTextContent('PDF · 3.3 MB');
    expect(row).toHaveTextContent('Not read yet');
    expect(row).toHaveTextContent('Not approved');

    await userEvent.selectOptions(screen.getByLabelText('Type'), 'PAST_PAPER');
    await waitFor(() =>
      expect(fetchMock.mock.calls.map((c) => String(c[0]))).toContainEqual(expect.stringContaining('type=PAST_PAPER')),
    );
  });

  it('uploads several files, one material each, and reports the ones that failed', async () => {
    const sent: { title: string; source: string; licence: string; file: string }[] = [];
    mockApi({
      ...signedIn(admin),
      'GET /api/admin/ai/curricula': () => jsonResponse([biology]),
      'GET /api/admin/ai/materials': () => page([]),
      'POST /api/admin/ai/materials': async ({ init }) => {
        const form = init?.body as FormData;
        const details = JSON.parse(await (form.get('details') as Blob).text()) as (typeof sent)[number];
        sent.push({ ...details, file: (form.get('file') as File).name });
        return details.title === 'Copy of paper'
          ? jsonResponse(
              {
                type: 'about:blank',
                title: 'Conflict',
                status: 409,
                code: 'CONFLICT',
                detail: 'This file is already in the library as “2024 Paper 1”.',
              },
              409,
            )
          : jsonResponse(material({ title: details.title }), 201);
      },
    });
    renderRoute('/admin/library');
    await userEvent.click(await screen.findByRole('button', { name: 'Upload materials' }));
    const dialog = await screen.findByRole('dialog', { name: 'Upload materials' });

    await userEvent.selectOptions(within(dialog).getByLabelText('Type'), 'PAST_PAPER');
    await userEvent.upload(within(dialog).getByLabelText(/^Files/), [pdf('2024_Paper_1.pdf'), pdf('Copy of paper.pdf')]);
    expect(within(dialog).getByLabelText('Title for 2024_Paper_1.pdf')).toHaveValue('2024 Paper 1');

    // Source and licence are required.
    await userEvent.click(within(dialog).getByRole('button', { name: /^Upload/ }));
    expect(await within(dialog).findByText('Say where the file came from.')).toBeInTheDocument();
    expect(sent).toHaveLength(0);

    await userEvent.type(within(dialog).getByLabelText('Source'), 'Cambridge past paper archive');
    await userEvent.type(within(dialog).getByLabelText('Licence'), 'School licence');
    await userEvent.click(within(dialog).getByRole('button', { name: /^Upload/ }));

    expect(await within(dialog).findByText('This file is already in the library as “2024 Paper 1”.')).toBeInTheDocument();
    expect(within(dialog).getByText('1 uploaded, 1 not uploaded')).toBeInTheDocument();
    expect(sent.map((s) => [s.title, s.file])).toEqual([
      ['2024 Paper 1', '2024_Paper_1.pdf'],
      ['Copy of paper', 'Copy of paper.pdf'],
    ]);
    expect(sent[0]).toMatchObject({
      curriculumId: 'cur-bio',
      type: 'PAST_PAPER',
      source: 'Cambridge past paper archive',
      licence: 'School licence',
      author: null,
      publicationYear: null,
    });
  });

  it('keeps the chosen file when the browser empties the picker after choosing', async () => {
    mockApi({
      ...signedIn(admin),
      'GET /api/admin/ai/curricula': () => jsonResponse([biology]),
      'GET /api/admin/ai/materials': () => page([]),
    });
    renderRoute('/admin/library');
    await userEvent.click(await screen.findByRole('button', { name: 'Upload materials' }));
    const dialog = await screen.findByRole('dialog', { name: 'Upload materials' });
    const input = within(dialog).getByLabelText(/^Files/) as HTMLInputElement;
    // As in Chrome: the input's FileList is live, and setting its value to '' empties it.
    const live: File[] = [pdf('9700_syllabus.pdf')];
    const list = {
      get length() {
        return live.length;
      },
      item: (i: number) => live[i] ?? null,
      [Symbol.iterator]: () => live[Symbol.iterator](),
    };
    Object.defineProperty(input, 'files', { configurable: true, get: () => list });
    Object.defineProperty(input, 'value', {
      configurable: true,
      get: () => (live.length ? 'C:\\fakepath\\9700_syllabus.pdf' : ''),
      set: (v: string) => {
        if (v === '') live.length = 0;
      },
    });
    fireEvent.change(input);
    expect(await within(dialog).findByLabelText('Title for 9700_syllabus.pdf')).toHaveValue('9700 syllabus');
  });

  it('shows a material’s versions and uploads a new one', async () => {
    let uploaded = false;
    let current = material({ versions: [version(1)] });
    mockApi({
      ...signedIn(admin),
      'GET /api/admin/ai/curricula': () => jsonResponse([biology]),
      'GET /api/admin/ai/materials/mat-1': () => jsonResponse(current),
      'GET /api/admin/ai/materials/mat-1/structure': () =>
        jsonResponse({
          materialId: 'mat-1',
          approvalStatus: 'PENDING',
          version: current.current,
          sections: [],
          counts: { proposed: 0, approved: 0, rejected: 0, merged: 0 },
          approvalBlockers: ['The file hasn’t been read yet.'],
        }),
      'POST /api/admin/ai/materials/mat-1/versions': () => {
        uploaded = true;
        current = material({ currentVersionNo: 2, current: version(2), versions: [version(2), version(1)] });
        return jsonResponse(current, 201);
      },
    });
    renderRoute('/admin/library/mat-1');
    expect(await screen.findByRole('heading', { name: 'Biology Coursebook', level: 1 })).toBeInTheDocument();
    expect(screen.getByText('Licensed for the school')).toBeInTheDocument();
    expect(await screen.findByText('Only approved material is used to write questions.')).toBeInTheDocument();
    expect(screen.getByRole('table', { name: 'File versions, newest first' })).toHaveTextContent('coursebook-v1.pdf');

    await userEvent.upload(screen.getByLabelText('Choose a new version'), pdf('coursebook-v2.pdf'));
    expect(await screen.findByText(/Version 2 uploaded/)).toBeInTheDocument();
    expect(uploaded).toBe(true);
    const rows = within(screen.getByRole('table', { name: 'File versions, newest first' })).getAllByRole('row');
    expect(rows[1]).toHaveTextContent('2(current)coursebook-v2.pdf');
    expect(screen.getByRole('button', { name: 'Download version 1' })).toBeInTheDocument();
  });
});
