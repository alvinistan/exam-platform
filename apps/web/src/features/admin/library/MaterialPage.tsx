import { useRef, useState } from 'react';
import { Link, useParams } from 'react-router';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, Download, FileUp, Pencil } from 'lucide-react';
import { Alert, Badge, Button, Card, Dialog, ErrorState, SelectField, Skeleton, TextAreaField, TextField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { IndexCard } from '@/features/admin/ai/IndexCard';
import { AutopilotCard } from '@/features/admin/autopilot/AutopilotCard';
import { ReviewPanel } from './ReviewPanel';
import { ApprovalBadge, ProcessingBadge } from './StatusBadges';
import { detailsSchema, type DetailsValues } from './schema';
import {
  ACCEPT,
  MATERIAL_TYPES,
  curriculumName,
  downloadVersion,
  formatBytes,
  libraryKeys,
  setMaterialArchived,
  typeLabel,
  updateMaterial,
  uploadVersion,
  useCurricula,
  useMaterial,
  type Material,
  type MaterialVersion,
} from './api';

const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

/** One material: its details, every file version (with downloads), a new version, and archive or restore. */
export function MaterialPage() {
  const { materialId } = useParams();
  const queryClient = useQueryClient();
  const material = useMaterial(materialId);
  const curricula = useCurricula(true);
  const [editing, setEditing] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const fileInput = useRef<HTMLInputElement>(null);

  const saved = (m: Material, message: string) => {
    queryClient.setQueryData(libraryKeys.material(m.id), m);
    void queryClient.invalidateQueries({ queryKey: libraryKeys.all });
    setError(null);
    setNotice(message);
  };
  const fail = (e: unknown) => {
    setNotice(null);
    setError(e instanceof ApiError ? (e.problem?.errors?.[0]?.message ?? e.message) : 'That didn’t work. Try again.');
  };

  const newVersion = useMutation({
    mutationFn: (file: File) => uploadVersion(materialId ?? '', file),
    onSuccess: (m) => saved(m, `Version ${m.currentVersionNo} uploaded. It is being read and needs approval again.`),
    onError: fail,
  });
  const archive = useMutation({
    mutationFn: (m: Material) => setMaterialArchived(m.id, m.status === 'ACTIVE'),
    onSuccess: (m) => saved(m, m.status === 'ARCHIVED' ? 'Archived. It can’t be used for new questions.' : 'Restored.'),
    onError: fail,
  });
  const download = useMutation({
    mutationFn: (v: MaterialVersion) => downloadVersion(materialId ?? '', v),
    onError: fail,
  });

  if (material.isPending || curricula.isPending) {
    return (
      <div className="flex flex-col gap-3" aria-busy="true">
        <p role="status" className="sr-only">
          Loading the material…
        </p>
        <Skeleton className="h-10 w-2/3" />
        <Skeleton className="h-48 w-full" />
      </div>
    );
  }
  if (material.isError || curricula.isError) {
    return material.error instanceof ApiError && material.error.isNotFound ? (
      <ErrorState title="This material doesn’t exist">
        <p>
          <Link to="/admin/library">Back to the library</Link>
        </p>
      </ErrorState>
    ) : (
      <ErrorState title="We couldn’t load this material" onRetry={() => void material.refetch()} />
    );
  }

  const m = material.data;
  const curriculum = curricula.data.find((c) => c.id === m.curriculumId);
  const details: [string, string | null][] = [
    ['Curriculum', curriculumName(curriculum)],
    ['Type', typeLabel(m.type)],
    ['Author', m.author],
    ['Publisher', m.publisher],
    ['Edition', m.edition],
    ['Year', m.publicationYear?.toString() ?? null],
    ['Source', m.source],
    ['Licence', m.licence],
    ['Notes', m.notes],
  ];

  return (
    <div className="flex flex-col gap-5">
      <Link to="/admin/library" className="flex w-fit items-center gap-1.5 text-sm font-semibold">
        <ArrowLeft aria-hidden="true" className="size-4" /> Material library
      </Link>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="text-2xl font-extrabold tracking-tight">{m.title}</h1>
          <div className="mt-2 flex flex-wrap gap-1.5">
            {m.status === 'ARCHIVED' ? <Badge>Archived</Badge> : <ProcessingBadge status={m.current.processingStatus} />}
            <ApprovalBadge status={m.approvalStatus} />
          </div>
        </div>
        <div className="flex flex-wrap gap-2">
          <Button variant="secondary" onClick={() => setEditing(true)}>
            <Pencil aria-hidden="true" className="size-4" /> Edit details
          </Button>
          <Button variant="ghost" loading={archive.isPending} onClick={() => archive.mutate(m)}>
            {m.status === 'ACTIVE' ? 'Archive' : 'Restore'}
          </Button>
        </div>
      </div>

      {notice && <Alert tone="success" title={notice} />}
      {error && <Alert tone="error" title={error} />}

      <Card className="p-6">
        <h2 className="mb-3 text-lg font-bold">Details</h2>
        <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-2">
          {details
            .filter(([, value]) => value)
            .map(([label, value]) => (
              <div key={label}>
                <dt className="text-[13px] font-semibold text-muted">{label}</dt>
                <dd className="break-words">{value}</dd>
              </div>
            ))}
        </dl>
      </Card>

      <ReviewPanel material={m} />
      <IndexCard materialId={m.id} approved={m.approvalStatus === 'APPROVED' && m.status === 'ACTIVE'} />
      {m.type !== 'IMAGE' && (
        <AutopilotCard materialId={m.id} title={m.title} ready={m.approvalStatus === 'APPROVED' && m.status === 'ACTIVE'} />
      )}

      <Card className="flex flex-col gap-4 p-6">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h2 className="text-lg font-bold">Files</h2>
          {m.status === 'ACTIVE' && (
            <>
              <input
                ref={fileInput}
                type="file"
                accept={m.type === 'IMAGE' ? '.png,.jpg,.jpeg,.webp' : ACCEPT}
                className="sr-only"
                aria-label="Choose a new version"
                tabIndex={-1}
                onChange={(e) => {
                  const file = e.target.files?.[0];
                  e.target.value = '';
                  if (file) newVersion.mutate(file);
                }}
              />
              <Button variant="secondary" loading={newVersion.isPending} onClick={() => fileInput.current?.click()}>
                <FileUp aria-hidden="true" className="size-4" /> Upload a new version
              </Button>
            </>
          )}
        </div>
        <div className="relative overflow-x-auto rounded-md border border-border">
          <table className="w-full border-collapse text-[14.5px]">
            <caption className="sr-only">File versions, newest first</caption>
            <thead>
              <tr className="border-b border-border bg-[#fafbfc] text-left text-[12.5px] font-bold tracking-wider text-muted uppercase">
                <th scope="col" className="px-4 py-3">
                  Version
                </th>
                <th scope="col" className="px-4 py-3">
                  File
                </th>
                <th scope="col" className="px-4 py-3">
                  Uploaded
                </th>
                <th scope="col" className="px-4 py-3">
                  Reading
                </th>
                <th scope="col" className="px-4 py-3">
                  <span className="sr-only">Download</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {m.versions.map((v) => (
                <tr key={v.id} className="border-b border-border last:border-b-0">
                  <td className="px-4 py-3 font-semibold tabular-nums">
                    {v.versionNo}
                    {v.versionNo === m.currentVersionNo && <span className="ml-2 font-normal text-muted">(current)</span>}
                  </td>
                  <td className="px-4 py-3">
                    <p className="break-all">{v.originalFilename}</p>
                    <p className="text-[13px] text-muted">
                      {v.fileType} · {formatBytes(v.sizeBytes)}
                    </p>
                  </td>
                  <td className="px-4 py-3 text-ink-2">{dateTime.format(new Date(v.uploadedAt))}</td>
                  <td className="px-4 py-3">
                    <ProcessingBadge status={v.processingStatus} />
                  </td>
                  <td className="px-4 py-3 text-right">
                    <Button
                      size="sm"
                      variant="ghost"
                      aria-label={`Download version ${v.versionNo}`}
                      loading={download.isPending && download.variables?.id === v.id}
                      onClick={() => download.mutate(v)}
                    >
                      <Download aria-hidden="true" className="size-4" />
                    </Button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Card>

      {editing && (
        <EditDialog
          material={m}
          curricula={curricula.data.filter((c) => c.status === 'ACTIVE' || c.id === m.curriculumId)}
          onClose={() => setEditing(false)}
          onSaved={(updated) => {
            setEditing(false);
            saved(updated, 'Details saved.');
          }}
        />
      )}
    </div>
  );
}

function EditDialog({
  material: m,
  curricula,
  onClose,
  onSaved,
}: {
  material: Material;
  curricula: { id: string; board: string; level: string; subjectLabel: string }[];
  onClose: () => void;
  onSaved: (m: Material) => void;
}) {
  const [title, setTitle] = useState(m.title);
  const [titleError, setTitleError] = useState<string | null>(null);
  const { register, handleSubmit, formState } = useForm<DetailsValues>({
    resolver: zodResolver(detailsSchema),
    defaultValues: {
      curriculumId: m.curriculumId,
      type: m.type,
      source: m.source,
      licence: m.licence,
      author: m.author ?? '',
      publisher: m.publisher ?? '',
      edition: m.edition ?? '',
      publicationYear: m.publicationYear?.toString() ?? '',
      notes: m.notes ?? '',
    },
  });
  const save = useMutation({
    mutationFn: (v: DetailsValues) =>
      updateMaterial(m.id, m.version, {
        curriculumId: v.curriculumId,
        title: title.trim(),
        type: v.type,
        author: v.author.trim() || null,
        publisher: v.publisher.trim() || null,
        edition: v.edition.trim() || null,
        publicationYear: v.publicationYear ? Number(v.publicationYear) : null,
        source: v.source.trim(),
        licence: v.licence.trim(),
        notes: v.notes.trim() || null,
      }),
    onSuccess: onSaved,
  });
  const error = save.error instanceof ApiError ? (save.error.problem?.errors?.[0]?.message ?? save.error.message) : null;

  return (
    <Dialog open onClose={onClose} title="Edit details" className="max-w-2xl">
      <form
        noValidate
        className="flex flex-col gap-4"
        onSubmit={handleSubmit((v) => {
          if (title.trim().length < 2) {
            setTitleError('Use at least 2 characters.');
            return;
          }
          setTitleError(null);
          save.mutate(v);
        })}
      >
        <TextField
          label="Title"
          maxLength={200}
          value={title}
          error={titleError ?? undefined}
          onChange={(e) => setTitle(e.target.value)}
        />
        <div className="grid gap-4 sm:grid-cols-2">
          <div className="sm:col-span-2">
            <SelectField label="Curriculum" {...register('curriculumId')}>
              {curricula.map((c) => (
                <option key={c.id} value={c.id}>
                  {c.board} · {c.level} · {c.subjectLabel}
                </option>
              ))}
            </SelectField>
          </div>
          <SelectField label="Type" {...register('type')}>
            {MATERIAL_TYPES.map((t) => (
              <option key={t.value} value={t.value}>
                {t.label}
              </option>
            ))}
          </SelectField>
          <TextField
            label="Year (optional)"
            inputMode="numeric"
            maxLength={4}
            error={formState.errors.publicationYear?.message}
            {...register('publicationYear')}
          />
          <TextField label="Source" maxLength={500} error={formState.errors.source?.message} {...register('source')} />
          <TextField label="Licence" maxLength={500} error={formState.errors.licence?.message} {...register('licence')} />
          <TextField label="Author (optional)" maxLength={200} {...register('author')} />
          <TextField label="Publisher (optional)" maxLength={200} {...register('publisher')} />
          <TextField label="Edition (optional)" maxLength={60} {...register('edition')} />
          <div className="sm:col-span-2">
            <TextAreaField label="Notes (optional)" rows={2} maxLength={2000} {...register('notes')} />
          </div>
        </div>
        {error && <Alert tone="error" title={error} />}
        <div className="flex justify-end gap-2">
          <Button type="button" variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" loading={save.isPending}>
            Save details
          </Button>
        </div>
      </form>
    </Dialog>
  );
}
