import { useState, type FormEvent } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ChevronDown, ChevronRight, Package } from 'lucide-react';
import { Alert, Badge, Button, Card, Dialog, ErrorState, SelectField, Skeleton, TextField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { learningAdminKeys, useAdminLessonTree, type Level } from './api';
import {
  activatePackage,
  failedReport,
  importPackageTree,
  packageKeys,
  uploadPackage,
  useKnowledgeRecord,
  usePackage,
  usePackages,
  useSubtopicUnits,
  type KnowledgePackage,
  type PackageChapter,
  type PackageReport,
  type TreeImported,
} from './packagesApi';
import { importPackagePrompts, promptKeys } from './promptsApi';

const CODE = /^[a-z0-9]+(-[a-z0-9]+)*$/;
const KIND_LABEL = { WITHIN_CHAPTER: 'Same chapter', CROSS_CHAPTER: 'Other chapter', PREREQUISITE: 'Prerequisite' } as const;

function message(error: unknown) {
  return error instanceof ApiError ? error.message : 'Please try again.';
}

function date(iso: string) {
  return new Date(iso).toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' });
}

/**
 * Admin → Learning → category: the approved knowledge package (ADR-022). Upload a version, see what the checks found,
 * choose the active version, read its records, and create the chapters and subtopics from it.
 */
export function PackagesCard({ categoryId, levels }: { categoryId: string; levels: Level[] }) {
  const packages = usePackages(categoryId);
  const [uploading, setUploading] = useState(false);

  return (
    <Card className="flex flex-col gap-4 p-5">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h2 className="text-lg font-bold">Knowledge packages</h2>
          <p className="text-muted">
            The approved knowledge this category’s lessons are written from. Each upload is checked in full before anything is
            saved.
          </p>
        </div>
        <Button variant="secondary" onClick={() => setUploading(true)}>
          Upload a package
        </Button>
      </div>
      {packages.isPending ? (
        <div className="flex flex-col gap-2" aria-busy="true">
          <p role="status" className="sr-only">
            Loading packages…
          </p>
          <Skeleton className="h-14 w-full" />
        </div>
      ) : packages.isError ? (
        <ErrorState title="We couldn’t load the packages" onRetry={() => void packages.refetch()} />
      ) : packages.data.length === 0 ? (
        <p className="flex items-center gap-2 text-muted">
          <Package aria-hidden="true" className="size-5" /> No package yet. Upload the package’s zip file to check it and import
          it.
        </p>
      ) : (
        <>
          <VersionList categoryId={categoryId} packages={packages.data} />
          {packages.data
            .filter((p) => p.status === 'ACTIVE')
            .map((p) => (
              <ActivePackage key={p.id} categoryId={categoryId} pkg={p} levels={levels} />
            ))}
        </>
      )}
      {uploading && <UploadDialog categoryId={categoryId} onClose={() => setUploading(false)} />}
    </Card>
  );
}

function VersionList({ categoryId, packages }: { categoryId: string; packages: KnowledgePackage[] }) {
  const queryClient = useQueryClient();
  const activate = useMutation({
    mutationFn: (p: KnowledgePackage) => activatePackage(p.id),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: packageKeys.all }),
  });
  return (
    <div className="flex flex-col gap-2">
      <ul className="flex flex-col gap-2" aria-label="Package versions">
        {packages.map((p) => (
          <li
            key={p.id}
            className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border bg-surface px-3 py-2"
          >
            <div className="flex min-w-0 flex-wrap items-center gap-2">
              <span className="font-semibold">{p.name}</span>
              <span className="text-[13px] text-muted">
                {p.code} · version {p.version} · imported {date(p.importedAt)}
              </span>
              <Badge tone={p.status === 'ACTIVE' ? 'free' : 'neutral'}>
                {p.status === 'ACTIVE' ? 'Active' : 'Older version'}
              </Badge>
              <span className="text-[13px] text-muted">
                {p.chapters} chapters, {p.subtopics} subtopics, {p.knowledgeUnits} records
              </span>
            </div>
            {p.status !== 'ACTIVE' && (
              <Button
                size="sm"
                variant="secondary"
                aria-label={`Make version ${p.version} of ${p.name} active`}
                loading={activate.isPending && activate.variables?.id === p.id}
                onClick={() => activate.mutate(p)}
              >
                Make active
              </Button>
            )}
          </li>
        ))}
      </ul>
      {activate.isError && (
        <Alert tone="error" title="The version wasn’t changed">
          <p>{message(activate.error)}</p>
        </Alert>
      )}
      <p className="text-[13px] text-muted" id={`packages-help-${categoryId}`}>
        Only the active version of each package is used for lessons and AI drafts.
      </p>
    </div>
  );
}

