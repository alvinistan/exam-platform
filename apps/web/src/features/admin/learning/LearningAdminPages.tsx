import { useState, type FormEvent, type SetStateAction } from 'react';
import { Link, useParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ArrowDown, ArrowUp, GraduationCap, Plus, Sparkles, Trash2,
  Split,
} from 'lucide-react';
import {
  Alert,
  Badge,
  Breadcrumbs,
  Button,
  buttonClasses,
  Card,
  CheckboxField,
  Dialog,
  EmptyState,
  ErrorState,
  SelectField,
  Skeleton,
  TextAreaField,
  TextField,
  type BadgeTone,
} from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { slugify, useAdminCategories } from '@/features/admin/catalog/api';
import { learningKeys } from '@/features/learning/api';
import {
  SUGGESTED_LEVELS,
  createNode,
  deleteNode,
  learningAdminKeys,
  moveNode,
  saveLearningSettings,
  saveLevels,
  updateNode,
  useAdminLessonTree,
  useLearningLevels,
  useLearningSettings,
  useLearningSettingsList,
  type DisplayMode,
  type LearningSettings,
  type LessonNode,
  type Level,
  type LevelInput,
  type NodeState,
} from './api';
import { PackagesCard } from './PackagesCard';
import { SectionOverridesDialog } from './SectionOverridesDialog';
import { SectionsCard } from './SectionsCard';
import { SyllabusCard } from './SyllabusCard';
import { DivideDialog } from './DivideDialog';
import { WriteSectionsDialog } from './WriteSectionsDialog';

const STATE_LABEL: Record<NodeState, string> = {
  DRAFT: 'Draft',
  PUBLISHED: 'Published',
  HIDDEN: 'Hidden',
  ARCHIVED: 'Archived',
};
const STATE_TONE: Record<NodeState, BadgeTone> = { DRAFT: 'neutral', PUBLISHED: 'free', HIDDEN: 'warning', ARCHIVED: 'neutral' };

function ErrorAlert({ error, title = 'That didn’t work' }: { error: unknown; title?: string }) {
  if (!error) return null;
  return (
    <Alert tone="error" title={title}>
      <p>{error instanceof ApiError ? error.message : 'Please try again.'}</p>
    </Alert>
  );
}

function Loading({ label }: { label: string }) {
  return (
    <div className="flex flex-col gap-2" aria-busy="true">
      <p role="status" className="sr-only">
        {label}
      </p>
      {Array.from({ length: 3 }, (_, i) => (
        <Skeleton key={i} className="h-14 w-full" />
      ))}
    </div>
  );
}

