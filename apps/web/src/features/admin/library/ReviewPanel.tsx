import { useMemo, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Check, CheckCheck, Combine, Eye, FileSearch, Pencil, Plus, RefreshCw, X } from 'lucide-react';
import { Alert, Button, Card, Dialog, ErrorState, SelectField, Skeleton, TextAreaField, TextField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { ProcessingBadge, SectionBadge } from './StatusBadges';
import {
  LEVELS,
  addSection,
  approveMaterial,
  approveProposed,
  libraryKeys,
  mergeSections,
  readAgain,
  rejectMaterial,
  sectionInput,
  updateSection,
  usePageText,
  useStructure,
  type DocumentSection,
  type Material,
  type SectionInput,
  type Structure,
} from './api';

const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

const message = (e: unknown) =>
  e instanceof ApiError ? (e.problem?.errors?.[0]?.message ?? e.message) : 'That didn’t work. Try again.';

const pages = (s: DocumentSection) =>
  s.pageFrom === null ? '' : s.pageTo === null || s.pageTo === s.pageFrom ? `p. ${s.pageFrom}` : `pp. ${s.pageFrom}–${s.pageTo}`;

/** Why reading left a section out (it can still be approved). */
const SKIPPED = {
  FRONT_BACK_MATTER: 'left out automatically: front or back of the book',
  CHAPTER_EXTRAS: 'left out automatically: chapter extras (summary, key terms, the book’s own questions)',
} as const;

/**
 * Reading the current file, reviewing the chapters and topics found, and approving the material (AI extension
 * Phase 4). Only approved material is used to write questions.
 */
export function ReviewPanel({ material }: { material: Material }) {
  const queryClient = useQueryClient();
  const structure = useStructure(material.id);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const refresh = (s?: Structure) => {
    if (s) queryClient.setQueryData(libraryKeys.structure(material.id), s);
    void queryClient.invalidateQueries({ queryKey: libraryKeys.all });
  };
  const done = (text: string) => (s?: Structure) => {
    setError(null);
    setNotice(text);
    refresh(s);
  };
  const failed = (e: unknown) => {
    setNotice(null);
    setError(message(e));
  };

  const reread = useMutation({
    mutationFn: () => readAgain(material.id),
    onSuccess: () => done('Reading again. This page updates by itself.')(),
    onError: failed,
  });
  const approveAll = useMutation({
    mutationFn: () => approveProposed(material.id),
    onSuccess: done('Every section waiting for review is approved.'),
    onError: failed,
  });
  const approve = useMutation({
    mutationFn: () => approveMaterial(material.id),
    onSuccess: () => done('Approved. This material can now be used to write questions.')(),
    onError: failed,
  });
  const [confirmReread, setConfirmReread] = useState(false);
  const [rejecting, setRejecting] = useState(false);

  if (structure.isPending) {
    return (
      <Card className="flex flex-col gap-3 p-6" aria-busy="true">
        <p role="status" className="sr-only">
          Loading what was read…
        </p>
        <Skeleton className="h-6 w-1/3" />
        <Skeleton className="h-24 w-full" />
      </Card>
    );
  }
  if (structure.isError) return <ErrorState title="We couldn’t load what was read" onRetry={() => void structure.refetch()} />;

  const s = structure.data;
  const v = s.version;
  const reading = v.processingStatus === 'QUEUED' || v.processingStatus === 'PROCESSING';
  const archived = material.status === 'ARCHIVED';

  return (
    <div className="flex flex-col gap-5">
      {notice && <Alert tone="success" title={notice} />}
      {error && <Alert tone="error" title={error} />}

      <Card className="flex flex-col gap-4 p-6">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <h2 className="text-lg font-bold">Reading the file</h2>
            <ProcessingBadge status={v.processingStatus} />
          </div>
          {!archived && !reading && (
            <Button
              variant="secondary"
              loading={reread.isPending}
              onClick={() => (v.processingStatus === 'COMPLETED' ? setConfirmReread(true) : reread.mutate())}
            >
              <RefreshCw aria-hidden="true" className="size-4" /> {v.processingStatus === 'UPLOADED' ? 'Read now' : 'Read again'}
            </Button>
          )}
        </div>
        {reading && (
          <p role="status" className="text-ink-2">
            {v.processingStatus === 'QUEUED' ? 'Waiting for its turn.' : 'Reading the file.'} Large books can take several
            minutes; you can leave this page.
          </p>
        )}
        {v.processingStatus === 'FAILED' && (
          <Alert tone="error" title="Reading failed">
            <p>{v.processingError ?? 'The file couldn’t be read.'}</p>
          </Alert>
        )}
        {v.processingStatus === 'COMPLETED' && (
          <>
            <dl className="grid grid-cols-2 gap-3 text-center sm:grid-cols-4">
              {[
                ['Pages', v.pageCount],
                ['With text', v.textPageCount],
                ['Read by OCR', v.ocrPageCount],
                ['No text', v.unreadPageCount],
              ].map(([label, value]) => (
                <div key={label as string} className="rounded-md bg-surface-2 px-3 py-3">
                  <dt className="text-[13px] text-muted">{label}</dt>
                  <dd className="text-2xl font-extrabold tabular-nums">{value ?? 0}</dd>
                </div>
              ))}
            </dl>
            {v.processedAt && <p className="text-[13px] text-muted">Read {dateTime.format(new Date(v.processedAt))}.</p>}
            {v.warnings.length > 0 && (
              <Alert tone="warning" title="Check these">
                <ul className="list-disc pl-5">
                  {v.warnings.map((w) => (
                    <li key={w}>{w}</li>
                  ))}
                </ul>
              </Alert>
            )}
          </>
        )}
      </Card>

      {v.processingStatus === 'COMPLETED' && (
        <StructureCard
          material={material}
          structure={s}
          readOnly={archived}
          approveAllPending={approveAll.isPending}
          onApproveAll={() => approveAll.mutate()}
          onChanged={(next, text) => done(text)(next)}
          onError={failed}
        />
      )}

      <Card className="flex flex-col gap-4 p-6">
        <h2 className="text-lg font-bold">Approval</h2>
        {s.approvalStatus === 'APPROVED' ? (
          <Alert tone="success" title="Approved">
            <p>
              This material can be used to write questions
              {material.approvedAt ? ` (approved ${dateTime.format(new Date(material.approvedAt))})` : ''}. Changing its structure
              or uploading a new file needs approval again.
            </p>
          </Alert>
        ) : s.approvalStatus === 'REJECTED' ? (
          <Alert tone="error" title="Rejected">
            <p>{material.reviewNote}</p>
          </Alert>
        ) : (
          <p className="text-ink-2">Only approved material is used to write questions.</p>
        )}
        {s.approvalBlockers.length > 0 && s.approvalStatus !== 'APPROVED' && (
          <div>
            <p className="font-semibold">Before it can be approved:</p>
            <ul className="list-disc pl-5 text-ink-2">
              {s.approvalBlockers.map((b) => (
                <li key={b}>{b}</li>
              ))}
            </ul>
          </div>
        )}
        {!archived && (
          <div className="flex flex-wrap gap-2">
            {s.approvalStatus !== 'APPROVED' && (
              <Button disabled={s.approvalBlockers.length > 0} loading={approve.isPending} onClick={() => approve.mutate()}>
                <Check aria-hidden="true" className="size-4" /> Approve material
              </Button>
            )}
            {s.approvalStatus !== 'REJECTED' && (
              <Button variant="ghost" onClick={() => setRejecting(true)}>
                <X aria-hidden="true" className="size-4" /> Reject
              </Button>
            )}
          </div>
        )}
      </Card>

      <Dialog open={confirmReread} onClose={() => setConfirmReread(false)} title="Read the file again?">
        <div className="flex flex-col gap-4">
          <p>
            The chapters and topics found now replace the current ones, and your review starts over. The material needs approval
            again.
          </p>
          <div className="flex justify-end gap-2">
            <Button variant="secondary" onClick={() => setConfirmReread(false)}>
              Cancel
            </Button>
            <Button
              onClick={() => {
                setConfirmReread(false);
                reread.mutate();
              }}
            >
              Read again
            </Button>
          </div>
        </div>
      </Dialog>
      {rejecting && (
        <RejectDialog
          materialId={material.id}
          onClose={() => setRejecting(false)}
          onDone={() => {
            setRejecting(false);
            done('Rejected. It won’t be used to write questions.')();
          }}
        />
      )}
    </div>
  );
}

function StructureCard({
  material,
  structure: s,
  readOnly,
  approveAllPending,
  onApproveAll,
  onChanged,
  onError,
}: {
  material: Material;
  structure: Structure;
  readOnly: boolean;
  approveAllPending: boolean;
  onApproveAll: () => void;
  onChanged: (s: Structure, text: string) => void;
  onError: (e: unknown) => void;
}) {
  const [showHidden, setShowHidden] = useState(false);
  const [selected, setSelected] = useState<string[]>([]);
  const [editing, setEditing] = useState<DocumentSection | 'new' | null>(null);
  const [merging, setMerging] = useState(false);
  const [viewPage, setViewPage] = useState<number | null>(null);
  const visible = s.sections.filter((x) => x.reviewStatus !== 'MERGED' && (showHidden || x.reviewStatus !== 'REJECTED'));
  const hiddenCount = s.sections.filter((x) => x.reviewStatus === 'REJECTED').length;

  const quick = useMutation({
    mutationFn: ({ section, status }: { section: DocumentSection; status: 'APPROVED' | 'REJECTED' }) =>
      updateSection(material.id, section, sectionInput(section, { reviewStatus: status })),
    onSuccess: (next, { section, status }) =>
      onChanged(next, `“${section.title}” ${status === 'APPROVED' ? 'approved' : 'rejected'}.`),
    onError,
  });

  const toggle = (id: string) => setSelected((list) => (list.includes(id) ? list.filter((x) => x !== id) : [...list, id]));

  return (
    <Card className="flex flex-col gap-4 p-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="text-lg font-bold">Chapters and topics</h2>
          <p className="text-[13.5px] text-muted">
            {s.counts.proposed} to review · {s.counts.approved} approved · {s.counts.rejected} rejected
            {s.counts.merged > 0 ? ` · ${s.counts.merged} merged` : ''}
          </p>
        </div>
        {!readOnly && (
          <div className="flex flex-wrap gap-2">
            <Button variant="secondary" disabled={s.counts.proposed === 0} loading={approveAllPending} onClick={onApproveAll}>
              <CheckCheck aria-hidden="true" className="size-4" /> Approve all to review ({s.counts.proposed})
            </Button>
            <Button variant="secondary" disabled={selected.length < 2} onClick={() => setMerging(true)}>
              <Combine aria-hidden="true" className="size-4" /> Merge selected ({selected.length})
            </Button>
            <Button variant="secondary" onClick={() => setEditing('new')}>
              <Plus aria-hidden="true" className="size-4" /> Add
            </Button>
          </div>
        )}
      </div>

      {s.sections.length === 0 ? (
        <p className="text-ink-2">
          Nothing was found. Add chapters or topics by hand if this material needs them; a past paper or mark scheme may not.
        </p>
      ) : (
        <ul className="flex flex-col divide-y divide-border rounded-md border border-border" aria-label="Chapters and topics">
          {visible.map((x) => (
            <li
              key={x.id}
              className="flex flex-wrap items-center gap-x-3 gap-y-2 px-3 py-2.5"
              style={{ paddingLeft: `${(x.level - 1) * 24 + 12}px` }}
            >
              {!readOnly && (
                <input
                  type="checkbox"
                  className="size-4"
                  aria-label={`Select “${x.title}” to merge`}
                  checked={selected.includes(x.id)}
                  onChange={() => toggle(x.id)}
                />
              )}
              <div className="min-w-0 flex-1">
                <p className={x.reviewStatus === 'REJECTED' ? 'text-muted line-through' : 'font-semibold'}>{x.title}</p>
                <p className="text-[13px] text-muted">
                  {LEVELS[x.level]}
                  {pages(x) && ` · ${pages(x)}`}
                  {x.origin === 'MANUAL' ? ' · added by hand' : ''}
                  {x.originalTitle && x.originalTitle !== x.title ? ` · found as “${x.originalTitle}”` : ''}
                  {x.skipReason ? ` · ${SKIPPED[x.skipReason]}` : ''}
                </p>
              </div>
              <SectionBadge status={x.reviewStatus} />
              <div className="flex gap-1">
                {x.pageFrom !== null && (
                  <Button
                    size="sm"
                    variant="ghost"
                    aria-label={`Read page ${x.pageFrom} for “${x.title}”`}
                    onClick={() => setViewPage(x.pageFrom)}
                  >
                    <Eye aria-hidden="true" className="size-4" />
                  </Button>
                )}
                {!readOnly && (
                  <>
                    {x.reviewStatus !== 'APPROVED' && (
                      <Button
                        size="sm"
                        variant="ghost"
                        aria-label={`Approve “${x.title}”`}
                        onClick={() => quick.mutate({ section: x, status: 'APPROVED' })}
                      >
                        <Check aria-hidden="true" className="size-4" />
                      </Button>
                    )}
                    {x.reviewStatus !== 'REJECTED' && (
                      <Button
                        size="sm"
                        variant="ghost"
                        aria-label={`Reject “${x.title}”`}
                        onClick={() => quick.mutate({ section: x, status: 'REJECTED' })}
                      >
                        <X aria-hidden="true" className="size-4" />
                      </Button>
                    )}
                    <Button size="sm" variant="ghost" aria-label={`Edit “${x.title}”`} onClick={() => setEditing(x)}>
                      <Pencil aria-hidden="true" className="size-4" />
                    </Button>
                  </>
                )}
              </div>
            </li>
          ))}
        </ul>
      )}
      {hiddenCount > 0 && (
        <button
          type="button"
          className="w-fit text-[13.5px] font-semibold text-primary-ink underline"
          onClick={() => setShowHidden((v) => !v)}
        >
          {showHidden ? 'Hide rejected' : `Show rejected (${hiddenCount})`}
        </button>
      )}

      {editing !== null && (
        <SectionDialog
          materialId={material.id}
          structure={s}
          section={editing === 'new' ? undefined : editing}
          onClose={() => setEditing(null)}
          onSaved={(next, text) => {
            setEditing(null);
            onChanged(next, text);
          }}
        />
      )}
      {merging && (
        <MergeDialog
          materialId={material.id}
          sections={s.sections.filter((x) => selected.includes(x.id))}
          onClose={() => setMerging(false)}
          onMerged={(next, text) => {
            setMerging(false);
            setSelected([]);
            onChanged(next, text);
          }}
          onError={onError}
        />
      )}
      {viewPage !== null && (
        <PageDialog
          materialId={material.id}
          versionNo={s.version.versionNo}
          pageNo={viewPage}
          pageCount={s.version.pageCount ?? viewPage}
          onPage={setViewPage}
          onClose={() => setViewPage(null)}
        />
      )}
    </Card>
  );
}

function SectionDialog({
  materialId,
  structure: s,
  section,
  onClose,
  onSaved,
}: {
  materialId: string;
  structure: Structure;
  section: DocumentSection | undefined;
  onClose: () => void;
  onSaved: (s: Structure, text: string) => void;
}) {
  const [title, setTitle] = useState(section?.title ?? '');
  const [level, setLevel] = useState<1 | 2 | 3>(section?.level ?? 2);
  const [parentId, setParentId] = useState(section?.parentId ?? '');
  const [from, setFrom] = useState(section?.pageFrom?.toString() ?? '');
  const [to, setTo] = useState(section?.pageTo?.toString() ?? '');
  const [status, setStatus] = useState<SectionInput['reviewStatus']>(
    section && section.reviewStatus !== 'MERGED' ? section.reviewStatus : 'APPROVED',
  );
  const [after, setAfter] = useState('');
  const [error, setError] = useState<string | null>(null);

  const parents = useMemo(
    () => s.sections.filter((x) => x.level < level && x.reviewStatus !== 'MERGED' && x.id !== section?.id),
    [s.sections, level, section?.id],
  );
  const save = useMutation({
    mutationFn: (input: SectionInput) =>
      section ? updateSection(materialId, section, input) : addSection(materialId, input, after || null),
    onSuccess: (next) => onSaved(next, section ? 'Saved.' : `“${title.trim()}” added.`),
    onError: (e) => setError(message(e)),
  });
  const num = (v: string) => (v.trim() === '' ? null : Number(v));

  return (
    <Dialog open onClose={onClose} title={section ? 'Edit section' : 'Add a section'}>
      <form
        noValidate
        className="flex flex-col gap-4"
        onSubmit={(e) => {
          e.preventDefault();
          if (title.trim() === '') return setError('Enter a title.');
          if ([from, to].some((v) => v.trim() !== '' && !/^\d{1,5}$/.test(v.trim()))) return setError('Pages are whole numbers.');
          setError(null);
          save.mutate({
            title: title.trim(),
            level,
            parentId: parentId || null,
            pageFrom: num(from),
            pageTo: num(to),
            reviewStatus: status,
          });
        }}
      >
        <TextField label="Title" maxLength={300} value={title} onChange={(e) => setTitle(e.target.value)} />
        <div className="grid gap-4 sm:grid-cols-2">
          <SelectField
            label="Level"
            value={level}
            onChange={(e) => {
              setLevel(Number(e.target.value) as 1 | 2 | 3);
              setParentId('');
            }}
          >
            <option value={1}>Chapter</option>
            <option value={2}>Topic</option>
            <option value={3}>Subtopic</option>
          </SelectField>
          <SelectField label="Belongs to" value={parentId} onChange={(e) => setParentId(e.target.value)} disabled={level === 1}>
            <option value="">{level === 1 ? 'Chapters sit at the top' : 'Nothing (top level)'}</option>
            {parents.map((p) => (
              <option key={p.id} value={p.id}>
                {LEVELS[p.level]}: {p.title}
              </option>
            ))}
          </SelectField>
          <TextField
            label="First page (optional)"
            inputMode="numeric"
            maxLength={5}
            value={from}
            onChange={(e) => setFrom(e.target.value)}
          />
          <TextField
            label="Last page (optional)"
            inputMode="numeric"
            maxLength={5}
            value={to}
            onChange={(e) => setTo(e.target.value)}
          />
          <SelectField label="Review" value={status} onChange={(e) => setStatus(e.target.value as SectionInput['reviewStatus'])}>
            <option value="APPROVED">Approved</option>
            <option value="PROPOSED">To review</option>
            <option value="REJECTED">Rejected</option>
          </SelectField>
          {!section && (
            <SelectField label="Place after" value={after} onChange={(e) => setAfter(e.target.value)}>
              <option value="">At the end</option>
              {s.sections
                .filter((x) => x.reviewStatus !== 'MERGED')
                .map((x) => (
                  <option key={x.id} value={x.id}>
                    {x.title}
                  </option>
                ))}
            </SelectField>
          )}
        </div>
        {error && <Alert tone="error" title={error} />}
        <div className="flex justify-end gap-2">
          <Button type="button" variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" loading={save.isPending}>
            {section ? 'Save' : 'Add'}
          </Button>
        </div>
      </form>
    </Dialog>
  );
}

function MergeDialog({
  materialId,
  sections,
  onClose,
  onMerged,
  onError,
}: {
  materialId: string;
  sections: DocumentSection[];
  onClose: () => void;
  onMerged: (s: Structure, text: string) => void;
  onError: (e: unknown) => void;
}) {
  const [targetId, setTargetId] = useState(sections[0]?.id ?? '');
  const merge = useMutation({
    mutationFn: () =>
      mergeSections(
        materialId,
        targetId,
        sections.map((x) => x.id).filter((id) => id !== targetId),
      ),
    onSuccess: (next) => onMerged(next, `${sections.length} sections merged into one.`),
    onError: (e) => {
      onClose();
      onError(e);
    },
  });
  return (
    <Dialog
      open
      onClose={onClose}
      title="Merge sections"
      description="Use this for the same chapter or topic found twice. Their sub-sections move under the one you keep."
    >
      <div className="flex flex-col gap-4">
        <SelectField label="Keep" value={targetId} onChange={(e) => setTargetId(e.target.value)}>
          {sections.map((x) => (
            <option key={x.id} value={x.id}>
              {LEVELS[x.level]}: {x.title}
            </option>
          ))}
        </SelectField>
        <div className="flex justify-end gap-2">
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button loading={merge.isPending} onClick={() => merge.mutate()}>
            <Combine aria-hidden="true" className="size-4" /> Merge
          </Button>
        </div>
      </div>
    </Dialog>
  );
}

function PageDialog({
  materialId,
  versionNo,
  pageNo,
  pageCount,
  onPage,
  onClose,
}: {
  materialId: string;
  versionNo: number;
  pageNo: number;
  pageCount: number;
  onPage: (n: number) => void;
  onClose: () => void;
}) {
  const page = usePageText(materialId, versionNo, pageNo);
  return (
    <Dialog open onClose={onClose} title={`Page ${pageNo} of ${pageCount}`} className="max-w-3xl">
      <div className="flex flex-col gap-3">
        {page.isPending ? (
          <Skeleton className="h-40 w-full" />
        ) : page.isError ? (
          <Alert tone="error" title={message(page.error)} />
        ) : (
          <>
            {page.data.ocr && (
              <p className="flex items-center gap-1.5 text-[13px] text-muted">
                <FileSearch aria-hidden="true" className="size-4" /> Read by OCR from a scanned page: check for mistakes.
              </p>
            )}
            <pre className="max-h-[60vh] overflow-auto rounded-md bg-surface-2 p-4 font-sans text-[14px] whitespace-pre-wrap">
              {page.data.text || 'No text was found on this page.'}
            </pre>
          </>
        )}
        <div className="flex justify-between gap-2">
          <Button size="sm" variant="secondary" disabled={pageNo <= 1} onClick={() => onPage(pageNo - 1)}>
            Previous page
          </Button>
          <Button size="sm" variant="secondary" disabled={pageNo >= pageCount} onClick={() => onPage(pageNo + 1)}>
            Next page
          </Button>
        </div>
      </div>
    </Dialog>
  );
}

function RejectDialog({ materialId, onClose, onDone }: { materialId: string; onClose: () => void; onDone: () => void }) {
  const [note, setNote] = useState('');
  const [error, setError] = useState<string | null>(null);
  const reject = useMutation({
    mutationFn: () => rejectMaterial(materialId, note.trim()),
    onSuccess: onDone,
    onError: (e) => setError(message(e)),
  });
  return (
    <Dialog open onClose={onClose} title="Reject this material">
      <form
        noValidate
        className="flex flex-col gap-4"
        onSubmit={(e) => {
          e.preventDefault();
          if (note.trim().length < 3) return setError('Say why, so the next admin knows.');
          reject.mutate();
        }}
      >
        <TextAreaField label="Reason" rows={3} maxLength={1000} value={note} onChange={(e) => setNote(e.target.value)} />
        {error && <Alert tone="error" title={error} />}
        <div className="flex justify-end gap-2">
          <Button type="button" variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" loading={reject.isPending}>
            Reject
          </Button>
        </div>
      </form>
    </Dialog>
  );
}
