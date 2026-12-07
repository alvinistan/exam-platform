import { useEffect, useState } from 'react';
import { Link, useBlocker, useParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Alert, Breadcrumbs, Button, buttonClasses, Card, Dialog, ErrorState, SelectField, Skeleton } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { cn } from '@/lib/cn';
import { useAdminCategories } from '@/features/admin/catalog/api';
import {
  learningAdminKeys,
  resetDisplay,
  saveDisplay,
  useAdminLessonTree,
  useChapterDisplay,
  type ChapterDisplay,
  type DisplayMode,
} from './api';
import { OverridesForm } from './SectionOverridesDialog';
import { useItemSections } from './sectionsApi';

type ModeChoice = 'DEFAULT' | DisplayMode;
type OpenChoice = 'DEFAULT' | 'SEVERAL' | 'ONE';

function message(error: unknown) {
  return error instanceof ApiError ? error.message : 'Please try again.';
}

const MODE_NAMES: Record<DisplayMode, string> = { SCROLL: 'Scroll', ACCORDION: 'Accordion', TABS: 'Tabs' };

/**
 * Admin → Learning → a chapter's Learning Display Settings (DESIGN §3.4, §7): Scroll, Accordion or Tabs, how many sections
 * may be open, the section open at first, and the chapter's section order and visibility. Presentation only.
 */
export function DisplayPage() {
  const { categoryId = '', nodeId = '' } = useParams();
  const display = useChapterDisplay(nodeId);
  const categories = useAdminCategories();
  const tree = useAdminLessonTree(categoryId, true);
  const categoryName = categories.data?.find((c) => c.id === categoryId)?.name ?? 'Category';
  const title = display.data?.title ?? tree.data?.nodes.find((n) => n.id === nodeId)?.title ?? 'Chapter';
  const deepest = tree.data?.levels.at(-1);
  const firstPage = tree.data?.nodes
    .filter((n) => n.parentId === nodeId && n.depth === deepest?.depth)
    .sort((a, b) => a.position - b.position)[0];

  return (
    <div className="flex flex-col gap-5">
      <title>{`Display settings · ${title} · Leenex Labs`}</title>
      <Breadcrumbs
        items={[
          { label: 'Learning', to: '/admin/learning' },
          { label: categoryName, to: `/admin/learning/${categoryId}` },
          { label: title },
        ]}
      />
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h1 className="text-2xl font-extrabold tracking-tight">Learning display settings</h1>
          <p className="text-muted">
            How the pages of “{title}” are laid out for students. This changes presentation only; no lesson content changes.
          </p>
        </div>
        {firstPage && (
          <Link className={buttonClasses('secondary', 'md')} to={`/admin/learning/${categoryId}/items/${firstPage.id}/preview`}>
            Preview as a student
          </Link>
        )}
      </div>
      {display.isPending ? (
        <Skeleton className="h-64 w-full" />
      ) : display.isError ? (
        <ErrorState title="We couldn’t load the settings" onRetry={() => void display.refetch()}>
          <p>{message(display.error)}</p>
        </ErrorState>
      ) : (
        <LayoutForm key={display.data.configVersion} data={display.data} />
      )}
      <SectionsInChapter nodeId={nodeId} />
    </div>
  );
}

