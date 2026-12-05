import { useEffect, useState } from 'react';
import { Link } from 'react-router';
import { useQueryClient } from '@tanstack/react-query';
import { BookPlus, Library, Settings2 } from 'lucide-react';
import { Alert, Badge, Button, EmptyState, ErrorState, SelectField, Skeleton, TextField } from '@/components/ui';
import { CurriculaDialog } from './CurriculaDialog';
import { ApprovalBadge, ProcessingBadge } from './StatusBadges';
import { UploadDialog } from './UploadDialog';
import {
  MATERIAL_TYPES,
  curriculumName,
  formatBytes,
  libraryKeys,
  typeLabel,
  useCurricula,
  useMaterials,
  type MaterialType,
} from './api';

const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' });

function useDebounced<T>(value: T, ms = 300): T {
  const [debounced, setDebounced] = useState(value);
  useEffect(() => {
    const t = setTimeout(() => setDebounced(value), ms);
    return () => clearTimeout(t);
  }, [value, ms]);
  return debounced;
}

/**
 * The material library (AI extension Phase 3): textbooks, notes, papers and images filed by curriculum.
 * Uploading only stores a file; reading it and approving it come with document processing (Phase 4).
 */
export function LibraryPage() {
  const queryClient = useQueryClient();
  const curricula = useCurricula(true);
  const [curriculumId, setCurriculumId] = useState('');
  const [type, setType] = useState<MaterialType | ''>('');
  const [status, setStatus] = useState<'ACTIVE' | 'ARCHIVED' | ''>('ACTIVE');
  const [search, setSearch] = useState('');
  const q = useDebounced(search.trim());
  const [page, setPage] = useState(0);
  const [dialog, setDialog] = useState<'upload' | 'curricula' | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  /** Changing a filter goes back to the first page. */
  const resetting =
    <T,>(set: (v: T) => void) =>
    (v: T) => {
      set(v);
      setPage(0);
    };
  const pickCurriculum = resetting(setCurriculumId);
  const pickType = resetting(setType);
  const pickStatus = resetting(setStatus);
  const typeSearch = resetting(setSearch);

  const materials = useMaterials({
    curriculumId: curriculumId || undefined,
    type: type || undefined,
    status: status || undefined,
    q: q || undefined,
    page,
    size: 25,
  });
  const byId = new Map((curricula.data ?? []).map((c) => [c.id, c]));
  const activeCurricula = (curricula.data ?? []).filter((c) => c.status === 'ACTIVE');
  const filtered = !!(curriculumId || type || q || status !== 'ACTIVE');

  const refresh = () => void queryClient.invalidateQueries({ queryKey: libraryKeys.all });

  return (
    <div className="flex flex-col gap-5">
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h1 className="text-2xl font-extrabold tracking-tight">Material library</h1>
          <p className="max-w-2xl text-muted">
            Textbooks, notes, past papers and images, filed by curriculum. Uploaded files are kept as versions. Nothing
            is used for questions until it has been read and approved.
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          <Button variant="secondary" onClick={() => setDialog('curricula')}>
            <Settings2 aria-hidden="true" className="size-4" /> Curricula
          </Button>
          <Button onClick={() => setDialog('upload')} disabled={curricula.isPending}>
            <BookPlus aria-hidden="true" className="size-4" /> Upload materials
          </Button>
        </div>
      </div>

      {notice && <Alert tone="success" title={notice} />}

      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
        <SelectField label="Curriculum" value={curriculumId} onChange={(e) => pickCurriculum(e.target.value)}>
          <option value="">All curricula</option>
          {(curricula.data ?? []).map((c) => (
            <option key={c.id} value={c.id}>
              {curriculumName(c)}
              {c.status === 'ARCHIVED' ? ' (archived)' : ''}
            </option>
          ))}
        </SelectField>
        <SelectField label="Type" value={type} onChange={(e) => pickType(e.target.value as MaterialType | '')}>
          <option value="">All types</option>
          {MATERIAL_TYPES.map((t) => (
            <option key={t.value} value={t.value}>
              {t.label}
            </option>
          ))}
        </SelectField>
        <SelectField label="Show" value={status} onChange={(e) => pickStatus(e.target.value as 'ACTIVE' | 'ARCHIVED' | '')}>
          <option value="ACTIVE">Active</option>
          <option value="ARCHIVED">Archived</option>
          <option value="">Active and archived</option>
        </SelectField>
        <TextField
          label="Search materials"
          placeholder="Title, author or publisher"
          maxLength={100}
          value={search}
          onChange={(e) => typeSearch(e.target.value)}
        />
      </div>

      {materials.isPending || curricula.isPending ? (
        <div className="flex flex-col gap-2" aria-busy="true">
          <p role="status" className="sr-only">
            Loading materials…
          </p>
          {Array.from({ length: 4 }, (_, i) => (
            <Skeleton key={i} className="h-14 w-full" />
          ))}
        </div>
      ) : materials.isError || curricula.isError ? (
        <ErrorState
          title="We couldn’t load the library"
          onRetry={() => {
            void materials.refetch();
            void curricula.refetch();
          }}
        />
      ) : materials.data.items.length === 0 ? (
        filtered ? (
          <EmptyState icon={Library} title="No materials match">
            <p>Try another curriculum, type or search.</p>
          </EmptyState>
        ) : (
          <EmptyState
            icon={Library}
            title="The library is empty"
            action={<Button onClick={() => setDialog('upload')}>Upload materials</Button>}
          >
            <p>
              {activeCurricula.length === 0
                ? 'Start by adding a curriculum, for example “Cambridge International · AS & A Level · Biology (9700)”, then upload its textbooks and papers.'
                : 'Upload textbooks, notes, past papers or images to get started.'}
            </p>
          </EmptyState>
        )
      ) : (
        <>
          <div className="relative overflow-x-auto rounded-lg border border-border bg-surface">
            <table className="w-full border-collapse text-[14.5px]">
              <caption className="sr-only">Materials, {materials.data.page.totalElements} in total</caption>
              <thead>
                <tr className="border-b border-border bg-[#fafbfc] text-left text-[12.5px] font-bold tracking-wider text-muted uppercase">
                  <th scope="col" className="px-4 py-3">Material</th>
                  <th scope="col" className="px-4 py-3">Type</th>
                  <th scope="col" className="px-4 py-3">File</th>
                  <th scope="col" className="px-4 py-3">Status</th>
                  <th scope="col" className="px-4 py-3">Updated</th>
                </tr>
              </thead>
              <tbody>
                {materials.data.items.map((m) => (
                  <tr key={m.id} className="border-b border-border last:border-b-0">
                    <td className="px-4 py-3">
                      <Link to={`/admin/library/${m.id}`} className="font-semibold">
                        {m.title}
                      </Link>
                      <p className="text-[13px] text-muted">{curriculumName(byId.get(m.curriculumId))}</p>
                    </td>
                    <td className="px-4 py-3 text-ink-2">{typeLabel(m.type)}</td>
                    <td className="px-4 py-3 text-ink-2">
                      {m.current.fileType} · {formatBytes(m.current.sizeBytes)}
                      {m.currentVersionNo > 1 && <span className="block text-[13px] text-muted">Version {m.currentVersionNo}</span>}
                    </td>
                    <td className="px-4 py-3">
                      <div className="flex flex-wrap gap-1.5">
                        {m.status === 'ARCHIVED' ? (
                          <Badge>Archived</Badge>
                        ) : (
                          <>
                            <ProcessingBadge status={m.current.processingStatus} />
                            <ApprovalBadge status={m.approvalStatus} />
                          </>
                        )}
                      </div>
                    </td>
                    <td className="px-4 py-3 text-ink-2 tabular-nums">{dateFormat.format(new Date(m.updatedAt))}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <div className="flex flex-wrap items-center justify-between gap-3">
            <p className="text-sm text-muted" aria-live="polite">
              Showing {page * 25 + 1}–{page * 25 + materials.data.items.length} of {materials.data.page.totalElements}
            </p>
            <div className="flex gap-2">
              <Button size="sm" variant="secondary" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>
                Previous
              </Button>
              <Button
                size="sm"
                variant="secondary"
                disabled={page + 1 >= (materials.data.page.totalPages || 1)}
                onClick={() => setPage((p) => p + 1)}
              >
                Next
              </Button>
            </div>
          </div>
        </>
      )}

      {dialog === 'upload' && (
        <UploadDialog
          curricula={activeCurricula}
          initialCurriculumId={curriculumId && byId.get(curriculumId)?.status === 'ACTIVE' ? curriculumId : undefined}
          onAddCurriculum={() => setDialog('curricula')}
          onClose={() => setDialog(null)}
          onDone={(count) => {
            setDialog(null);
            setNotice(count === 1 ? '1 material uploaded.' : `${count} materials uploaded.`);
            refresh();
          }}
        />
      )}
      {dialog === 'curricula' && (
        <CurriculaDialog curricula={curricula.data ?? []} onChanged={refresh} onClose={() => setDialog(null)} />
      )}
    </div>
  );
}
