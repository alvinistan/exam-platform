import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { clearSession } from '@/lib/auth/session';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const admin = { id: 'admin-1', roles: ['ADMIN', 'STUDENT'], displayName: 'Kani Admin', email: 'kani@example.com' };

const curriculum = {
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

function version(extra: Record<string, unknown> = {}) {
  return {
    id: 'ver-1',
    versionNo: 1,
    originalFilename: 'coursebook.pdf',
    fileType: 'PDF',
    sizeBytes: 3_500_000,
    sha256: 'a'.repeat(64),
    processingStatus: 'COMPLETED',
    processingError: null,
    uploadedBy: 'admin-1',
    uploadedAt: '2026-11-02T08:00:00Z',
    pageCount: 120,
    textPageCount: 118,
    ocrPageCount: 4,
    unreadPageCount: 2,
    warnings: ['2 of 120 pages have no readable text.'],
    processingRuns: 1,
    processedAt: '2026-11-02T08:05:00Z',
    ...extra,
  };
}

function material(extra: Record<string, unknown> = {}) {
  const v = version();
  return {
    id: 'mat-1',
    curriculumId: 'cur-bio',
    title: 'Biology Coursebook',
    type: 'TEXTBOOK',
    author: null,
    publisher: null,
    edition: null,
    publicationYear: null,
    source: 'Publisher',
    licence: 'School licence',
    notes: null,
    status: 'ACTIVE',
    approvalStatus: 'PENDING',
    currentVersionNo: 1,
    current: v,
    versions: [v],
    version: 2,
    createdBy: 'admin-1',
    createdAt: '2026-11-02T08:00:00Z',
    updatedAt: '2026-11-02T08:00:00Z',
    approvedBy: null,
    approvedAt: null,
    reviewNote: null,
    ...extra,
  };
}

function section(id: string, level: number, title: string, extra: Record<string, unknown> = {}) {
  return {
    id,
    versionId: 'ver-1',
    parentId: null,
    position: 0,
    level,
    title,
    originalTitle: title,
    pageFrom: 3,
    pageTo: 20,
    origin: 'OUTLINE',
    reviewStatus: 'PROPOSED',
    mergedInto: null,
    reviewedBy: null,
    reviewedAt: null,
    version: 0,
    ...extra,
  };
}

function structure(sections: ReturnType<typeof section>[], extra: Record<string, unknown> = {}) {
  const count = (s: string) => sections.filter((x) => x.reviewStatus === s).length;
  const proposed = count('PROPOSED');
  return {
    materialId: 'mat-1',
    approvalStatus: 'PENDING',
    version: version(),
    sections,
    counts: { proposed, approved: count('APPROVED'), rejected: count('REJECTED'), merged: count('MERGED') },
    approvalBlockers: proposed > 0 ? [`${proposed} sections still need review.`] : [],
    ...extra,
  };
}

const base = { ...signedIn(admin), 'GET /api/admin/ai/curricula': () => jsonResponse([curriculum]) };

describe('reviewing what was read', () => {
  it('shows what reading found, and why the material can’t be approved yet', async () => {
    mockApi({
      ...base,
      'GET /api/admin/ai/materials/mat-1': () => jsonResponse(material()),
      'GET /api/admin/ai/materials/mat-1/structure': () =>
        jsonResponse(
          structure([
            section('s1', 1, 'Chapter 1 Cell structure', { pageFrom: 1 }),
            section('s2', 2, '1.1 Eukaryotic cells', { parentId: 's1', position: 1 }),
          ]),
        ),
    });
    renderRoute('/admin/library/mat-1');
    expect(await screen.findByRole('heading', { name: 'Chapters and topics' })).toBeInTheDocument();
    expect(screen.getByText('Read by OCR').nextSibling).toHaveTextContent('4');
    expect(screen.getByText('2 of 120 pages have no readable text.')).toBeInTheDocument();
    const list = screen.getByRole('list', { name: 'Chapters and topics' });
    expect(within(list).getAllByRole('listitem')[1]).toHaveTextContent('1.1 Eukaryotic cellsTopic · pp. 3–20');
    expect(screen.getByText('2 sections still need review.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Approve material' })).toBeDisabled();
  });

  it('approves one section with the version it was opened at, then the whole material', async () => {
    let current = structure([section('s1', 1, 'Chapter 1 Cell structure')]);
    let sent: { body: unknown; ifMatch: string | null } | null = null;
    let mat = material();
    mockApi({
      ...base,
      'GET /api/admin/ai/materials/mat-1': () => jsonResponse(mat),
      'GET /api/admin/ai/materials/mat-1/structure': () => jsonResponse(current),
      'PUT /api/admin/ai/materials/mat-1/sections/s1': ({ body, init }) => {
        sent = { body, ifMatch: new Headers(init?.headers).get('If-Match') };
        current = structure([section('s1', 1, 'Chapter 1 Cell structure', { reviewStatus: 'APPROVED', version: 1 })]);
        return jsonResponse(current);
      },
      'POST /api/admin/ai/materials/mat-1/approve': () => {
        mat = material({ approvalStatus: 'APPROVED', approvedAt: '2026-11-03T09:00:00Z', approvedBy: 'admin-1' });
        current = { ...current, approvalStatus: 'APPROVED' };
        return jsonResponse(mat);
      },
    });
    renderRoute('/admin/library/mat-1');
    await userEvent.click(await screen.findByRole('button', { name: 'Approve “Chapter 1 Cell structure”' }));
    await waitFor(() => expect(sent).not.toBeNull());
    expect(sent).toEqual({
      ifMatch: '"0"',
      body: { title: 'Chapter 1 Cell structure', level: 1, parentId: null, pageFrom: 3, pageTo: 20, reviewStatus: 'APPROVED' },
    });
    expect(await screen.findByText('“Chapter 1 Cell structure” approved.')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Approve material' }));
    expect(await screen.findByText('Approved. This material can now be used to write questions.')).toBeInTheDocument();
    expect(await screen.findByText(/This material can be used to write questions/)).toBeInTheDocument();
  });

  it('shows why reading failed and reads the file again', async () => {
    let reread = false;
    const failed = version({
      processingStatus: 'FAILED',
      processingError: 'The PDF is protected by a password. Upload a copy without one.',
    });
    mockApi({
      ...base,
      'GET /api/admin/ai/materials/mat-1': () => jsonResponse(material({ current: failed, versions: [failed] })),
      'GET /api/admin/ai/materials/mat-1/structure': () =>
        jsonResponse(
          structure([], {
            version: reread ? version({ processingStatus: 'QUEUED' }) : failed,
            approvalBlockers: ['Reading the file failed. Fix the file or read it again.'],
          }),
        ),
      'POST /api/admin/ai/materials/mat-1/reprocess': () => {
        reread = true;
        return jsonResponse({ id: 'job-2', status: 'QUEUED' }, 202);
      },
    });
    renderRoute('/admin/library/mat-1');
    expect(await screen.findByText('The PDF is protected by a password. Upload a copy without one.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Read again' }));
    expect(await screen.findByText(/Waiting for its turn/)).toBeInTheDocument();
    expect(reread).toBe(true);
  });

  it('asks for a reason before rejecting', async () => {
    let note: unknown = null;
    mockApi({
      ...base,
      'GET /api/admin/ai/materials/mat-1': () => jsonResponse(material()),
      'GET /api/admin/ai/materials/mat-1/structure': () => jsonResponse(structure([])),
      'POST /api/admin/ai/materials/mat-1/reject': ({ body }) => {
        note = body;
        return jsonResponse(material({ approvalStatus: 'REJECTED', reviewNote: 'Wrong edition' }));
      },
    });
    renderRoute('/admin/library/mat-1');
    await userEvent.click(await screen.findByRole('button', { name: 'Reject' }));
    const dialog = await screen.findByRole('dialog', { name: 'Reject this material' });
    await userEvent.click(within(dialog).getByRole('button', { name: 'Reject' }));
    expect(await within(dialog).findByText('Say why, so the next admin knows.')).toBeInTheDocument();
    await userEvent.type(within(dialog).getByLabelText('Reason'), 'Wrong edition');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Reject' }));
    await waitFor(() => expect(note).toEqual({ note: 'Wrong edition' }));
  });
});
