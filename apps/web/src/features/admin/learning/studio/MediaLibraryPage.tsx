import { useRef, useState } from 'react';
import { Link, useParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { FileText, Upload } from 'lucide-react';
import {
  Alert,
  Badge,
  Button,
  Card,
  CheckboxField,
  Dialog,
  EmptyState,
  ErrorState,
  SelectField,
  Skeleton,
  TextAreaField,
  TextField,
} from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { useAdminCategories } from '@/features/admin/catalog/api';
import {
  deleteMedia,
  isPdf,
  publishable,
  RIGHTS_NAMES,
  studioKeys,
  updateMedia,
  uploadMedia,
  useMediaLibrary,
  type Media,
  type RightsStatus,
} from './studioApi';

function message(error: unknown) {
  return error instanceof ApiError ? error.message : 'Please try again.';
}

function size(bytes: number) {
  return bytes >= 1024 * 1024 ? `${(bytes / 1024 / 1024).toFixed(1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

/**
 * Admin → Learning → category → Media (DESIGN §3.6): the category's lesson images and PDFs, with who owns them and
 * whether someone checked them. Publishing (Phase 9) uses only files that are checked and of known rights.
 */
export function MediaLibraryPage() {
  const { categoryId = '' } = useParams();
  const queryClient = useQueryClient();
  const categories = useAdminCategories();
  const categoryName = categories.data?.find((c) => c.id === categoryId)?.name ?? 'Category';
  const [kind, setKind] = useState<'IMAGE' | 'PDF' | ''>('');
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const [editing, setEditing] = useState<Media | null>(null);
  const library = useMediaLibrary(categoryId, kind, q, page);
  const input = useRef<HTMLInputElement>(null);
  const upload = useMutation({
    mutationFn: (file: File) => uploadMedia(categoryId, file),
    onSuccess: (m) => {
      void queryClient.invalidateQueries({ queryKey: studioKeys.all });
      setEditing(m);
    },
  });
  const pages = library.data ? Math.max(1, Math.ceil(library.data.total / 24)) : 1;

  return (
    <div className="flex flex-col gap-5">
      <title>{`Media · ${categoryName} · Leenex Labs`}</title>
      <nav aria-label="Breadcrumb" className="text-sm text-muted">
        <Link to="/admin/learning">Learning</Link> <span aria-hidden="true">/</span>{' '}
        <Link to={`/admin/learning/${categoryId}`}>{categoryName}</Link> <span aria-hidden="true">/</span> Media
      </nav>
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h1 className="text-2xl font-extrabold tracking-tight">Media</h1>
          <p className="text-muted">
            Images (PNG, JPEG or WebP, up to 5 MB) and PDFs for downloads (up to 10 MB). A lesson can be published only with files
            whose rights are recorded and that someone has checked.
          </p>
        </div>
        <div>
          <input
            ref={input}
            type="file"
            hidden
            accept="image/png,image/jpeg,image/webp,application/pdf"
            aria-label="File to upload"
            onChange={(e) => {
              const file = e.target.files?.[0];
              if (file) upload.mutate(file);
              e.target.value = '';
            }}
          />
          <Button loading={upload.isPending} onClick={() => input.current?.click()}>
            <Upload aria-hidden="true" className="size-4" /> Upload
          </Button>
        </div>
      </div>
      {upload.isError && (
        <Alert tone="error" title="The file wasn’t uploaded">
          <p>{message(upload.error)}</p>
        </Alert>
      )}
      <div className="flex flex-wrap items-end gap-3">
        <SelectField
          label="Show"
          value={kind}
          onChange={(e) => {
            setKind(e.target.value as 'IMAGE' | 'PDF' | '');
            setPage(0);
          }}
        >
          <option value="">Everything</option>
          <option value="IMAGE">Images</option>
          <option value="PDF">PDFs</option>
        </SelectField>
        <div className="min-w-56 flex-1">
          <TextField
            label="Search"
            help="Name, alt text, caption, attribution or a knowledge id."
            value={q}
            onChange={(e) => {
              setQ(e.target.value);
              setPage(0);
            }}
          />
        </div>
      </div>
      {library.isPending ? (
        <Skeleton className="h-48 w-full" />
      ) : library.isError ? (
        <ErrorState title="We couldn’t load the media" onRetry={() => void library.refetch()} />
      ) : library.data.items.length === 0 ? (
        <EmptyState title={q || kind ? 'Nothing matches' : 'No media yet'}>
          <p>{q || kind ? 'Try another search.' : 'Upload images and PDFs to use them in lessons.'}</p>
        </EmptyState>
      ) : (
        <ul className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-4" aria-label="Media">
          {library.data.items.map((m) => (
            <li key={m.key}>
              <Card className="flex h-full flex-col gap-2 p-3">
                {isPdf(m) ? (
                  <div className="flex h-28 items-center justify-center rounded bg-surface-2">
                    <FileText aria-hidden="true" className="size-10 text-muted" />
                  </div>
                ) : (
                  <img src={m.url} alt={m.altText ?? ''} className="h-28 w-full rounded object-cover" />
                )}
                <p className="truncate text-sm font-semibold">{m.fileName ?? m.altText ?? m.key}</p>
                <p className="text-[13px] text-muted">
                  {isPdf(m) ? 'PDF' : `${m.width} × ${m.height}`} · {size(m.sizeBytes)} · used in {m.usedBy}
                </p>
                <div className="flex flex-wrap gap-1">
                  <Badge tone={m.rightsStatus === 'UNKNOWN' ? 'warning' : 'neutral'}>{RIGHTS_NAMES[m.rightsStatus]}</Badge>
                  <Badge tone={m.reviewStatus === 'CHECKED' ? 'free' : 'warning'}>
                    {m.reviewStatus === 'CHECKED' ? 'Checked' : 'Not checked'}
                  </Badge>
                </div>
                <Button size="sm" variant="secondary" className="mt-auto" onClick={() => setEditing(m)}>
                  Details of {m.fileName ?? m.altText ?? 'this file'}
                </Button>
              </Card>
            </li>
          ))}
        </ul>
      )}
      {library.data && pages > 1 && (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="secondary" disabled={page === 0} onClick={() => setPage(page - 1)}>
            Previous
          </Button>
          <span className="text-sm text-muted">
            Page {page + 1} of {pages}
          </span>
          <Button size="sm" variant="secondary" disabled={page + 1 >= pages} onClick={() => setPage(page + 1)}>
            Next
          </Button>
        </div>
      )}
      {editing && <MediaDialog key={editing.key} media={editing} onClose={() => setEditing(null)} />}
    </div>
  );
}

function MediaDialog({ media, onClose }: { media: Media; onClose: () => void }) {
  const queryClient = useQueryClient();
  const pdf = isPdf(media);
  const [alt, setAlt] = useState(media.altText ?? '');
  const [caption, setCaption] = useState(media.caption ?? '');
  const [attribution, setAttribution] = useState(media.attribution ?? '');
  const [rights, setRights] = useState<RightsStatus>(media.rightsStatus);
  const [note, setNote] = useState(media.licenceNote ?? '');
  const [knowledge, setKnowledge] = useState(media.knowledgeIds.join(', '));
  const [checked, setChecked] = useState(media.reviewStatus === 'CHECKED');
  const [confirmDelete, setConfirmDelete] = useState(false);
  const save = useMutation({
    mutationFn: () =>
      updateMedia(media.key, {
        altText: alt.trim() || null,
        caption: caption.trim() || null,
        attribution: attribution.trim() || null,
        rightsStatus: rights,
        licenceNote: note.trim() || null,
        knowledgeIds: knowledge
          .split(/[\s,]+/)
          .map((k) => k.trim())
          .filter(Boolean),
        reviewStatus: checked ? 'CHECKED' : 'UNCHECKED',
        version: media.version,
      }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: studioKeys.all });
      onClose();
    },
  });
  const remove = useMutation({
    mutationFn: () => deleteMedia(media.key),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: studioKeys.all });
      onClose();
    },
  });
  const altMissing = !pdf && checked && !alt.trim();
  return (
    <Dialog
      open
      onClose={onClose}
      title={media.fileName ?? media.altText ?? 'File details'}
      footer={
        <>
          <Button variant="danger" className="mr-auto" disabled={media.usedBy > 0} onClick={() => setConfirmDelete(true)}>
            Delete
          </Button>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button loading={save.isPending} disabled={altMissing} onClick={() => save.mutate()}>
            Save details
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        {pdf ? (
          <a href={media.url} className="text-sm font-semibold">
            Download the PDF
          </a>
        ) : (
          <img src={media.url} alt={media.altText ?? ''} className="max-h-56 rounded object-contain" />
        )}
        {!publishable({ rightsStatus: rights, reviewStatus: checked ? 'CHECKED' : 'UNCHECKED' }) && (
          <Alert tone="warning" title="Lessons using this file can’t be published yet">
            <p>Record who owns it and mark it checked.</p>
          </Alert>
        )}
        {!pdf && (
          <TextField
            label="Alt text"
            help="Suggested when the image is inserted into a lesson."
            value={alt}
            maxLength={500}
            error={altMissing ? 'Describe the image before marking it checked.' : undefined}
            onChange={(e) => setAlt(e.target.value)}
          />
        )}
        <TextField label="Caption" value={caption} maxLength={1000} onChange={(e) => setCaption(e.target.value)} />
        <SelectField label="Rights" value={rights} onChange={(e) => setRights(e.target.value as RightsStatus)}>
          {(Object.keys(RIGHTS_NAMES) as RightsStatus[]).map((r) => (
            <option key={r} value={r}>
              {RIGHTS_NAMES[r]}
            </option>
          ))}
        </SelectField>
        <TextField label="Attribution" value={attribution} maxLength={500} onChange={(e) => setAttribution(e.target.value)} />
        <TextAreaField label="Licence note" rows={2} value={note} maxLength={1000} onChange={(e) => setNote(e.target.value)} />
        <TextField
          label="Knowledge ids"
          help="Records this file illustrates, separated by commas (for example C01-S02-K003)."
          value={knowledge}
          onChange={(e) => setKnowledge(e.target.value)}
        />
        <CheckboxField
          label="Checked"
          help="Someone has confirmed the file is correct and may be used. Generated diagrams are never assumed correct."
          checked={checked}
          onChange={(e) => setChecked(e.target.checked)}
        />
        {media.usedBy > 0 && (
          <p className="text-[13px] text-muted">
            Used in {media.usedBy} lesson {media.usedBy === 1 ? 'version' : 'versions'}, so it can’t be deleted.
          </p>
        )}
        {save.isError && (
          <Alert tone="error" title="The details weren’t saved">
            <p>{message(save.error)}</p>
          </Alert>
        )}
        {confirmDelete && (
          <Alert tone="warning" title="Delete this file?">
            <p>It can’t be brought back.</p>
            <div className="mt-2 flex gap-2">
              <Button size="sm" variant="danger" loading={remove.isPending} onClick={() => remove.mutate()}>
                Delete the file
              </Button>
              <Button size="sm" variant="secondary" onClick={() => setConfirmDelete(false)}>
                Keep it
              </Button>
            </div>
            {remove.isError && <p className="mt-1 text-danger-ink">{message(remove.error)}</p>}
          </Alert>
        )}
      </div>
    </Dialog>
  );
}