/** Admin → Learning: which categories use the Learning area (ADR-021). */
export function LearningListPage() {
  const categories = useAdminCategories();
  const settings = useLearningSettingsList();
  const byId = new Map((settings.data ?? []).map((s) => [s.categoryId, s]));

  return (
    <div className="flex flex-col gap-5">
      <div>
        <h1 className="text-2xl font-extrabold tracking-tight">Learning</h1>
        <p className="text-muted">
          Lessons students read chapter by chapter, organised per category. Each category chooses its own levels, for example
          Subject → Chapter → Subtopic, or Grade → Unit.
        </p>
      </div>
      {categories.isPending || settings.isPending ? (
        <Loading label="Loading categories…" />
      ) : categories.isError || settings.isError ? (
        <ErrorState
          title="We couldn’t load the categories"
          onRetry={() => {
            void categories.refetch();
            void settings.refetch();
          }}
        />
      ) : categories.data.length === 0 ? (
        <EmptyState icon={GraduationCap} title="No categories yet">
          <p>
            Create a category in <Link to="/admin/categories">Categories</Link> first.
          </p>
        </EmptyState>
      ) : (
        <div className="relative overflow-x-auto rounded-lg border border-border bg-surface">
          <table className="w-full border-collapse text-[14.5px]">
            <caption className="sr-only">Learning by category</caption>
            <thead>
              <tr className="border-b border-border bg-[#fafbfc] text-left text-[12.5px] font-bold tracking-wider text-muted uppercase">
                <th scope="col" className="px-4 py-3">
                  Category
                </th>
                <th scope="col" className="px-4 py-3">
                  Learning
                </th>
                <th scope="col" className="px-4 py-3">
                  Items
                </th>
                <th scope="col" className="px-4 py-3">
                  <span className="sr-only">Actions</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {categories.data.map((c) => {
                const s = byId.get(c.id);
                return (
                  <tr key={c.id} className="border-b border-border last:border-b-0">
                    <td className="px-4 py-3 font-semibold">{c.name}</td>
                    <td className="px-4 py-3">
                      {!s ? (
                        <Badge>Not set up</Badge>
                      ) : s.enabled ? (
                        <Badge tone="free">Shown under Learn</Badge>
                      ) : (
                        <Badge tone="warning">Turned off</Badge>
                      )}
                    </td>
                    <td className="px-4 py-3 text-ink-2">{s ? `${s.publishedNodes} published of ${s.nodes}` : '—'}</td>
                    <td className="px-4 py-3 text-right">
                      <Link
                        to={`/admin/learning/${c.id}`}
                        aria-label={`${s ? 'Open' : 'Set up'} Learning for ${c.name}`}
                        className={buttonClasses(s ? 'secondary' : 'primary', 'sm')}
                      >
                        {s ? 'Open' : 'Set up'}
                      </Link>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}

/** Admin → Learning → a category: settings, levels and the tree. */
export function LearningCategoryPage() {
  const { categoryId = '' } = useParams();
  const categories = useAdminCategories();
  const settings = useLearningSettings(categoryId);
  const configured = settings.data !== undefined && settings.data !== null;
  const levels = useLearningLevels(categoryId, configured);
  const name = categories.data?.find((c) => c.id === categoryId)?.name ?? 'Category';

  return (
    <div className="flex flex-col gap-5">
      <title>{`Learning · ${name} · Edubito`}</title>
      <Breadcrumbs items={[{ label: 'Learning', to: '/admin/learning' }, { label: name }]} />
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-2xl font-extrabold tracking-tight">{name}</h1>
        {settings.data && (
          <div className="flex flex-wrap gap-2">
            <Link className={buttonClasses('primary', 'md')} to={`/admin/learning/${categoryId}/studio`}>
              Content Studio
            </Link>
            <Link className={buttonClasses('secondary', 'md')} to={`/admin/learning/${categoryId}/media`}>
              Media
            </Link>
            <Link className={buttonClasses('secondary', 'md')} to={`/admin/learning/${categoryId}/prompts`}>
              Prompts
            </Link>
          </div>
        )}
      </div>
      {settings.isPending ? (
        <Loading label="Loading Learning settings…" />
      ) : settings.isError ? (
        <ErrorState title="We couldn’t load the settings" onRetry={() => void settings.refetch()} />
      ) : (
        <>
          <SettingsCard categoryId={categoryId} settings={settings.data} />
          {configured &&
            (levels.isPending ? (
              <Loading label="Loading levels…" />
            ) : levels.isError ? (
              <ErrorState title="We couldn’t load the levels" onRetry={() => void levels.refetch()} />
            ) : (
              <>
                <LevelsCard
                  categoryId={categoryId}
                  levels={levels.data.levels}
                  chapterLevel={levels.data.chapterLevel}
                  inUse={levels.data.inUse}
                />
                <SectionsCard categoryId={categoryId} />
                {levels.data.levels.length > 0 && <PackagesCard categoryId={categoryId} levels={levels.data.levels} />}
                {levels.data.levels.length > 0 && <SyllabusCard categoryId={categoryId} levels={levels.data.levels} />}
                {levels.data.levels.length > 0 && <TreeCard categoryId={categoryId} />}
              </>
            ))}
        </>
      )}
    </div>
  );
}

function useRefresh(categoryId: string) {
  const queryClient = useQueryClient();
  return () => {
    void queryClient.invalidateQueries({ queryKey: learningAdminKeys.all });
    void queryClient.invalidateQueries({ queryKey: learningKeys.all });
    void queryClient.invalidateQueries({ queryKey: learningAdminKeys.settings(categoryId) });
  };
}

function SettingsCard({ categoryId, settings }: { categoryId: string; settings: LearningSettings | null }) {
  const refresh = useRefresh(categoryId);
  const [enabled, setEnabled] = useState(settings?.enabled ?? true);
  const [free, setFree] = useState(String(settings?.freeChapterCount ?? 1));
  const [mode, setMode] = useState<DisplayMode>(settings?.defaultDisplayMode ?? 'TABS');
  const [single, setSingle] = useState(settings?.defaultAccordionSingleOpen ?? false);
  const [saved, setSaved] = useState(false);
  const save = useMutation({
    mutationFn: () =>
      saveLearningSettings(categoryId, {
        enabled,
        freeChapterCount: Number(free),
        defaultDisplayMode: mode,
        defaultAccordionSingleOpen: single,
        version: settings?.version ?? null,
      }),
    onSuccess: () => {
      setSaved(true);
      refresh();
    },
  });
  const freeNumber = Number(free);
  const freeError =
    !Number.isInteger(freeNumber) || freeNumber < 0 || freeNumber > 50 ? 'Use a whole number from 0 to 50.' : undefined;
  const [confirming, setConfirming] = useState(false);
  const layoutChanged =
    settings !== null && (mode !== settings.defaultDisplayMode || single !== settings.defaultAccordionSingleOpen);
  const onSubmit = (e: FormEvent) => {
    e.preventDefault();
    setSaved(false);
    if (freeError) return;
    // changing the default layout changes every chapter that follows it: say how many first
    if (layoutChanged && settings.inheritingChapters > 0) setConfirming(true);
    else save.mutate();
  };

  return (
    <Card className="flex flex-col gap-4 p-5">
      <div>
        <h2 className="text-lg font-bold">{settings ? 'Settings' : 'Set up Learning'}</h2>
        {!settings && <p className="text-muted">Learning isn’t set up for this category yet.</p>}
      </div>
      <form onSubmit={onSubmit} className="flex flex-col gap-4" noValidate>
        <CheckboxField
          label="Show this category under Learn"
          help="Students see it once something in its tree is published."
          checked={enabled}
          onChange={(e) => setEnabled(e.target.checked)}
        />
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField
            label="Free chapters per subject"
            help="Signed-in students can read this many chapters of each subject without a plan."
            inputMode="numeric"
            value={free}
            error={freeError}
            onChange={(e) => setFree(e.target.value)}
          />
          <SelectField label="Default page layout" value={mode} onChange={(e) => setMode(e.target.value as DisplayMode)}>
            <option value="SCROLL">Scroll: sections one after another</option>
            <option value="ACCORDION">Accordion: sections open and close</option>
            <option value="TABS">Tabs: one section at a time</option>
          </SelectField>
        </div>
        <CheckboxField
          label="Accordion: one section open at a time"
          help="Each chapter can still choose its own layout."
          checked={single}
          onChange={(e) => setSingle(e.target.checked)}
        />
        <ErrorAlert error={save.error} title="The settings weren’t saved" />
        {saved && <Alert tone="success" title="Settings saved." />}
        {confirming && settings && (
          <Dialog
            open
            onClose={() => setConfirming(false)}
            title="Change the default layout?"
            description={`${settings.inheritingChapters} ${settings.inheritingChapters === 1 ? 'chapter follows' : 'chapters follow'} the default page layout and will change with it. Chapters with their own layout keep it.`}
            footer={
              <>
                <Button variant="secondary" onClick={() => setConfirming(false)}>
                  Cancel
                </Button>
                <Button
                  onClick={() => {
                    setConfirming(false);
                    save.mutate();
                  }}
                >
                  Change the default
                </Button>
              </>
            }
          />
        )}
        <div>
          <Button type="submit" loading={save.isPending}>
            {settings ? 'Save settings' : 'Set up Learning'}
          </Button>
        </div>
      </form>
    </Card>
  );
}

interface LevelRow extends LevelInput {
  /** Keeps React keys stable while rows move. */
  rowId: number;
}

function LevelsCard({
  categoryId,
  levels,
  chapterLevel,
  inUse,
}: {
  categoryId: string;
  levels: Level[];
  chapterLevel: string | null;
  inUse: boolean;
}) {
  const refresh = useRefresh(categoryId);
  const initial = (levels.length > 0 ? levels : SUGGESTED_LEVELS).map((l, i) => ({
    key: l.key,
    name: l.name,
    pluralName: l.pluralName,
    rowId: i,
  }));
  const [rows, setRowState] = useState<LevelRow[]>(initial);
  const [chapter, setChapterState] = useState(chapterLevel ?? (levels.length > 0 ? '' : 'chapter'));
  const [nextId, setNextId] = useState(initial.length);
  const [saved, setSaved] = useState(false);
  // any edit hides the "saved" message until the next save
  const setRows = (next: SetStateAction<LevelRow[]>) => {
    setSaved(false);
    setRowState(next);
  };
  const setChapter = (next: string) => {
    setSaved(false);
    setChapterState(next);
  };
  const save = useMutation({
    mutationFn: () =>
      saveLevels(
        categoryId,
        rows.map(({ key, name, pluralName }) => ({ key, name, pluralName })),
        chapter,
      ),
    onSuccess: () => {
      setSaved(true);
      refresh();
    },
  });
  const set = (i: number, change: Partial<LevelRow>) =>
    setRows((r) => r.map((row, j) => (j === i ? { ...row, ...change } : row)));
  const swap = (i: number, j: number) =>
    setRows((r) => {
      const next = [...r];
      const a = next[i];
      const b = next[j];
      if (a && b) {
        next[i] = b;
        next[j] = a;
      }
      return next;
    });

  return (
    <Card className="flex flex-col gap-4 p-5">
      <div>
        <h2 className="text-lg font-bold">Levels</h2>
        <p className="text-muted">
          The levels of this category’s tree, top first. Learning sections live on the last level. The chapter level is where the
          free rule and the page layout apply.
          {inUse && ' The tree already has items, so only the names can change.'}
        </p>
      </div>
      <fieldset className="flex flex-col gap-3">
        <legend className="sr-only">Levels</legend>
        {rows.map((row, i) => (
          <div
            key={row.rowId}
            className="grid items-end gap-2 rounded-md border border-border p-3 sm:grid-cols-[1fr_1fr_1fr_auto]"
          >
            <TextField
              label={`Level ${i + 1} name`}
              value={row.name}
              onChange={(e) => {
                const name = e.target.value;
                set(i, inUse || levels.length > 0 ? { name } : { name, key: slugify(name).slice(0, 40) });
              }}
            />
            <TextField
              label={`Level ${i + 1} plural`}
              value={row.pluralName}
              onChange={(e) => set(i, { pluralName: e.target.value })}
            />
            <TextField
              label={`Level ${i + 1} key`}
              help="Used in links; lower-case."
              value={row.key}
              disabled={inUse}
              onChange={(e) => set(i, { key: e.target.value })}
            />
            <div className="flex flex-wrap items-center gap-1 pb-1">
              <label className="mr-2 flex items-center gap-1.5 text-sm">
                <input
                  type="radio"
                  name="chapter-level"
                  checked={chapter === row.key}
                  disabled={inUse}
                  onChange={() => setChapter(row.key)}
                  className="accent-primary"
                />
                Chapter level
              </label>
              <Button
                size="sm"
                variant="ghost"
                aria-label={`Move level ${i + 1} up`}
                disabled={inUse || i === 0}
                onClick={() => swap(i, i - 1)}
              >
                <ArrowUp aria-hidden="true" className="size-4" />
              </Button>
              <Button
                size="sm"
                variant="ghost"
                aria-label={`Move level ${i + 1} down`}
                disabled={inUse || i === rows.length - 1}
                onClick={() => swap(i, i + 1)}
              >
                <ArrowDown aria-hidden="true" className="size-4" />
              </Button>
              <Button
                size="sm"
                variant="ghost"
                aria-label={`Remove level ${i + 1}`}
                disabled={inUse || rows.length === 1}
                onClick={() => setRows((r) => r.filter((_, j) => j !== i))}
              >
                <Trash2 aria-hidden="true" className="size-4" />
              </Button>
            </div>
          </div>
        ))}
      </fieldset>
      <ErrorAlert error={save.error} title="The levels weren’t saved" />
      {saved && <Alert tone="success" title="Levels saved." />}
      <div className="flex flex-wrap gap-2">
        <Button
          variant="secondary"
          disabled={inUse || rows.length >= 6}
          onClick={() => {
            setRows((r) => [...r, { key: `level-${r.length + 1}`, name: '', pluralName: '', rowId: nextId }]);
            setNextId((n) => n + 1);
          }}
        >
          <Plus aria-hidden="true" className="size-4" /> Add level
        </Button>
        <Button loading={save.isPending} onClick={() => save.mutate()}>
          Save levels
        </Button>
      </div>
    </Card>
  );
}

type Dialogs =
  | { kind: 'add'; parent: LessonNode | null }
  | { kind: 'edit'; node: LessonNode }
  | { kind: 'divide' }
  | { kind: 'sections'; node: LessonNode }
  | { kind: 'write'; node: LessonNode }
  | null;

/** "Chapter" → "chapter", but "AS Level" stays as it is. */
const inSentence = (name: string) => (/^[A-Z][a-z]/.test(name) ? name.charAt(0).toLowerCase() + name.slice(1) : name);

function TreeCard({ categoryId }: { categoryId: string }) {
  const refresh = useRefresh(categoryId);
  const tree = useAdminLessonTree(categoryId, true);
  const [dialog, setDialog] = useState<Dialogs>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const move = useMutation({
    mutationFn: ({ node, position }: { node: LessonNode; position: number }) => moveNode(node.id, node.parentId, position),
    onSuccess: refresh,
  });
  const remove = useMutation({
    mutationFn: (node: LessonNode) => deleteNode(node.id),
    onSuccess: (_, node) => {
      setNotice(`“${node.title}” deleted.`);
      refresh();
    },
  });

  if (tree.isPending) return <Loading label="Loading the tree…" />;
  if (tree.isError) return <ErrorState title="We couldn’t load the tree" onRetry={() => void tree.refetch()} />;
  const { levels, nodes } = tree.data;
  const top = levels[0];
  const chapterDepth = levels.find((l) => l.holdsDisplaySettings)?.depth ?? 0;
  const subjects = nodes.filter((n) => n.depth === chapterDepth - 1).sort((a, b) => a.position - b.position);
  const canDivide = subjects.length > 0 && levels.length < 6 && !levels.some((l) => l.dividesParent);
  const levelName = (depth: number) => levels.find((l) => l.depth === depth)?.name ?? '';

  const renderChildren = (parentId: string | null) => {
    const children = nodes.filter((n) => n.parentId === parentId).sort((a, b) => a.position - b.position);
    if (children.length === 0) return null;
    return (
      <ul className={parentId === null ? 'flex flex-col gap-2' : 'mt-2 ml-4 flex flex-col gap-2 border-l border-border pl-3'}>
        {children.map((n, i) => {
          const child = levels.find((l) => l.depth === n.depth + 1);
          return (
            <li key={n.id}>
              <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border bg-surface px-3 py-2">
                <div className="flex min-w-0 flex-wrap items-center gap-2">
                  <span className="text-xs font-bold tracking-wider text-muted uppercase">{levelName(n.depth)}</span>
                  <span className="font-semibold">{n.title}</span>
                  {n.externalId && <span className="text-[13px] text-muted">{n.externalId}</span>}
                  <Badge tone={STATE_TONE[n.state]}>{STATE_LABEL[n.state]}</Badge>
                  {n.freeOverride === true && <Badge tone="free">Always free</Badge>}
                  {n.freeOverride === false && <Badge tone="premium">Needs a plan</Badge>}
                </div>
                <div className="flex flex-wrap gap-1">
                  {levels.find((l) => l.depth === n.depth)?.holdsDisplaySettings && (
                    <Link
                      className={buttonClasses('ghost', 'sm')}
                      aria-label={`Page layout of ${n.title}`}
                      to={`/admin/learning/${categoryId}/chapters/${n.id}/display`}
                    >
                      Layout
                    </Link>
                  )}
                  {!child && (
                    <Link
                      className={buttonClasses('secondary', 'sm')}
                      aria-label={`Topics of ${n.title}`}
                      to={`/admin/learning/${categoryId}/items/${n.id}`}
                    >
                      Topics
                    </Link>
                  )}
                  <Button
                    size="sm"
                    variant="ghost"
                    aria-label={`Write with AI: ${n.title}`}
                    onClick={() => setDialog({ kind: 'write', node: n })}
                  >
                    <Sparkles aria-hidden="true" className="size-4" /> Write with AI
                  </Button>
                  <Button
                    size="sm"
                    variant="ghost"
                    aria-label={`Sections in ${n.title}`}
                    onClick={() => setDialog({ kind: 'sections', node: n })}
                  >
                    Sections
                  </Button>
                  {child && (
                    <Button
                      size="sm"
                      variant="secondary"
                      aria-label={`Add ${child.name.toLowerCase()} to ${n.title}`}
                      onClick={() => setDialog({ kind: 'add', parent: n })}
                    >
                      <Plus aria-hidden="true" className="size-4" /> {child.name}
                    </Button>
                  )}
                  <Button
                    size="sm"
                    variant="ghost"
                    aria-label={`Edit ${n.title}`}
                    onClick={() => setDialog({ kind: 'edit', node: n })}
                  >
                    Edit
                  </Button>
                  <Button
                    size="sm"
                    variant="ghost"
                    aria-label={`Move ${n.title} up`}
                    disabled={i === 0 || move.isPending}
                    onClick={() => move.mutate({ node: n, position: i - 1 })}
                  >
                    <ArrowUp aria-hidden="true" className="size-4" />
                  </Button>
                  <Button
                    size="sm"
                    variant="ghost"
                    aria-label={`Move ${n.title} down`}
                    disabled={i === children.length - 1 || move.isPending}
                    onClick={() => move.mutate({ node: n, position: i + 1 })}
                  >
                    <ArrowDown aria-hidden="true" className="size-4" />
                  </Button>
                  <Button
                    size="sm"
                    variant="ghost"
                    aria-label={`Delete ${n.title}`}
                    loading={remove.isPending && remove.variables?.id === n.id}
                    onClick={() => {
                      setNotice(null);
                      remove.mutate(n);
                    }}
                  >
                    <Trash2 aria-hidden="true" className="size-4" />
                  </Button>
                </div>
              </div>
              {renderChildren(n.id)}
            </li>
          );
        })}
      </ul>
    );
  };

  return (
    <Card className="flex flex-col gap-4 p-5">
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h2 className="text-lg font-bold">Tree</h2>
          <p className="text-muted">Students see an item when it and everything above it are published.</p>
        </div>
        <div className="flex flex-wrap gap-2">
        {canDivide && (
          <Button variant="secondary" onClick={() => setDialog({ kind: 'divide' })}>
            <Split aria-hidden="true" className="size-4" /> Split into AS and A Level
          </Button>
        )}
        {top && (
          <Button onClick={() => setDialog({ kind: 'add', parent: null })}>
            <Plus aria-hidden="true" className="size-4" /> Add {inSentence(top.name)}
          </Button>
        )}
        </div>
      </div>
      {notice && <Alert tone="success" title={notice} />}
      <ErrorAlert error={move.error} />
      <ErrorAlert error={remove.error} title="It wasn’t deleted" />
      {nodes.length === 0 ? (
        <EmptyState icon={GraduationCap} title="The tree is empty">
          <p>Add a {top?.name.toLowerCase()} to start.</p>
        </EmptyState>
      ) : (
        renderChildren(null)
      )}
      {dialog?.kind === 'divide' && (
        <DivideDialog
          categoryId={categoryId}
          subjects={subjects}
          chapters={nodes.filter((n) => n.depth === chapterDepth)}
          onClose={() => setDialog(null)}
          onSaved={() => {
            setDialog(null);
            setNotice('The subject is split. Links, lessons and students’ progress are unchanged.');
            refresh();
          }}
        />
      )}
      {dialog?.kind === 'add' && (
        <AddDialog
          categoryId={categoryId}
          parent={dialog.parent}
          levelName={levelName(dialog.parent ? dialog.parent.depth + 1 : 0)}
          onClose={() => setDialog(null)}
          onSaved={(n) => {
            setDialog(null);
            setNotice(`“${n.title}” added as a draft.`);
            refresh();
          }}
        />
      )}
      {dialog?.kind === 'write' && (
        <WriteSectionsDialog
          categoryId={categoryId}
          nodeId={dialog.node.id}
          title={dialog.node.title}
          onClose={() => {
            setDialog(null);
            refresh();
          }}
        />
      )}
      {dialog?.kind === 'sections' && (
        <SectionOverridesDialog
          nodeId={dialog.node.id}
          title={dialog.node.title}
          onClose={() => setDialog(null)}
          onSaved={() => {
            setNotice(`Sections in “${dialog.node.title}” saved.`);
            setDialog(null);
          }}
        />
      )}
      {dialog?.kind === 'edit' && (
        <EditDialog
          node={dialog.node}
          levels={levels}
          parents={nodes.filter((p) => p.depth === dialog.node.depth - 1)}
          onClose={() => setDialog(null)}
          onSaved={(n) => {
            setDialog(null);
            setNotice(`“${n.title}” saved.`);
            refresh();
          }}
        />
      )}
    </Card>
  );
}

function AddDialog({
  categoryId,
  parent,
  levelName,
  onClose,
  onSaved,
}: {
  categoryId: string;
  parent: LessonNode | null;
  levelName: string;
  onClose: () => void;
  onSaved: (n: LessonNode) => void;
}) {
  const [title, setTitle] = useState('');
  const create = useMutation({ mutationFn: () => createNode(categoryId, parent?.id ?? null, title.trim()), onSuccess: onSaved });
  const error = title.trim() === '' ? 'Enter a title.' : undefined;
  const [tried, setTried] = useState(false);
  return (
    <Dialog
      open
      onClose={onClose}
      title={`Add a ${levelName.toLowerCase()}`}
      description={parent ? `Inside “${parent.title}”.` : undefined}
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button
            loading={create.isPending}
            onClick={() => {
              setTried(true);
              if (!error) create.mutate();
            }}
          >
            Add
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        <TextField
          label="Title"
          value={title}
          maxLength={200}
          error={tried ? error : undefined}
          onChange={(e) => setTitle(e.target.value)}
        />
        <ErrorAlert error={create.error} title="It wasn’t added" />
      </div>
    </Dialog>
  );
}

function EditDialog({
  node,
  levels,
  parents,
  onClose,
  onSaved,
}: {
  node: LessonNode;
  levels: Level[];
  parents: LessonNode[];
  onClose: () => void;
  onSaved: (n: LessonNode) => void;
}) {
  const level = levels.find((l) => l.depth === node.depth);
  const [title, setTitle] = useState(node.title);
  const [slug, setSlug] = useState(node.slug);
  const [description, setDescription] = useState(node.description ?? '');
  const [externalId, setExternalId] = useState(node.externalId ?? '');
  const [state, setState] = useState<NodeState>(node.state);
  const [free, setFree] = useState(node.freeOverride === null ? '' : String(node.freeOverride));
  const [parentId, setParentId] = useState(node.parentId ?? '');
  const save = useMutation({
    mutationFn: async () => {
      const saved = await updateNode(node.id, {
        version: node.version,
        title: title.trim(),
        slug: slug.trim() || null,
        description: description.trim() || null,
        externalId: externalId.trim() || null,
        state,
        freeOverride: free === '' ? null : free === 'true',
      });
      // a new parent on the same level: it goes last there
      return node.parentId !== null && parentId !== node.parentId ? moveNode(node.id, parentId, 100_000) : saved;
    },
    onSuccess: onSaved,
  });
  return (
    <Dialog
      open
      onClose={onClose}
      title={`Edit ${level?.name.toLowerCase() ?? 'item'}`}
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button loading={save.isPending} disabled={title.trim() === ''} onClick={() => save.mutate()}>
            Save
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        <TextField label="Title" value={title} maxLength={200} onChange={(e) => setTitle(e.target.value)} />
        <TextField
          label="Web name"
          help="Lower-case letters, digits and hyphens."
          value={slug}
          maxLength={80}
          onChange={(e) => setSlug(e.target.value)}
        />
        <TextAreaField
          label="Description"
          value={description}
          maxLength={2000}
          rows={3}
          onChange={(e) => setDescription(e.target.value)}
        />
        <TextField
          label="Canonical id"
          help="Optional, from a knowledge package, for example C01 or C01-S02."
          value={externalId}
          maxLength={60}
          onChange={(e) => setExternalId(e.target.value)}
        />
        <SelectField label="State" value={state} onChange={(e) => setState(e.target.value as NodeState)}>
          {(Object.keys(STATE_LABEL) as NodeState[]).map((s) => (
            <option key={s} value={s}>
              {STATE_LABEL[s]}
            </option>
          ))}
        </SelectField>
        {node.parentId !== null && parents.length > 1 && (
          <SelectField
            label={`In ${levels.find((l) => l.depth === node.depth - 1)?.name.toLowerCase() ?? 'parent'}`}
            value={parentId}
            onChange={(e) => setParentId(e.target.value)}
          >
            {parents.map((p) => (
              <option key={p.id} value={p.id}>
                {p.title}
              </option>
            ))}
          </SelectField>
        )}
        {level?.holdsDisplaySettings && (
          <SelectField label="Free or paid" value={free} onChange={(e) => setFree(e.target.value)}>
            <option value="">Follow the category’s free chapters</option>
            <option value="true">Always free</option>
            <option value="false">Always needs a plan</option>
          </SelectField>
        )}
        <ErrorAlert error={save.error} title="It wasn’t saved" />
      </div>
    </Dialog>
  );
}
