import { useMemo, useState, type FormEvent } from 'react';
import { Link } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { BookOpenCheck, ChevronDown, ChevronRight, Sparkles } from 'lucide-react';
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
  TextField,
  buttonClasses,
} from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { learningAdminKeys, useAdminLessonTree, type Level } from './api';
import {
  applySyllabusTree,
  cancelSyllabusRun,
  planSyllabusTree,
  startSyllabusTree,
  syllabusKeys,
  useSyllabi,
  useSyllabusPreview,
  useSyllabusRuns,
  type PreviewItem,
  type SyllabusPlan,
  type SyllabusRun,
  type SyllabusRunInput,
} from './syllabusApi';

function message(error: unknown) {
  return error instanceof ApiError ? error.message : 'Please try again.';
}

const usd = (n: number) => `$${n.toFixed(n < 0.01 && n > 0 ? 4 : 2)}`;

const RUN_STATUS: Record<SyllabusRun['status'], { label: string; tone: 'neutral' | 'primary' | 'free' | 'warning' }> = {
  QUEUED: { label: 'Waiting', tone: 'neutral' },
  RUNNING: { label: 'Reading the syllabus…', tone: 'primary' },
  SUCCEEDED: { label: 'Ready to check', tone: 'free' },
  FAILED_VALIDATION: { label: 'Failed its checks', tone: 'warning' },
  FAILED: { label: 'Failed', tone: 'warning' },
  CANCELLED: { label: 'Cancelled', tone: 'neutral' },
};

/**
 * Admin → Learning → category: chapters and subtopics from the category's approved syllabus. The AI reads the pages
 * with the syllabus prompt (editable in Prompts); the outline is checked against the pages and shown beside the tree,
 * and nothing is added until the admin ticks items and adds them. Items made by hand are matched, not duplicated.
 */
export function SyllabusCard({ categoryId, levels }: { categoryId: string; levels: Level[] }) {
  const syllabi = useSyllabi(categoryId);
  const runs = useSyllabusRuns(categoryId);
  const tree = useAdminLessonTree(categoryId, true);
  const chapterDepth = levels.find((l) => l.holdsDisplaySettings)?.depth ?? levels.length - 1;
  const parentLevel = levels.find((l) => l.depth === chapterDepth - 1);
  const hasSubtopicLevel = levels.some((l) => l.depth === chapterDepth + 1);
  const latest = runs.data?.[0];

  return (
    <Card className="flex flex-col gap-4 p-5">
      <div>
        <h2 className="flex items-center gap-2 text-lg font-bold">
          <Sparkles aria-hidden="true" className="size-5 text-primary" /> Chapters and subtopics from the syllabus
        </h2>
        <p className="text-muted">
          The AI reads your syllabus and lists its chapters, subtopics and learning outcomes. You check the list, then add it to
          the tree as drafts. The outcomes are what the AI writes each section from.
        </p>
      </div>
      {!hasSubtopicLevel ? (
        <Alert tone="warning" title="The tree needs a level below the chapters">
          <p>Subtopics go one level below the chapters. Add that level above first.</p>
        </Alert>
      ) : syllabi.isPending ? (
        <Skeleton className="h-24" />
      ) : syllabi.isError ? (
        <ErrorState title="We couldn’t load the syllabi" onRetry={() => void syllabi.refetch()} />
      ) : syllabi.data.length === 0 ? (
        <EmptyState
          icon={BookOpenCheck}
          title="No approved syllabus yet"
          action={
            <Link className={buttonClasses('secondary', 'sm')} to="/admin/library">
              Open the Material Library
            </Link>
          }
        >
          <p>
            Upload the syllabus PDF to the Material Library as type “Syllabus”, in a curriculum of this category, and approve it
            once it has been read.
          </p>
        </EmptyState>
      ) : (
        <>
          <RunForm
            categoryId={categoryId}
            syllabi={syllabi.data}
            parentLevel={parentLevel}
            parents={tree.data?.nodes.filter((n) => n.depth === chapterDepth - 1) ?? []}
          />
          {latest && <LatestRun categoryId={categoryId} run={latest} />}
        </>
      )}
    </Card>
  );
}

