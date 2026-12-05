import { useEffect, useState } from 'react';
import { Link } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { FileSearch, ImageOff, Upload } from 'lucide-react';
import {
  Alert,
  Badge,
  Button,
  Card,
  CheckboxField,
  EmptyState,
  ErrorState,
  SelectField,
  Skeleton,
  TextAreaField,
} from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { useModels, useTasks, type AiModel } from '@/features/admin/ai/api';
import { UploadDialog } from '@/features/admin/library/UploadDialog';
import { ApprovalBadge, ProcessingBadge } from '@/features/admin/library/StatusBadges';
import {
  curriculumName,
  fetchVersionFile,
  libraryKeys,
  typeLabel,
  useCurricula,
  useMaterials,
  type Material,
  type MaterialType,
} from '@/features/admin/library/api';
import {
  IMAGE_TYPES,
  PAPER_TYPES,
  categoryKeys,
  saveSettings,
  useCategoryOverview,
  useCategoryPapers,
  type SettingsInput,
} from './api';

const message = (e: unknown) =>
  e instanceof ApiError ? (e.problem?.errors?.[0]?.message ?? e.problem?.detail ?? e.message) : 'That didn’t work. Try again.';

/** Upload into one of the category's curricula; with none yet, the admin is sent to add one first. */
function useUpload(categoryId: string) {
  const queryClient = useQueryClient();
  const curricula = useCurricula(false, categoryId);
  const [open, setOpen] = useState(false);
  const [notice, setNotice] = useState<string>();
  const done = (count: number) => {
    setOpen(false);
    setNotice(count === 1 ? '1 file uploaded. It is being read.' : `${count} files uploaded. They are being read.`);
    void queryClient.invalidateQueries({ queryKey: libraryKeys.all });
    void queryClient.invalidateQueries({ queryKey: categoryKeys.overview(categoryId) });
  };
  return { curricula, open, setOpen, notice, done };
}

export function MaterialsSection({
  categoryId,
  types,
  title,
  intro,
  empty,
  goToCurricula,
  uploadType,
}: {
  categoryId: string;
  types: readonly MaterialType[];
  title: string;
  intro: string;
  empty: string;
  goToCurricula: () => void;
  uploadType?: MaterialType;
}) {
  const [page, setPage] = useState(0);
  const list = useMaterials({ categoryId, types, status: 'ACTIVE', page, size: 25 });
  const upload = useUpload(categoryId);
  const names = new Map((upload.curricula.data ?? []).map((c) => [c.id, curriculumName(c)]));
  const noCurricula = upload.curricula.data?.length === 0;
  const headingId = `materials-${types.join('-').toLowerCase()}`;

  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-4">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h2 id={headingId} className="text-lg font-bold">
            {title}
          </h2>
          <p className="max-w-2xl text-[14px] text-muted">{intro}</p>
        </div>
        <Button disabled={noCurricula} onClick={() => upload.setOpen(true)}>
          <Upload aria-hidden="true" className="size-4" /> Upload
        </Button>
      </div>
      {upload.notice && <Alert tone="success" title={upload.notice} />}
      {noCurricula ? (
        <EmptyState
          title="Add a curriculum first"
          action={
            <Button variant="secondary" onClick={goToCurricula}>
              Go to curricula
            </Button>
          }
        >
          Files are filed under a curriculum of this category.
        </EmptyState>
      ) : list.isPending ? (
        <Skeleton className="h-32" />
      ) : list.isError ? (
        <ErrorState onRetry={() => void list.refetch()} />
      ) : list.data.items.length === 0 ? (
        <EmptyState title={empty}>Upload a file to start.</EmptyState>
      ) : (
        <>
          <ul className="flex flex-col divide-y divide-border rounded-lg border border-border bg-surface">
            {list.data.items.map((m) => (
              <li key={m.id} className="flex flex-wrap items-center justify-between gap-2 px-4 py-3">
                <span className="min-w-0">
                  <Link to={`/admin/library/${m.id}`} className="font-semibold">
                    {m.title}
                  </Link>
                  <span className="block text-[13px] text-muted">
                    {typeLabel(m.type)} · {names.get(m.curriculumId) ?? 'Archived curriculum'}
                  </span>
                </span>
                <span className="flex flex-wrap items-center gap-2">
                  <ProcessingBadge status={m.current.processingStatus} />
                  <ApprovalBadge status={m.approvalStatus} />
                </span>
              </li>
            ))}
          </ul>
          {list.data.page.totalPages > 1 && (
            <div className="flex items-center justify-end gap-2 text-[14px]">
              <Button size="sm" variant="secondary" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>
                Previous
              </Button>
              <span>
                Page {page + 1} of {list.data.page.totalPages}
              </span>
              <Button
                size="sm"
                variant="secondary"
                disabled={page + 1 >= list.data.page.totalPages}
                onClick={() => setPage((p) => p + 1)}
              >
                Next
              </Button>
            </div>
          )}
        </>
      )}
      {upload.open && (
        <UploadDialog
          curricula={upload.curricula.data ?? []}
          initialCurriculumId={undefined}
          initialType={uploadType ?? types[0]}
          onAddCurriculum={goToCurricula}
          onClose={() => upload.setOpen(false)}
          onDone={upload.done}
        />
      )}
    </section>
  );
}

