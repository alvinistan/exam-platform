import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { CheckCircle2, CircleAlert, FileUp, Loader2, Trash2 } from 'lucide-react';
import { Alert, Button, Dialog, SelectField, TextAreaField, TextField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { detailsSchema, type DetailsValues } from './schema';
import {
  ACCEPT,
  MATERIAL_TYPES,
  curriculumName,
  formatBytes,
  titleFromFilename,
  uploadMaterial,
  type Curriculum,
  type MaterialType,
} from './api';

interface Item {
  key: string;
  file: File;
  title: string;
  state: 'waiting' | 'uploading' | 'done' | 'failed';
  error?: string | undefined;
}

const blank = (s: string) => (s.trim() === '' ? null : s.trim());

/** Uploads one or more files with the same details. Each file becomes its own material (version 1). */
export function UploadDialog({
  curricula,
  initialCurriculumId,
  initialType,
  onAddCurriculum,
  onClose,
  onDone,
}: {
  curricula: Curriculum[];
  initialCurriculumId: string | undefined;
  /** The type picked first (e.g. Image in the image library); the admin can change it. */
  initialType?: MaterialType | undefined;
  onAddCurriculum: () => void;
  onClose: () => void;
  onDone: (count: number) => void;
}) {
  const { register, handleSubmit, formState } = useForm<DetailsValues>({
    resolver: zodResolver(detailsSchema),
    defaultValues: {
      curriculumId: initialCurriculumId ?? (curricula.length === 1 ? curricula[0]?.id : '') ?? '',
      type: initialType ?? 'TEXTBOOK',
      source: '',
      licence: '',
      author: '',
      publisher: '',
      edition: '',
      publicationYear: '',
      notes: '',
    },
  });
  const [items, setItems] = useState<Item[]>([]);
  const [running, setRunning] = useState(false);
  const [fileError, setFileError] = useState<string | null>(null);
  const update = (key: string, patch: Partial<Item>) =>
    setItems((list) => list.map((i) => (i.key === key ? { ...i, ...patch } : i)));

  const addFiles = (files: FileList | null) => {
    if (!files) return;
    // Copy the files now: the picker is cleared right after this (so the same file can be chosen again), and the
    // browser empties its FileList with it, before React runs the update below.
    const picked = Array.from(files);
    if (picked.length === 0) return;
    setFileError(null);
    setItems((list) => [
      ...list,
      ...picked.map((file) => ({
        key: `${file.name}-${file.size}-${file.lastModified}-${Math.random().toString(36).slice(2)}`,
        file,
        title: titleFromFilename(file.name),
        state: 'waiting' as const,
      })),
    ]);
  };

  const submit = handleSubmit(async (v) => {
    const todo = items.filter((i) => i.state !== 'done');
    if (todo.length === 0) {
      setFileError('Choose at least one file.');
      return;
    }
    const badTitle = todo.find((i) => i.title.trim().length < 2);
    if (badTitle) {
      setFileError(`Give “${badTitle.file.name}” a title of at least 2 characters.`);
      return;
    }
    setRunning(true);
    let failed = 0;
    // One at a time: large textbooks shouldn't compete for the connection, and errors stay per file.
    for (const item of todo) {
      update(item.key, { state: 'uploading', error: undefined });
      try {
        await uploadMaterial(
          {
            curriculumId: v.curriculumId,
            title: item.title.trim(),
            type: v.type,
            author: blank(v.author),
            publisher: blank(v.publisher),
            edition: blank(v.edition),
            publicationYear: v.publicationYear ? Number(v.publicationYear) : null,
            source: v.source.trim(),
            licence: v.licence.trim(),
            notes: blank(v.notes),
          },
          item.file,
        );
        update(item.key, { state: 'done' });
      } catch (e) {
        failed++;
        const message =
          e instanceof ApiError
            ? (e.problem?.errors?.[0]?.message ?? e.message)
            : 'The upload stopped. Check your connection and try again.';
        update(item.key, { state: 'failed', error: message });
      }
    }
    setRunning(false);
    if (failed === 0) onDone(todo.length);
  });

  const doneCount = items.filter((i) => i.state === 'done').length;

  if (curricula.length === 0) {
    return (
      <Dialog open onClose={onClose} title="Upload materials">
        <div className="flex flex-col gap-4">
          <p>
            Every material is filed under a curriculum. Add one first, for example “Cambridge International · AS &amp; A Level ·
            Biology (9700)”.
          </p>
          <div className="flex justify-end gap-2">
            <Button variant="secondary" onClick={onClose}>
              Cancel
            </Button>
            <Button onClick={onAddCurriculum}>Add a curriculum</Button>
          </div>
        </div>
      </Dialog>
    );
  }

  return (
    <Dialog
      open
      onClose={running ? () => undefined : onClose}
      title="Upload materials"
      description="Each file becomes its own material with the details below. The same file can't be uploaded twice."
      className="max-w-2xl"
    >
      <form noValidate className="flex flex-col gap-4" onSubmit={(e) => void submit(e)}>
        <div className="grid gap-4 sm:grid-cols-2">
          <div className="sm:col-span-2">
            <SelectField
              label="Curriculum"
              aria-invalid={formState.errors.curriculumId ? true : undefined}
              {...register('curriculumId')}
            >
              <option value="">Choose a curriculum</option>
              {curricula.map((c) => (
                <option key={c.id} value={c.id}>
                  {curriculumName(c)}
                </option>
              ))}
            </SelectField>
            {formState.errors.curriculumId && (
              <p role="alert" className="mt-1 text-[13px] text-danger-ink">
                {formState.errors.curriculumId.message}
              </p>
            )}
            <button type="button" className="mt-1 text-[13px] font-semibold text-primary-ink underline" onClick={onAddCurriculum}>
              Add another curriculum
            </button>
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
          <TextField
            label="Source"
            help="Where the file came from, e.g. “Bought from Cambridge University Press”."
            maxLength={500}
            error={formState.errors.source?.message}
            {...register('source')}
          />
          <TextField
            label="Licence"
            help="What allows you to use it, e.g. “Licensed for our school”."
            maxLength={500}
            error={formState.errors.licence?.message}
            {...register('licence')}
          />
          <TextField label="Author (optional)" maxLength={200} error={formState.errors.author?.message} {...register('author')} />
          <TextField
            label="Publisher (optional)"
            maxLength={200}
            error={formState.errors.publisher?.message}
            {...register('publisher')}
          />
          <TextField
            label="Edition (optional)"
            maxLength={60}
            error={formState.errors.edition?.message}
            {...register('edition')}
          />
          <div className="sm:col-span-2">
            <TextAreaField
              label="Notes (optional)"
              rows={2}
              maxLength={2000}
              error={formState.errors.notes?.message}
              {...register('notes')}
            />
          </div>
        </div>

        <div className="flex flex-col gap-1.5">
          <label htmlFor="library-files" className="text-sm font-semibold">
            Files (PDF, Word, PowerPoint, PNG, JPEG or WebP; up to 500 MB each)
          </label>
          <input
            id="library-files"
            type="file"
            multiple
            accept={ACCEPT}
            disabled={running}
            onChange={(e) => {
              addFiles(e.target.files);
              e.target.value = '';
            }}
            className="text-[15px] file:mr-3 file:rounded-md file:border file:border-border-strong file:bg-surface file:px-3 file:py-2 file:font-semibold"
          />
        </div>

        {items.length > 0 && (
          <ul className="flex flex-col gap-2" aria-label="Files to upload">
            {items.map((item) => (
              <li key={item.key} className="rounded-md border border-border p-3">
                <div className="flex items-start gap-3">
                  <div className="min-w-0 flex-1">
                    <TextField
                      label={`Title for ${item.file.name}`}
                      value={item.title}
                      maxLength={200}
                      disabled={item.state === 'done' || running}
                      onChange={(e) => update(item.key, { title: e.target.value })}
                    />
                    <p className="mt-1 text-[13px] text-muted">
                      {item.file.name} · {formatBytes(item.file.size)}
                    </p>
                  </div>
                  <div className="flex items-center gap-2 pt-7" aria-live="polite">
                    {item.state === 'uploading' && (
                      <span className="flex items-center gap-1 text-sm text-ink-2">
                        <Loader2 aria-hidden="true" className="size-4 animate-spin motion-reduce:animate-none" /> Uploading
                      </span>
                    )}
                    {item.state === 'done' && (
                      <span className="flex items-center gap-1 text-sm text-success-ink">
                        <CheckCircle2 aria-hidden="true" className="size-4" /> Uploaded
                      </span>
                    )}
                    {item.state !== 'done' && !running && (
                      <Button
                        type="button"
                        size="sm"
                        variant="ghost"
                        aria-label={`Remove ${item.file.name}`}
                        onClick={() => setItems((list) => list.filter((i) => i.key !== item.key))}
                      >
                        <Trash2 aria-hidden="true" className="size-4" />
                      </Button>
                    )}
                  </div>
                </div>
                {item.state === 'failed' && (
                  <p className="mt-2 flex items-start gap-1.5 text-[13.5px] text-danger-ink">
                    <CircleAlert aria-hidden="true" className="mt-0.5 size-4 flex-none" /> {item.error}
                  </p>
                )}
              </li>
            ))}
          </ul>
        )}

        {fileError && <Alert tone="error" title={fileError} />}
        {!running && items.some((i) => i.state === 'failed') && (
          <Alert tone="warning" title={`${doneCount} uploaded, ${items.filter((i) => i.state === 'failed').length} not uploaded`}>
            <p>Fix or remove the files marked above, then upload again. Files already uploaded aren’t sent twice.</p>
          </Alert>
        )}

        <div className="flex flex-wrap justify-end gap-2">
          <Button
            type="button"
            variant="secondary"
            disabled={running}
            onClick={() => (doneCount > 0 ? onDone(doneCount) : onClose())}
          >
            {doneCount > 0 ? 'Close' : 'Cancel'}
          </Button>
          <Button type="submit" loading={running}>
            <FileUp aria-hidden="true" className="size-4" /> Upload {items.filter((i) => i.state !== 'done').length || ''}
          </Button>
        </div>
      </form>
    </Dialog>
  );
}
