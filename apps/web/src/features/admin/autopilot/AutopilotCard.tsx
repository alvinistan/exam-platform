import { useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { useMutation } from '@tanstack/react-query';
import { Sparkles } from 'lucide-react';
import { Alert, Badge, Button, Card, Dialog, SelectField, TextField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { useAdminCategories } from '@/features/admin/catalog/api';
import {
  RUN_LABEL,
  previewAutopilot,
  startAutopilot,
  useAutopilotRuns,
  type AutopilotPreview,
  type AutopilotSettings,
} from './api';

const NEW = '__new__';
const money = new Intl.NumberFormat(undefined, { style: 'currency', currency: 'USD', maximumFractionDigits: 2 });

const message = (e: unknown) =>
  e instanceof ApiError ? (e.problem?.errors?.[0]?.message ?? e.message) : 'That didn’t work. Try again.';

/** Book autopilot on a material's page: make an exam from the whole book, and see earlier runs. */
export function AutopilotCard({ materialId, title, ready }: { materialId: string; title: string; ready: boolean }) {
  const [open, setOpen] = useState(false);
  const runs = useAutopilotRuns(materialId, true);
  return (
    <Card className="flex flex-col gap-4 p-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="text-lg font-bold">Book autopilot</h2>
          <p className="text-[13.5px] text-muted">
            Makes an exam from this book: a topic for every approved chapter part, questions at a mix of difficulties, each answer
            checked by the second model, then sent to the Free Public and Main banks for review.
          </p>
        </div>
        <Button disabled={!ready} onClick={() => setOpen(true)}>
          <Sparkles aria-hidden="true" className="size-4" /> Make an exam from this book
        </Button>
      </div>
      {!ready && <p className="text-[13.5px] text-muted">Approve the material first; it is indexed right after.</p>}
      {runs.data && runs.data.length > 0 && (
        <ul className="flex flex-col divide-y divide-line" aria-label="Earlier runs">
          {runs.data.map((r) => (
            <li key={r.run.id} className="flex flex-wrap items-center justify-between gap-2 py-2">
              <Link to={`/admin/ai/autopilot/${r.run.id}`} className="font-semibold">
                {r.run.examTitle}
              </Link>
              <span className="flex items-center gap-2 text-[13px] text-muted">
                {r.totals.sentPublic + r.totals.sentMain} sent · {r.totals.done} of {r.totals.topics} topics
                <Badge tone={r.run.status === 'FAILED' ? 'danger' : r.run.status === 'RUNNING' ? 'primary' : 'neutral'}>
                  {RUN_LABEL[r.run.status]}
                </Badge>
              </span>
            </li>
          ))}
        </ul>
      )}
      {open && <StartDialog materialId={materialId} title={title} onClose={() => setOpen(false)} />}
    </Card>
  );
}

function StartDialog({ materialId, title, onClose }: { materialId: string; title: string; onClose: () => void }) {
  const navigate = useNavigate();
  const categories = useAdminCategories();
  const [examTitle, setExamTitle] = useState(title.slice(0, 160));
  const [category, setCategory] = useState(NEW);
  const [newCategory, setNewCategory] = useState('');
  const [settings, setSettings] = useState<AutopilotSettings>({
    perTopic: 5,
    simple: 40,
    medium: 40,
    hard: 20,
    publicPercent: 20,
    figures: 2,
  });
  const [preview, setPreview] = useState<AutopilotPreview | null>(null);
  const [error, setError] = useState<string | null>(null);
  const mixTotal = settings.simple + settings.medium + settings.hard;

  const check = useMutation({
    mutationFn: () => previewAutopilot(materialId, settings),
    onSuccess: (p) => {
      setError(null);
      setPreview(p);
    },
    onError: (e) => setError(message(e)),
  });
  const start = useMutation({
    mutationFn: () =>
      startAutopilot({
        materialId,
        categoryId: category === NEW ? null : category,
        newCategoryName: category === NEW ? newCategory.trim() : null,
        examTitle: examTitle.trim(),
        settings,
      }),
    onSuccess: (d) => void navigate(`/admin/ai/autopilot/${d.run.id}`),
    onError: (e) => setError(message(e)),
  });

  const number = (key: keyof AutopilotSettings, label: string, min: number, max: number) => (
    <TextField
      label={label}
      type="number"
      min={min}
      max={max}
      value={settings[key]}
      onChange={(e) => {
        setPreview(null);
        setSettings({ ...settings, [key]: Math.max(min, Math.min(max, Number(e.target.value) || 0)) });
      }}
    />
  );

  const canStart =
    preview !== null &&
    preview.blockers.length === 0 &&
    mixTotal === 100 &&
    examTitle.trim().length >= 2 &&
    (category !== NEW || newCategory.trim().length >= 2);

  return (
    <Dialog
      open
      onClose={onClose}
      title="Make an exam from this book"
      description="The exam is made as a draft. Every question waits in the review queue before students can see it."
      className="max-w-2xl"
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            Cancel
          </Button>
          <Button variant="secondary" loading={check.isPending} disabled={mixTotal !== 100} onClick={() => check.mutate()}>
            Preview
          </Button>
          <Button loading={start.isPending} disabled={!canStart} onClick={() => start.mutate()}>
            Start
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-4">
        <TextField label="Exam title" maxLength={160} value={examTitle} onChange={(e) => setExamTitle(e.target.value)} />
        <div className="grid gap-3 sm:grid-cols-2">
          <SelectField label="Category" value={category} onChange={(e) => setCategory(e.target.value)}>
            <option value={NEW}>New category…</option>
            {(categories.data ?? [])
              .filter((c) => c.status === 'ACTIVE')
              .map((c) => (
                <option key={c.id} value={c.id}>
                  {c.name}
                </option>
              ))}
          </SelectField>
          {category === NEW && (
            <TextField
              label="New category name"
              maxLength={80}
              value={newCategory}
              onChange={(e) => setNewCategory(e.target.value)}
            />
          )}
        </div>
        <fieldset className="grid gap-3 sm:grid-cols-4">
          <legend className="mb-1 text-sm font-semibold">Questions</legend>
          {number('perTopic', 'Per topic', 1, 30)}
          {number('simple', 'Simple %', 0, 100)}
          {number('medium', 'Medium %', 0, 100)}
          {number('hard', 'Hard %', 0, 100)}
        </fieldset>
        {mixTotal !== 100 && (
          <p className="text-[13px] text-danger-ink">Simple, Medium and Hard add up to {mixTotal}%, not 100%.</p>
        )}
        <div className="grid gap-3 sm:grid-cols-2">
          {number('publicPercent', 'To the Free Public bank (%)', 0, 100)}
          {number('figures', 'Picture questions per topic', 0, 5)}
        </div>
        <p className="text-[13px] text-muted">
          The rest go to the Main bank. Questions the checker can’t confirm stay for you to decide. Picture questions
          show one of the book’s own figures and are made from its caption, free and without AI.
        </p>

        {error && <Alert tone="error" title={error} />}
        {preview && (
          <div className="flex flex-col gap-2 rounded-xl border border-line p-4" aria-live="polite">
            <p className="font-semibold">
              {preview.chapters} chapters, {preview.topics} topics, about {preview.questions} questions
            </p>
            <p className="text-[13.5px]">
              Estimated writing cost: {preview.free ? 'free models' : money.format(preview.writingCostUsd)}
            </p>
            {preview.skipped > 0 && (
              <p className="text-[13.5px] text-muted">{preview.skipped} parts aren’t on the knowledge map and will be skipped.</p>
            )}
            {preview.blockers.map((b) => (
              <Alert key={b} tone="error" title={b} />
            ))}
            {preview.notes.map((n) => (
              <p key={n} className="text-[13px] text-muted">
                {n}
              </p>
            ))}
            <details>
              <summary className="cursor-pointer text-[13.5px] font-semibold">Topics</summary>
              <ol className="mt-2 max-h-56 list-decimal overflow-auto pl-6 text-[13.5px]">
                {preview.plan.map((p) => (
                  <li key={p.sectionId} className={p.nodeId ? '' : 'text-muted line-through'}>
                    {p.chapter} › {p.topic}
                  </li>
                ))}
              </ol>
            </details>
          </div>
        )}
      </div>
    </Dialog>
  );
}