function UploadDialog({ categoryId, onClose }: { categoryId: string; onClose: () => void }) {
  const queryClient = useQueryClient();
  const [file, setFile] = useState<File | null>(null);
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [tried, setTried] = useState(false);
  const upload = useMutation({
    mutationFn: () => uploadPackage(categoryId, code.trim(), name.trim(), file as File),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: packageKeys.all }),
  });
  const errors = {
    file: file ? undefined : 'Choose the package’s zip file.',
    code: CODE.test(code.trim()) && code.trim().length <= 60 ? undefined : 'Use lower-case letters, digits and hyphens.',
    name: name.trim() === '' ? 'Enter a name.' : undefined,
  };
  const onSubmit = (e: FormEvent) => {
    e.preventDefault();
    setTried(true);
    if (!errors.file && !errors.code && !errors.name) upload.mutate();
  };
  const report = failedReport(upload.error);
  const done = upload.data;

  return (
    <Dialog
      open
      onClose={onClose}
      title="Upload a knowledge package"
      description="A zip of the approved package. Files, schemas, counts, hashes, statuses, source lines and references are all checked."
      footer={
        done ? (
          <Button onClick={onClose}>Done</Button>
        ) : (
          <>
            <Button variant="secondary" onClick={onClose}>
              Cancel
            </Button>
            <Button type="submit" form="package-upload" loading={upload.isPending}>
              Check and import
            </Button>
          </>
        )
      }
    >
      {done ? (
        <div className="flex flex-col gap-3">
          <Alert tone="success" title={done.created ? 'Package imported.' : 'This version was already imported.'}>
            <p>
              {done.summary.name}, version {done.summary.version}: {done.summary.chapters} chapters, {done.summary.subtopics}{' '}
              subtopics and {done.summary.knowledgeUnits} records.
              {done.created && done.summary.status === 'ACTIVE' && ' It is now the active version.'}
            </p>
          </Alert>
          <Checks report={done.report} />
        </div>
      ) : (
        <form id="package-upload" onSubmit={onSubmit} className="flex flex-col gap-3" noValidate>
          <div className="flex flex-col gap-1.5">
            <label htmlFor="package-file" className="text-sm font-semibold">
              Package (.zip, up to 50 MB)
            </label>
            <input
              id="package-file"
              type="file"
              accept=".zip,application/zip"
              aria-invalid={tried && errors.file ? true : undefined}
              aria-describedby={tried && errors.file ? 'package-file-error' : undefined}
              onChange={(e) => setFile(e.target.files?.[0] ?? null)}
              className="text-[15px] file:mr-3 file:rounded-md file:border file:border-border-strong file:bg-surface file:px-3 file:py-2 file:font-semibold"
            />
            {tried && errors.file && (
              <p id="package-file-error" className="text-sm text-danger-ink">
                {errors.file}
              </p>
            )}
          </div>
          <TextField
            label="Code"
            help="Stays the same across versions, for example cambridge-biology-9700."
            value={code}
            maxLength={60}
            error={tried ? errors.code : undefined}
            onChange={(e) => setCode(e.target.value)}
          />
          <TextField
            label="Name"
            value={name}
            maxLength={200}
            error={tried ? errors.name : undefined}
            onChange={(e) => setName(e.target.value)}
          />
          {upload.isError && (
            <Alert tone="error" title="The package wasn’t imported">
              <p>{message(upload.error)}</p>
            </Alert>
          )}
          {report && <Checks report={report} />}
        </form>
      )}
    </Dialog>
  );
}