function LayoutForm({ data }: { data: ChapterDisplay }) {
  const queryClient = useQueryClient();
  const sections = useItemSections(data.nodeId);
  const initialMode: ModeChoice = data.stored?.mode ?? 'DEFAULT';
  const initialOpen: OpenChoice =
    data.stored?.accordionSingleOpen == null ? 'DEFAULT' : data.stored.accordionSingleOpen ? 'ONE' : 'SEVERAL';
  const initialFirst = data.stored?.defaultExpandedSectionId ?? '';
  const [mode, setMode] = useState<ModeChoice>(initialMode);
  const [open, setOpen] = useState<OpenChoice>(initialOpen);
  const [first, setFirst] = useState(initialFirst);
  const [saved, setSaved] = useState<string | null>(null);
  const effectiveMode: DisplayMode = mode === 'DEFAULT' ? data.categoryDefault.mode : mode;
  const dirty = mode !== initialMode || open !== initialOpen || first !== initialFirst;
  const refresh = () => {
    void queryClient.invalidateQueries({ queryKey: learningAdminKeys.all });
  };
  const save = useMutation({
    mutationFn: () =>
      saveDisplay(data.nodeId, {
        mode: mode === 'DEFAULT' ? null : mode,
        accordionSingleOpen: open === 'DEFAULT' ? null : open === 'ONE',
        defaultExpandedSectionId: effectiveMode !== 'SCROLL' && first !== '' ? first : null,
        configVersion: data.configVersion,
      }),
    onSuccess: (d) => {
      setSaved(`Saved: version ${d.configVersion}.`);
      refresh();
    },
  });
  const reset = useMutation({
    mutationFn: () => resetDisplay(data.nodeId),
    onSuccess: () => {
      setSaved('This chapter now follows the category’s default layout.');
      refresh();
    },
  });
  const blocker = useBlocker(dirty && !save.isPending);
  useEffect(() => {
    if (!dirty) return;
    const warn = (e: BeforeUnloadEvent) => e.preventDefault();
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [dirty]);
  const defaultName = MODE_NAMES[data.categoryDefault.mode];
  const shown = sections.data?.sections.filter((s) => s.effective.enabled && s.studentVisible) ?? [];

  return (
    <Card className="flex flex-col gap-5 p-5">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h2 className="text-lg font-bold">Page layout</h2>
        <span className="text-[13px] text-muted">
          {data.configVersion === 0 ? 'Never changed: follows the category' : `Version ${data.configVersion}`}
        </span>
      </div>
      <fieldset className="flex flex-col gap-2">
        <legend className="mb-2 text-sm font-semibold">Layout</legend>
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <ModeCard
            value="DEFAULT"
            current={mode}
            onChange={setMode}
            title="Category default"
            text={`Follows the category, now ${defaultName}.`}
            preview={data.categoryDefault.mode}
          />
          <ModeCard
            value="SCROLL"
            current={mode}
            onChange={setMode}
            title="Scroll"
            text="Sections one after another."
            preview="SCROLL"
          />
          <ModeCard
            value="ACCORDION"
            current={mode}
            onChange={setMode}
            title="Accordion"
            text="Sections open and close."
            preview="ACCORDION"
          />
          <ModeCard
            value="TABS"
            current={mode}
            onChange={setMode}
            title="Tabs"
            text="One section at a time, chosen from tabs."
            preview="TABS"
          />
        </div>
      </fieldset>
      {effectiveMode === 'TABS' && (
        <div className="grid gap-4 sm:grid-cols-2">
          <SelectField label="Tab open when the page loads" value={first} onChange={(e) => setFirst(e.target.value)}>
            <option value="">The first section</option>
            {shown.map((s) => (
              <option key={s.sectionId} value={s.sectionId}>
                {s.effective.name}
              </option>
            ))}
          </SelectField>
        </div>
      )}
      {effectiveMode === 'ACCORDION' && (
        <div className="grid gap-4 sm:grid-cols-2">
          <SelectField label="Sections open at a time" value={open} onChange={(e) => setOpen(e.target.value as OpenChoice)}>
            <option value="DEFAULT">
              Category default ({data.categoryDefault.accordionSingleOpen ? 'one at a time' : 'several'})
            </option>
            <option value="SEVERAL">Several at once</option>
            <option value="ONE">One at a time</option>
          </SelectField>
          <SelectField label="Open when the page loads" value={first} onChange={(e) => setFirst(e.target.value)}>
            <option value="">The first section</option>
            {shown.map((s) => (
              <option key={s.sectionId} value={s.sectionId}>
                {s.effective.name}
              </option>
            ))}
          </SelectField>
        </div>
      )}
      {saved && !dirty && <Alert tone="success" title={saved} />}
      {save.isError && (
        <Alert tone="error" title="The layout wasn’t saved">
          <p>{message(save.error)}</p>
        </Alert>
      )}
      {reset.isError && (
        <Alert tone="error" title="It wasn’t reset">
          <p>{message(reset.error)}</p>
        </Alert>
      )}
      <div className="flex flex-wrap gap-2">
        <Button loading={save.isPending} disabled={!dirty} onClick={() => save.mutate()}>
          Save layout
        </Button>
        <Button variant="secondary" loading={reset.isPending} disabled={data.stored === null} onClick={() => reset.mutate()}>
          Reset to the category default
        </Button>
        {dirty && <span className="self-center text-[13px] text-warning-ink">Unsaved changes</span>}
      </div>
      {blocker.state === 'blocked' && (
        <Dialog
          open
          onClose={() => blocker.reset()}
          title="Leave without saving?"
          description="Your layout changes for this chapter will be lost."
          footer={
            <>
              <Button variant="secondary" onClick={() => blocker.reset()}>
                Stay
              </Button>
              <Button onClick={() => blocker.proceed()}>Leave</Button>
            </>
          }
        />
      )}
    </Card>
  );
}

function ModeCard({
  value,
  current,
  onChange,
  title,
  text,
  preview,
}: {
  value: ModeChoice;
  current: ModeChoice;
  onChange: (v: ModeChoice) => void;
  title: string;
  text: string;
  preview: DisplayMode;
}) {
  const checked = value === current;
  return (
    <label
      className={cn(
        'flex cursor-pointer flex-col gap-3 rounded-lg border p-4 has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-primary',
        checked ? 'border-primary bg-primary-soft' : 'border-border bg-surface',
      )}
    >
      <span className="flex items-center gap-2 font-semibold">
        <input
          type="radio"
          name="layout"
          value={value}
          checked={checked}
          aria-labelledby={`layout-${value}`}
          aria-describedby={`layout-${value}-text`}
          onChange={() => onChange(value)}
        />
        <span id={`layout-${value}`}>{title}</span>
      </span>
      <span aria-hidden="true" className="flex flex-col gap-1.5 rounded-md border border-border bg-surface p-2">
        {preview === 'TABS' ? (
          <>
            <span className="flex gap-1">
              <span className="h-2 w-1/4 rounded-sm bg-primary/60" />
              <span className="h-2 w-1/4 rounded-sm bg-border" />
              <span className="h-2 w-1/4 rounded-sm bg-border" />
            </span>
            <span className="h-1.5 w-1/2 rounded bg-ink-2/60" />
            <span className="h-1 w-full rounded bg-border" />
            <span className="h-1 w-4/5 rounded bg-border" />
          </>
        ) : preview === 'SCROLL' ? (
          [0, 1, 2].map((i) => (
            <span key={i} className="flex flex-col gap-1">
              <span className="h-1.5 w-1/2 rounded bg-ink-2/60" />
              <span className="h-1 w-full rounded bg-border" />
              <span className="h-1 w-4/5 rounded bg-border" />
            </span>
          ))
        ) : (
          [0, 1, 2].map((i) => (
            <span key={i} className="flex flex-col gap-1 rounded border border-border p-1">
              <span className="flex justify-between">
                <span className="h-1.5 w-1/2 rounded bg-ink-2/60" />
                <span className="h-1.5 w-1.5 rounded-full bg-border" />
              </span>
              {i === 0 && <span className="h-1 w-4/5 rounded bg-border" />}
            </span>
          ))
        )}
      </span>
      <span id={`layout-${value}-text`} className="text-[13px] text-muted">
        {text}
      </span>
    </label>
  );
}

function SectionsInChapter({ nodeId }: { nodeId: string }) {
  const item = useItemSections(nodeId);
  const [saved, setSaved] = useState(false);
  // "Cancel" puts the form back as loaded
  const [round, setRound] = useState(0);
  return (
    <Card className="flex flex-col gap-3 p-5">
      <div>
        <h2 className="text-lg font-bold">Sections in this chapter</h2>
        <p className="text-muted">Order, names and visibility for every subtopic in the chapter.</p>
      </div>
      {saved && <Alert tone="success" title="Sections saved." />}
      {item.isPending ? (
        <Skeleton className="h-40 w-full" />
      ) : item.isError ? (
        <ErrorState title="We couldn’t load the sections" onRetry={() => void item.refetch()} />
      ) : (
        <OverridesForm
          key={`${round}:${JSON.stringify(item.data.sections.map((s) => [s.sectionId, s.own]))}`}
          item={item.data}
          onClose={() => {
            setSaved(false);
            setRound(round + 1);
          }}
          onSaved={() => setSaved(true)}
        />
      )}
    </Card>
  );
}