function RunForm({
  categoryId,
  syllabi,
  parentLevel,
  parents,
}: {
  categoryId: string;
  syllabi: { materialId: string; title: string; pages: number }[];
  parentLevel: Level | undefined;
  parents: { id: string; title: string }[];
}) {
  const queryClient = useQueryClient();
  const [materialId, setMaterialId] = useState(syllabi[0]?.materialId ?? '');
  const [parentId, setParentId] = useState('');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [instructions, setInstructions] = useState('');
  const [plan, setPlan] = useState<SyllabusPlan | null>(null);
  const chosen = syllabi.find((s) => s.materialId === materialId);

  // with only one place to go, it is chosen
  const parent = parentId || (parents.length === 1 ? (parents[0]?.id ?? '') : '');

  const input = (): SyllabusRunInput => ({
    categoryId,
    parentNodeId: parentLevel ? parent || null : null,
    materialId,
    pageFrom: from ? Number(from) : null,
    pageTo: to ? Number(to) : null,
    instructions: instructions.trim() || null,
  });
  const check = useMutation({ mutationFn: () => planSyllabusTree(input()), onSuccess: setPlan });
  const start = useMutation({
    mutationFn: () => startSyllabusTree(input()),
    onSuccess: () => {
      setPlan(null);
      void queryClient.invalidateQueries({ queryKey: syllabusKeys.runs(categoryId) });
    },
  });
  const changed = () => setPlan(null);
  const ready = materialId !== '' && (!parentLevel || parent !== '');

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (plan && !plan.blockedReason) start.mutate();
    else check.mutate();
  };

  return (
    <form className="flex flex-col gap-3 rounded-md bg-surface-2 p-3" onSubmit={submit}>
      <div className="grid gap-3 sm:grid-cols-2">
        <SelectField
          label="Syllabus"
          value={materialId}
          onChange={(e) => {
            setMaterialId(e.target.value);
            changed();
          }}
        >
          {syllabi.map((s) => (
            <option key={s.materialId} value={s.materialId}>
              {s.title} ({s.pages} pages)
            </option>
          ))}
        </SelectField>
        {parentLevel && (
          <SelectField
            label={`Put the chapters in this ${parentLevel.name.toLowerCase()}`}
            value={parent}
            onChange={(e) => {
              setParentId(e.target.value);
              changed();
            }}
          >
            <option value="">Choose…</option>
            {parents.map((n) => (
              <option key={n.id} value={n.id}>
                {n.title}
              </option>
            ))}
          </SelectField>
        )}
        <TextField
          label="From page"
          type="number"
          min={1}
          max={chosen?.pages}
          value={from}
          help="Optional. Choose the pages of the subject content."
          onChange={(e) => {
            setFrom(e.target.value);
            changed();
          }}
        />
        <TextField
          label="To page"
          type="number"
          min={1}
          max={chosen?.pages}
          value={to}
          onChange={(e) => {
            setTo(e.target.value);
            changed();
          }}
        />
      </div>
      <TextAreaField
        label="Instructions (optional)"
        rows={2}
        maxLength={2000}
        value={instructions}
        help="For example: “AS Level chapters 1–11 only.”"
        onChange={(e) => {
          setInstructions(e.target.value);
          changed();
        }}
      />
      {parentLevel && parents.length === 0 && (
        <p className="text-[13px] text-muted">Add a {parentLevel.name.toLowerCase()} to the tree first.</p>
      )}
      {plan && (
        <Alert
          tone={plan.blockedReason ? 'warning' : 'info'}
          title={plan.blockedReason ? 'It can’t run yet' : 'Ready to read the syllabus'}
        >
          <p>
            Pages {plan.pageFrom}–{plan.pageTo} ({plan.syllabusChars.toLocaleString()} characters) with “{plan.promptName}” v
            {plan.promptVersion}
            {plan.model ? `, on ${plan.model}` : ''}. About {plan.tokensIn.toLocaleString()} tokens in, up to{' '}
            {plan.tokensOut.toLocaleString()} out: {plan.free ? 'free' : `about ${usd(plan.costUsd)}`}.
          </p>
          {plan.blockedReason && <p className="mt-1 font-semibold">{plan.blockedReason}</p>}
        </Alert>
      )}
      {check.isError && (
        <Alert tone="error" title="It can’t run">
          <p>{message(check.error)}</p>
        </Alert>
      )}
      {start.isError && (
        <Alert tone="error" title="It didn’t start">
          <p>{message(start.error)}</p>
        </Alert>
      )}
      <div className="flex flex-wrap gap-2">
        {plan && !plan.blockedReason ? (
          <Button type="submit" loading={start.isPending}>
            <Sparkles aria-hidden="true" className="size-4" /> Read the syllabus
          </Button>
        ) : (
          <Button type="submit" variant="secondary" disabled={!ready} loading={check.isPending}>
            Check what it will cost
          </Button>
        )}
        <Link className={buttonClasses('ghost', 'md')} to={`/admin/learning/${categoryId}/prompts?section=syllabus-tree`}>
          Edit the syllabus prompt
        </Link>
      </div>
    </form>
  );
}