export function PapersSection({ categoryId, goToCurricula }: { categoryId: string; goToCurricula: () => void }) {
  const readings = useCategoryPapers(categoryId);
  return (
    <div className="flex flex-col gap-8">
      <MaterialsSection
        categoryId={categoryId}
        types={PAPER_TYPES}
        title="Past papers and mark schemes"
        intro="Upload each paper with its mark scheme. Reading a paper finds its questions, with answers from the mark scheme."
        empty="No past papers yet"
        goToCurricula={goToCurricula}
        uploadType="PAST_PAPER"
      />
      <section aria-labelledby="readings" className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h2 id="readings" className="text-lg font-bold">
            Papers read
          </h2>
          <Link to="/admin/ai/papers" className="inline-flex items-center gap-1.5 font-semibold">
            <FileSearch aria-hidden="true" className="size-4" /> Read a past paper
          </Link>
        </div>
        {readings.isPending ? (
          <Skeleton className="h-20" />
        ) : readings.isError ? (
          <ErrorState onRetry={() => void readings.refetch()} />
        ) : readings.data.length === 0 ? (
          <p className="text-[14px] text-muted">No papers of this category have been read yet.</p>
        ) : (
          <ul className="flex flex-col divide-y divide-border rounded-lg border border-border bg-surface">
            {readings.data.map((e) => (
              <li key={e.id} className="flex flex-wrap items-center justify-between gap-2 px-4 py-3">
                <Link to={`/admin/ai/papers/${e.id}`} className="font-semibold">
                  {e.sourceLabel}
                </Link>
                <span className="text-[13px] text-muted">
                  {e.counts.total} questions · {e.counts.approved} approved
                </span>
              </li>
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}

/** Image files of the category, shown as small previews; each can be labelled to make questions (Phase 12). */
export function ImagesSection({ categoryId, goToCurricula }: { categoryId: string; goToCurricula: () => void }) {
  const list = useMaterials({ categoryId, types: IMAGE_TYPES, status: 'ACTIVE', page: 0, size: 100 });
  const upload = useUpload(categoryId);
  const noCurricula = upload.curricula.data?.length === 0;
  return (
    <section aria-labelledby="images" className="flex flex-col gap-4">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h2 id="images" className="text-lg font-bold">
            Image library
          </h2>
          <p className="max-w-2xl text-[14px] text-muted">
            Diagrams and pictures for this category (PNG, JPEG or WebP). Label a diagram’s parts with letters to make questions
            from it.
          </p>
        </div>
        <Button disabled={noCurricula} onClick={() => upload.setOpen(true)}>
          <Upload aria-hidden="true" className="size-4" /> Upload images
        </Button>
      </div>
      {upload.notice && <Alert tone="success" title={upload.notice} />}
      {noCurricula ? (
        <EmptyState
          title="Add a curriculum first"
          action={
            <Button variant="secondary" onClick={goToCurricula}>
              Go to curricula
            </Button>
          }
        >
          Images are filed under a curriculum of this category.
        </EmptyState>
      ) : list.isPending ? (
        <Skeleton className="h-40" />
      ) : list.isError ? (
        <ErrorState onRetry={() => void list.refetch()} />
      ) : list.data.items.length === 0 ? (
        <EmptyState title="No images yet">Upload diagrams or pictures to start the library.</EmptyState>
      ) : (
        <ul className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-4">
          {list.data.items.map((m) => (
            <li key={m.id} className="min-w-0">
              <Link to={`/admin/library/${m.id}`} className="flex flex-col gap-1.5 no-underline">
                <Thumb material={m} />
                <span className="truncate text-[13.5px] font-semibold text-ink">{m.title}</span>
              </Link>
              <Link to={`/admin/ai/images/${m.id}`} className="text-[13.5px]" aria-label={`Label ${m.title}`}>
                Label
              </Link>
            </li>
          ))}
        </ul>
      )}
      {upload.open && (
        <UploadDialog
          curricula={upload.curricula.data ?? []}
          initialCurriculumId={undefined}
          initialType="IMAGE"
          onAddCurriculum={goToCurricula}
          onClose={() => upload.setOpen(false)}
          onDone={upload.done}
        />
      )}
    </section>
  );
}

/** The image fetched with the access token (a plain img src can't send it). */
function Thumb({ material: m }: { material: Material }) {
  const [url, setUrl] = useState<string>();
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    let alive = true;
    let made: string | undefined;
    fetchVersionFile(m.id, m.currentVersionNo)
      .then((b) => {
        made = URL.createObjectURL(b);
        if (alive) setUrl(made);
        else URL.revokeObjectURL(made);
      })
      .catch(() => alive && setFailed(true));
    return () => {
      alive = false;
      if (made) URL.revokeObjectURL(made);
    };
  }, [m.id, m.currentVersionNo]);
  return (
    <span className="flex aspect-[4/3] items-center justify-center overflow-hidden rounded-md border border-border bg-surface-2">
      {url ? (
        <img src={url} alt={m.title} className="size-full object-contain" />
      ) : failed ? (
        <ImageOff aria-label="Preview unavailable" className="size-6 text-muted" />
      ) : (
        <Skeleton className="size-full" />
      )}
    </span>
  );
}

/** The category's own AI models (else the site's), notes added to the AI's instructions, and guidance for admins. */
export function AiSection({ categoryId, overview }: { categoryId: string; overview: ReturnType<typeof useCategoryOverview> }) {
  const models = useModels();
  const tasks = useTasks();
  if (overview.isPending || models.isPending || tasks.isPending) return <Skeleton className="h-96" />;
  if (overview.isError || models.isError || tasks.isError) {
    return (
      <ErrorState
        onRetry={() => {
          void overview.refetch();
          void models.refetch();
          void tasks.refetch();
        }}
      />
    );
  }
  const site = (task: 'GENERATION' | 'VALIDATION') => tasks.data.find((t) => t.task === task)?.model ?? null;
  return (
    <AiForm
      key={overview.data.settings.version}
      categoryId={categoryId}
      settings={overview.data.settings}
      models={models.data.filter((m) => m.forText)}
      siteWriter={site('GENERATION')}
      siteChecker={site('VALIDATION')}
    />
  );
}

function AiForm({
  categoryId,
  settings,
  models,
  siteWriter,
  siteChecker,
}: {
  categoryId: string;
  settings: NonNullable<ReturnType<typeof useCategoryOverview>['data']>['settings'];
  models: AiModel[];
  siteWriter: AiModel | null;
  siteChecker: AiModel | null;
}) {
  const queryClient = useQueryClient();
  const [v, setV] = useState<SettingsInput>({
    generationModelId: settings.generationModelId,
    validationModelId: settings.validationModelId,
    allowSameProvider: settings.allowSameProvider,
    writerInstructions: settings.writerInstructions,
    checkerInstructions: settings.checkerInstructions,
    guidance: settings.guidance,
  });
  const [saved, setSaved] = useState(false);
  const save = useMutation({
    mutationFn: () => saveSettings(categoryId, settings.version, v),
    onSuccess: (o) => {
      setSaved(true);
      queryClient.setQueryData(categoryKeys.overview(categoryId), o);
    },
    onError: () => setSaved(false),
  });
  const set = (patch: Partial<SettingsInput>) => {
    setSaved(false);
    setV((x) => ({ ...x, ...patch }));
  };
  const label = (m: AiModel) =>
    `${m.displayName} (${m.provider.toLowerCase()}${m.free ? ', free' : ''})${m.enabled ? '' : ' — off'}`;
  const options = (current: string | null) => models.filter((m) => m.enabled || m.id === current);
  const fieldError = (field: string) =>
    save.error instanceof ApiError ? save.error.problem?.errors?.find((e) => e.field === field)?.message : undefined;
  const otherError =
    save.error && !fieldError('generationModelId') && !fieldError('validationModelId') ? message(save.error) : null;

  return (
    <form
      noValidate
      className="flex flex-col gap-6"
      onSubmit={(e) => {
        e.preventDefault();
        save.mutate();
      }}
    >
      <Card className="flex flex-col gap-4 p-5">
        <div>
          <h2 className="font-bold">AI models</h2>
          <p className="text-[14px] text-muted">
            Leave a model on the site default to use the choice in <Link to="/admin/ai/settings">AI settings</Link>. Budgets are
            shared by all categories.
          </p>
        </div>
        <div className="grid gap-4 sm:grid-cols-2">
          <div className="flex flex-col gap-1">
            <SelectField
              label="Model for writing questions"
              value={v.generationModelId ?? ''}
              onChange={(e) => set({ generationModelId: e.target.value || null })}
            >
              <option value="">Site default{siteWriter ? `: ${siteWriter.displayName}` : ' (none chosen)'}</option>
              {options(v.generationModelId).map((m) => (
                <option key={m.id} value={m.id}>
                  {label(m)}
                </option>
              ))}
            </SelectField>
            {fieldError('generationModelId') && <p className="text-[13px] text-danger-ink">{fieldError('generationModelId')}</p>}
          </div>
          <div className="flex flex-col gap-1">
            <SelectField
              label="Model for checking questions"
              value={v.validationModelId ?? ''}
              onChange={(e) => set({ validationModelId: e.target.value || null, allowSameProvider: false })}
            >
              <option value="">Site default{siteChecker ? `: ${siteChecker.displayName}` : ' (none chosen)'}</option>
              {options(v.validationModelId).map((m) => (
                <option key={m.id} value={m.id}>
                  {label(m)}
                </option>
              ))}
            </SelectField>
            {fieldError('validationModelId') && <p className="text-[13px] text-danger-ink">{fieldError('validationModelId')}</p>}
          </div>
        </div>
        <CheckboxField
          label="Allow the checking model to come from the same provider as the writing model"
          help="Only if you have no other provider. A different provider gives a more independent check."
          disabled={!v.validationModelId}
          checked={v.allowSameProvider}
          onChange={(e) => set({ allowSameProvider: e.target.checked })}
        />
        {models.length === 0 && (
          <Alert tone="info" title="No text models yet">
            Add models in <Link to="/admin/ai/settings">AI settings</Link> first.
          </Alert>
        )}
      </Card>

      <Card className="flex flex-col gap-4 p-5">
        <div>
          <h2 className="font-bold">Instructions for the AI</h2>
          <p className="text-[14px] text-muted">
            Added to every request in this category as a preference. The fixed safety and evidence rules always come first.
          </p>
        </div>
        <TextAreaField
          label="For writing questions"
          help="For example: use Cambridge command words (state, describe, explain); SI units; British spelling."
          rows={4}
          maxLength={2000}
          value={v.writerInstructions ?? ''}
          onChange={(e) => set({ writerInstructions: e.target.value })}
        />
        <TextAreaField
          label="For checking questions"
          help="For example: flag anything outside the 2025 syllabus; numbers must use SI units."
          rows={3}
          maxLength={2000}
          value={v.checkerInstructions ?? ''}
          onChange={(e) => set({ checkerInstructions: e.target.value })}
        />
      </Card>

      <Card className="flex flex-col gap-4 p-5">
        <div>
          <h2 className="font-bold">Guidance for admins</h2>
          <p className="text-[14px] text-muted">
            Shown on this category’s overview for anyone working here. Never sent to the AI.
          </p>
        </div>
        <TextAreaField
          label="Guidance text"
          rows={8}
          maxLength={20000}
          value={v.guidance ?? ''}
          onChange={(e) => set({ guidance: e.target.value })}
        />
      </Card>

      {otherError && <Alert tone="error" title={otherError} />}
      {saved && <Alert tone="success" title="Saved." />}
      <div className="flex flex-wrap items-center justify-end gap-3">
        {settings.updatedAt && (
          <span className="text-[13px] text-muted">
            Last saved {new Date(settings.updatedAt).toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' })}
          </span>
        )}
        <Badge tone="neutral">Version {settings.version}</Badge>
        <Button type="submit" loading={save.isPending}>
          Save
        </Button>
      </div>
    </form>
  );
}