/** Each check with its first few problems; failed checks first. */
function Checks({ report }: { report: PackageReport }) {
  const checks = [...report.checks].sort((a, b) => Number(a.passed) - Number(b.passed));
  return (
    <ul className="flex flex-col gap-1.5" aria-label="Package checks">
      {checks.map((c) => (
        <li key={c.id} className="text-[15px]">
          <span className="flex items-center gap-2">
            <Badge tone={c.passed ? 'free' : 'danger'}>{c.passed ? 'Passed' : 'Failed'}</Badge>
            {c.title}
            {!c.passed && <span className="text-[13px] text-muted">({c.problemCount})</span>}
          </span>
          {!c.passed && c.problems.length > 0 && (
            <ul className="mt-1 ml-4 list-disc text-[13px] text-muted">
              {c.problems.slice(0, 5).map((p) => (
                <li key={p}>{p}</li>
              ))}
              {c.problemCount > 5 && <li>and {c.problemCount - 5} more</li>}
            </ul>
          )}
        </li>
      ))}
    </ul>
  );
}

function ActivePackage({ categoryId, pkg, levels }: { categoryId: string; pkg: KnowledgePackage; levels: Level[] }) {
  const detail = usePackage(pkg.id);
  const [open, setOpen] = useState(false);
  const [record, setRecord] = useState<string | null>(null);
  return (
    <section className="flex flex-col gap-3 border-t border-border pt-4" aria-labelledby={`pkg-${pkg.id}`}>
      <h3 id={`pkg-${pkg.id}`} className="font-bold">
        {pkg.name}, version {pkg.version}
      </h3>
      <TreeImport categoryId={categoryId} pkg={pkg} levels={levels} />
      <PromptImport pkg={pkg} />
      <div>
        <Button variant="ghost" size="sm" aria-expanded={open} onClick={() => setOpen(!open)}>
          {open ? <ChevronDown aria-hidden="true" className="size-4" /> : <ChevronRight aria-hidden="true" className="size-4" />}
          Browse chapters and records
        </Button>
      </div>
      {open &&
        (detail.isPending ? (
          <Skeleton className="h-24 w-full" />
        ) : detail.isError ? (
          <ErrorState title="We couldn’t load the package" onRetry={() => void detail.refetch()} />
        ) : (
          <ul className="flex flex-col gap-2" aria-label="Chapters in the package">
            {detail.data.chapters.map((c) => (
              <ChapterRow key={c.chapterId} packageId={pkg.id} chapter={c} onRecord={setRecord} />
            ))}
          </ul>
        ))}
      {record && <RecordDialog categoryId={categoryId} knowledgeId={record} onClose={() => setRecord(null)} />}
    </section>
  );
}