function LatestRun({ categoryId, run }: { categoryId: string; run: SyllabusRun }) {
  const queryClient = useQueryClient();
  const cancel = useMutation({
    mutationFn: () => cancelSyllabusRun(run.id),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: syllabusKeys.runs(categoryId) }),
  });
  const status = RUN_STATUS[run.status];
  const problems = run.validation.filter((v) => v.level === 'ERROR' || v.level === 'WARNING');
  return (
    <section aria-label="Latest syllabus run" className="flex flex-col gap-3">
      <div className="flex flex-wrap items-center gap-2">
        <h3 className="font-bold">{run.materialTitle}</h3>
        <Badge tone={status.tone}>{status.label}</Badge>
        {run.appliedAt && <Badge tone="free">Added to the tree</Badge>}
        {run.finishedAt && run.costUsd > 0 && <span className="text-[13px] text-muted">{usd(run.costUsd)}</span>}
        {(run.status === 'QUEUED' || run.status === 'RUNNING') && (
          <Button size="sm" variant="ghost" loading={cancel.isPending} onClick={() => cancel.mutate()}>
            Cancel
          </Button>
        )}
      </div>
      {run.error && (
        <Alert tone="error" title="The AI call failed">
          <p>{run.error}</p>
        </Alert>
      )}
      {problems.length > 0 && (
        <Alert tone={run.status === 'SUCCEEDED' ? 'warning' : 'error'} title="What the checks found">
          <ul className="list-disc pl-5">
            {problems.slice(0, 8).map((p, i) => (
              <li key={i}>{p.message}</li>
            ))}
          </ul>
        </Alert>
      )}
      {run.status === 'SUCCEEDED' && <OutlinePreview runId={run.id} />}
    </section>
  );
}

const MATCH_LABEL = {
  EXISTS: { label: 'In the tree', tone: 'neutral' },
  MATCH: { label: 'Matches yours', tone: 'primary' },
  NEW: { label: 'New', tone: 'free' },
} as const;