function ChapterRow({
  packageId,
  chapter,
  onRecord,
}: {
  packageId: string;
  chapter: PackageChapter;
  onRecord: (knowledgeId: string) => void;
}) {
  const [subtopic, setSubtopic] = useState<string | null>(null);
  const units = useSubtopicUnits(packageId, subtopic);
  return (
    <li className="rounded-md border border-border px-3 py-2">
      <p className="font-semibold">
        <span className="text-[13px] text-muted">{chapter.chapterId}</span> {chapter.title}
      </p>
      <ul className="mt-1 flex flex-col gap-1">
        {chapter.subtopics.map((s) => (
          <li key={s.subtopicId}>
            <button
              type="button"
              className="text-left text-[15px] text-primary-ink underline-offset-2 hover:underline"
              aria-expanded={subtopic === s.subtopicId}
              onClick={() => setSubtopic(subtopic === s.subtopicId ? null : s.subtopicId)}
            >
              {s.subtopicId} {s.title} ({s.knowledgeUnits} records)
            </button>
            {subtopic === s.subtopicId &&
              (units.isPending ? (
                <Skeleton className="mt-1 h-10 w-full" />
              ) : units.isError ? (
                <p className="text-sm text-danger-ink">{message(units.error)}</p>
              ) : (
                <ul className="mt-1 ml-4 flex flex-col gap-1 border-l border-border pl-3">
                  {units.data.map((u) => (
                    <li key={u.knowledgeId}>
                      <button
                        type="button"
                        className="text-left text-[15px] underline-offset-2 hover:underline"
                        onClick={() => onRecord(u.knowledgeId)}
                      >
                        <span className="text-[13px] text-muted">{u.knowledgeId}</span> {u.conceptTitle}
                      </button>
                    </li>
                  ))}
                </ul>
              ))}
          </li>
        ))}
      </ul>
    </li>
  );
}

function RecordDialog({ categoryId, knowledgeId, onClose }: { categoryId: string; knowledgeId: string; onClose: () => void }) {
  const record = useKnowledgeRecord(categoryId, knowledgeId);
  return (
    <Dialog open onClose={onClose} title={record.data?.unit.conceptTitle ?? knowledgeId} description={knowledgeId}>
      {record.isPending ? (
        <Skeleton className="h-24 w-full" />
      ) : record.isError ? (
        <ErrorState title="We couldn’t load the record" onRetry={() => void record.refetch()} />
      ) : (
        <div className="flex flex-col gap-3 text-[15px]">
          <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-1">
            <dt className="text-muted">Level</dt>
            <dd>{record.data.unit.qualificationLevel}</dd>
            <dt className="text-muted">Status</dt>
            <dd>{record.data.unit.approvalStatus}</dd>
            <dt className="text-muted">Objectives</dt>
            <dd>{record.data.unit.objectives.join(', ') || 'None'}</dd>
            <dt className="text-muted">Source</dt>
            <dd>
              {record.data.unit.masterPath}, line {record.data.unit.sourceLine}
            </dd>
          </dl>
          {record.data.masterLine && (
            <blockquote className="rounded-md border-l-4 border-primary bg-surface-2 px-3 py-2">
              {record.data.masterLine}
            </blockquote>
          )}
          <div>
            <h4 className="font-semibold">Links</h4>
            {record.data.links.length === 0 ? (
              <p className="text-muted">No links.</p>
            ) : (
              <ul className="flex flex-col gap-1">
                {record.data.links.map((l) => (
                  <li key={`${l.kind}-${l.direction}-${l.otherId}`}>
                    <Badge tone={l.kind === 'PREREQUISITE' ? 'primary' : 'neutral'}>{KIND_LABEL[l.kind]}</Badge>{' '}
                    {l.direction === 'IN' ? 'from' : 'to'} <span className="text-muted">{l.otherId}</span> {l.otherTitle}
                    {l.mandatory && ' (must be learned first)'}
                  </li>
                ))}
              </ul>
            )}
          </div>
        </div>
      )}
    </Dialog>
  );
}