function OutlinePreview({ runId }: { runId: string }) {
  const queryClient = useQueryClient();
  const preview = useSyllabusPreview(runId);
  const [ticked, setTicked] = useState<Set<string> | null>(null);
  const [keepTitles, setKeepTitles] = useState(true);
  const [open, setOpen] = useState<Set<string>>(new Set());
  const items = useMemo(() => preview.data?.items ?? [], [preview.data]);
  // anything not found word for word in the syllabus starts unticked
  const selected = ticked ?? new Set(items.filter((i) => i.found).map((i) => i.number));
  const apply = useMutation({
    mutationFn: () => applySyllabusTree(runId, [...selected], keepTitles),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: learningAdminKeys.all });
      void queryClient.invalidateQueries({ queryKey: syllabusKeys.all });
    },
  });

  if (preview.isPending) return <Skeleton className="h-40" />;
  if (preview.isError) return <ErrorState title="We couldn’t load the outline" onRetry={() => void preview.refetch()} />;
  const { chapterLevel, subtopicLevel } = preview.data;
  const chapters = items.filter((i) => i.parentNumber === null);
  const toggle = (item: PreviewItem) => {
    const next = new Set(selected);
    const children = items.filter((i) => i.parentNumber === item.number).map((i) => i.number);
    if (next.has(item.number)) {
      next.delete(item.number);
      children.forEach((c) => next.delete(c));
    } else {
      next.add(item.number);
      if (item.parentNumber === null) children.forEach((c) => next.add(c));
    }
    setTicked(next);
  };
  const adding = items.filter((i) => selected.has(i.number) && i.match !== 'EXISTS').length;

  return (
    <div className="flex flex-col gap-3">
      <p className="text-[15px]">
        Tick what to add. {chapterLevel}s and {subtopicLevel.toLowerCase()}s already in the tree, or made by you with the same
        number or title, are matched and keep their place; nothing is moved or deleted.
      </p>
      <ul aria-label="Syllabus outline" className="flex flex-col gap-2">
        {chapters.map((ch) => (
          <li key={ch.number} className="rounded-md border border-border">
            <OutlineRow item={ch} checked={selected.has(ch.number)} onToggle={() => toggle(ch)} />
            <ul className="flex flex-col border-t border-border">
              {items
                .filter((i) => i.parentNumber === ch.number)
                .map((st) => (
                  <li key={st.number} className="border-b border-border pl-6 last:border-b-0">
                    <OutlineRow
                      item={st}
                      checked={selected.has(st.number)}
                      disabled={!selected.has(ch.number) && ch.match === 'NEW'}
                      onToggle={() => toggle(st)}
                      expanded={open.has(st.number)}
                      onExpand={() => {
                        const next = new Set(open);
                        if (next.has(st.number)) next.delete(st.number);
                        else next.add(st.number);
                        setOpen(next);
                      }}
                    />
                    {open.has(st.number) && (
                      <ol className="mb-2 ml-9 list-decimal pr-3 pl-4 text-[14px] text-muted">
                        {st.outcomes.map((o) => (
                          <li key={o.id}>
                            {o.text}
                            {!o.found && <span className="ml-1 font-semibold text-warning">(not found word for word)</span>}
                          </li>
                        ))}
                      </ol>
                    )}
                  </li>
                ))}
            </ul>
          </li>
        ))}
      </ul>
      <CheckboxField
        label="Keep my titles"
        help="Items that are already in the tree keep the titles you gave them."
        checked={keepTitles}
        onChange={(e) => setKeepTitles(e.target.checked)}
      />
      {apply.isError && (
        <Alert tone="error" title="Nothing was added">
          <p>{message(apply.error)}</p>
        </Alert>
      )}
      {apply.data && (
        <Alert tone="success" title="Tree updated">
          <p>
            {apply.data.created} added, {apply.data.linked} of yours matched, {apply.data.retitled} retitled. Learning outcomes
            saved for {apply.data.subtopicsWithOutcomes} {subtopicLevel.toLowerCase()}s. Use <strong>Write with AI</strong> in the
            tree to write their sections.
          </p>
        </Alert>
      )}
      <div>
        <Button disabled={selected.size === 0} loading={apply.isPending} onClick={() => apply.mutate()}>
          {adding > 0 ? `Add ${adding} to the tree` : 'Save the learning outcomes'}
        </Button>
      </div>
    </div>
  );
}

function OutlineRow({
  item,
  checked,
  disabled,
  onToggle,
  expanded,
  onExpand,
}: {
  item: PreviewItem;
  checked: boolean;
  disabled?: boolean;
  onToggle: () => void;
  expanded?: boolean;
  onExpand?: () => void;
}) {
  const m = MATCH_LABEL[item.match];
  const label = `${item.number} ${item.title}`;
  return (
    <div className="flex flex-wrap items-center gap-2 px-3 py-2">
      <input
        type="checkbox"
        aria-label={`Add ${label}`}
        className="size-[18px] flex-none accent-primary"
        checked={checked}
        disabled={disabled}
        onChange={onToggle}
      />
      <span className={item.parentNumber === null ? 'font-semibold' : ''}>{label}</span>
      <Badge tone={m.tone}>{m.label}</Badge>
      {item.match === 'MATCH' && item.nodeTitle && <span className="text-[13px] text-muted">“{item.nodeTitle}”</span>}
      {!item.found && <Badge tone="warning">Not found in the syllabus</Badge>}
      {onExpand && item.outcomes.length > 0 && (
        <Button size="sm" variant="ghost" aria-expanded={expanded} onClick={onExpand}>
          {expanded ? (
            <ChevronDown aria-hidden="true" className="size-4" />
          ) : (
            <ChevronRight aria-hidden="true" className="size-4" />
          )}
          {item.outcomes.length} outcomes
        </Button>
      )}
    </div>
  );
}