/** Creates the package's chapters and subtopics as drafts in the lesson tree, or retitles ones made before. */
function TreeImport({ categoryId, pkg, levels }: { categoryId: string; pkg: KnowledgePackage; levels: Level[] }) {
  const queryClient = useQueryClient();
  const tree = useAdminLessonTree(categoryId, true);
  const chapterDepth = levels.find((l) => l.holdsDisplaySettings)?.depth ?? levels.length - 1;
  const parentLevel = levels.find((l) => l.depth === chapterDepth - 1);
  const chapterLevel = levels.find((l) => l.depth === chapterDepth);
  const childLevel = levels.find((l) => l.depth === chapterDepth + 1);
  const [parentId, setParentId] = useState('');
  const run = useMutation({
    mutationFn: () => importPackageTree(pkg.id, parentLevel ? parentId : null),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: learningAdminKeys.all }),
  });
  const parents = tree.data?.nodes.filter((n) => n.depth === chapterDepth - 1) ?? [];
  const result: TreeImported | undefined = run.data;

  if (!chapterLevel || !childLevel) {
    return (
      <Alert tone="warning" title="The tree needs a level below the chapters">
        <p>The package’s subtopics go one level below the chapters. Add that level above to create them from the package.</p>
      </Alert>
    );
  }
  return (
    <div className="flex flex-col gap-2 rounded-md bg-surface-2 p-3">
      <p className="text-[15px]">
        Create the package’s {chapterLevel.pluralName.toLowerCase()} and their {childLevel.pluralName.toLowerCase()} as drafts.
        Running it again only updates titles; nothing is moved or deleted.
      </p>
      <div className="flex flex-wrap items-end gap-2">
        {parentLevel && (
          <SelectField
            label={`Put them in this ${parentLevel.name.toLowerCase()}`}
            value={parentId}
            onChange={(e) => setParentId(e.target.value)}
          >
            <option value="">Choose…</option>
            {parents.map((n) => (
              <option key={n.id} value={n.id}>
                {n.title}
              </option>
            ))}
          </SelectField>
        )}
        <Button
          disabled={(parentLevel !== undefined && parentId === '') || run.isPending}
          loading={run.isPending}
          onClick={() => run.mutate()}
        >
          Create {chapterLevel.pluralName.toLowerCase()} and {childLevel.pluralName.toLowerCase()}
        </Button>
      </div>
      {parentLevel && parents.length === 0 && tree.isSuccess && (
        <p className="text-[13px] text-muted">Add a {parentLevel.name.toLowerCase()} to the tree first.</p>
      )}
      {result && (
        <Alert tone="success" title="Tree updated.">
          <p>
            {result.created} created, {result.retitled} retitled, {result.unchanged} already up to date.
          </p>
        </Alert>
      )}
      {run.isError && (
        <Alert tone="error" title="Nothing was created">
          <p>{message(run.error)}</p>
        </Alert>
      )}
    </div>
  );
}

/** Turns the package's prompt files into prompts: P01 with its page briefs, and the P02 ones (off until their framework arrives). */
function PromptImport({ pkg }: { pkg: KnowledgePackage }) {
  const queryClient = useQueryClient();
  const run = useMutation({
    mutationFn: () => importPackagePrompts(pkg.id),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: promptKeys.all }),
  });
  const r = run.data;
  return (
    <div className="flex flex-col gap-2 rounded-md bg-surface-2 p-3">
      <p className="text-[15px]">
        Import the package’s prompts. The P01 Learn prompt comes with a brief for each subtopic. The P02 Memory Booster prompts
        arrive turned off: they need the P02 master framework, which isn’t in the package. Running it again only adds a version
        where the package text changed.
      </p>
      <div>
        <Button variant="secondary" loading={run.isPending} onClick={() => run.mutate()}>
          Import prompts
        </Button>
      </div>
      {r && (
        <Alert tone="success" title="Prompts imported.">
          <p>
            {r.created} new, {r.updated} updated, {r.unchanged} unchanged; briefs: {r.briefsCreated} new, {r.briefsUpdated}{' '}
            updated, {r.briefsUnchanged} unchanged.
          </p>
          {r.skipped.length > 0 && (
            <ul className="mt-2 list-disc pl-5 text-[13px]">
              {r.skipped.slice(0, 10).map((x) => (
                <li key={x}>{x}</li>
              ))}
              {r.skipped.length > 10 && <li>and {r.skipped.length - 10} more</li>}
            </ul>
          )}
        </Alert>
      )}
      {run.isError && (
        <Alert tone="error" title="No prompts were imported">
          <p>{message(run.error)}</p>
        </Alert>
      )}
    </div>
  );
}
