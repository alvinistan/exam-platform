import { useCallback, useState, type ReactNode } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { AlertTriangle, CheckCircle2, ChevronDown, ChevronRight, CircleDashed, Loader2, WifiOff } from 'lucide-react';
import type { Editor, JSONContent } from '@tiptap/react';
import { Alert, Badge, Button, Card, Dialog, EmptyState, ErrorState, Skeleton } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { cn } from '@/lib/cn';
import { useAdminCategories } from '@/features/admin/catalog/api';
import { useAdminLessonTree, type LessonNode } from '../api';
import { usePackages, useSubtopicUnits } from '../packagesApi';
import { useItemTopics } from '../sectionsApi';
import { GenerateCard } from './GenerateCard';
import { LessonEditor, LessonReadOnly } from './LessonEditor';
import {
  createDraft,
  discardDraft,
  STATUS_NAMES,
  studioKeys,
  useDocumentVersion,
  useTopicDocument,
  useTopicStates,
  type Check,
  type DocumentVersion,
  type Media,
  type TopicDocument,
  type TopicState,
} from './studioApi';
import { useAutosave, type SaveState } from './useAutosave';

function message(error: unknown) {
  return error instanceof ApiError ? error.message : 'Please try again.';
}

function time(iso: string | null) {
  return iso ? new Date(iso).toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' }) : '';
}

function date(iso: string) {
  return new Date(iso).toLocaleString(undefined, { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' });
}

/**
 * Admin → Learning → category → Content Studio (DESIGN §7): the tree on the left, the lesson editor in the middle,
 * and the draft's checks, versions, history and knowledge on the right. Drafts save themselves; review and publishing
 * arrive in Phase 9.
 */
export function ContentStudioPage() {
  const { categoryId = '' } = useParams();
  const [params, setParams] = useSearchParams();
  const nodeId = params.get('node');
  const topicId = params.get('topic');
  const categories = useAdminCategories();
  const categoryName = categories.data?.find((c) => c.id === categoryId)?.name ?? 'Category';
  const select = (node: string | null, topic: string | null) => {
    const next = new URLSearchParams();
    if (node) next.set('node', node);
    if (topic) next.set('topic', topic);
    setParams(next);
  };

  return (
    <div className="flex flex-col gap-4">
      <title>{`Content Studio · ${categoryName} · Leenex Labs`}</title>
      <nav aria-label="Breadcrumb" className="text-sm text-muted">
        <Link to="/admin/learning">Learning</Link> <span aria-hidden="true">/</span>{' '}
        <Link to={`/admin/learning/${categoryId}`}>{categoryName}</Link> <span aria-hidden="true">/</span> Content Studio
      </nav>
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h1 className="text-2xl font-extrabold tracking-tight">Content Studio</h1>
        <Link to={`/admin/learning/${categoryId}/media`} className="text-sm font-semibold">
          Media library
        </Link>
      </div>
      <div className="grid gap-4 lg:grid-cols-[260px_minmax(0,1fr)_300px]">
        <Panel title="Lessons">
          <TreePanel categoryId={categoryId} nodeId={nodeId} topicId={topicId} onSelect={select} />
        </Panel>
        {topicId ? (
          <TopicPane key={topicId} categoryId={categoryId} topicId={topicId} />
        ) : (
          <div className="min-w-0 lg:col-span-2">
            <EmptyState title="Choose a topic">
              <p>Pick a subtopic on the left, then one of its topics to write its lesson.</p>
            </EmptyState>
          </div>
        )}
      </div>
    </div>
  );
}

/** A panel that folds on small screens. */
function Panel({ title, children }: { title: string; children: ReactNode }) {
  const [open, setOpen] = useState(true);
  return (
    <Card className="flex min-w-0 flex-col gap-2 p-3">
      <button
        type="button"
        aria-expanded={open}
        onClick={() => setOpen(!open)}
        className="flex items-center justify-between text-left text-sm font-bold lg:pointer-events-none"
      >
        {title}
        <span className="lg:hidden">
          {open ? <ChevronDown aria-hidden="true" className="size-4" /> : <ChevronRight aria-hidden="true" className="size-4" />}
        </span>
      </button>
      <div className={cn(!open && 'hidden lg:block')}>{children}</div>
    </Card>
  );
}

function TreePanel({
  categoryId,
  nodeId,
  topicId,
  onSelect,
}: {
  categoryId: string;
  nodeId: string | null;
  topicId: string | null;
  onSelect: (node: string | null, topic: string | null) => void;
}) {
  const tree = useAdminLessonTree(categoryId, true);
  if (tree.isPending) return <Skeleton className="h-40 w-full" />;
  if (tree.isError) return <ErrorState title="We couldn’t load the tree" onRetry={() => void tree.refetch()} />;
  const deepest = tree.data.levels.at(-1)?.depth ?? 0;
  const children = (parent: string | null) =>
    tree.data.nodes.filter((n) => n.parentId === parent).sort((a, b) => a.position - b.position);
  const render = (nodes: LessonNode[]): ReactNode => (
    <ul className="flex flex-col gap-0.5">
      {nodes.map((n) =>
        n.depth === deepest ? (
          <li key={n.id}>
            <button
              type="button"
              aria-current={n.id === nodeId ? 'true' : undefined}
              onClick={() => onSelect(n.id, null)}
              className={cn(
                'w-full rounded-md px-2 py-1 text-left text-sm',
                n.id === nodeId ? 'bg-primary-soft font-semibold text-primary-ink' : 'hover:bg-surface-2',
              )}
            >
              {n.externalId && <span className="mr-1 font-mono text-[12px] text-muted">{n.externalId}</span>}
              {n.title}
            </button>
            {n.id === nodeId && <TopicList nodeId={n.id} topicId={topicId} onSelect={(t) => onSelect(n.id, t)} />}
          </li>
        ) : (
          <li key={n.id} className="mt-1">
            <p className="px-2 text-[13px] font-semibold text-muted">{n.title}</p>
            <div className="pl-2">{render(children(n.id))}</div>
          </li>
        ),
      )}
    </ul>
  );
  const top = children(null);
  return top.length === 0 ? (
    <p className="text-sm text-muted">The tree is empty.</p>
  ) : (
    <nav aria-label="Lesson tree">{render(top)}</nav>
  );
}

function stateBadge(s: TopicState | undefined) {
  if (!s?.documentId || (s.draftNumber === null && s.publishedNumber === null)) return <Badge tone="neutral">Not started</Badge>;
  return (
    <>
      {s.draftNumber !== null && <Badge tone={s.draftValidation === 'FAILED' ? 'warning' : 'primary'}>Draft</Badge>}
      {s.publishedNumber !== null && <Badge tone="free">Published</Badge>}
    </>
  );
}

function TopicList({ nodeId, topicId, onSelect }: { nodeId: string; topicId: string | null; onSelect: (t: string) => void }) {
  const topics = useItemTopics(nodeId);
  const states = useTopicStates(nodeId);
  if (topics.isPending) return <Skeleton className="m-2 h-16" />;
  if (topics.isError) return <p className="px-2 text-sm text-danger-ink">{message(topics.error)}</p>;
  const sections = topics.data.sections.filter((s) => s.topics.length > 0);
  if (sections.length === 0) {
    return <p className="px-2 py-1 text-[13px] text-muted">No topics yet. Add them on the subtopic’s Topics page.</p>;
  }
  return (
    <div className="my-1 ml-2 flex flex-col gap-2 border-l border-border pl-2">
      {sections.map((s) => (
        <div key={s.section.sectionId}>
          <p className="text-[12px] font-semibold tracking-wide text-muted uppercase">{s.section.effective.name}</p>
          <ul aria-label={`Topics in ${s.section.effective.name}`}>
            {s.topics.map((t) => (
              <li key={t.id}>
                <button
                  type="button"
                  aria-current={t.id === topicId ? 'true' : undefined}
                  onClick={() => onSelect(t.id)}
                  className={cn(
                    'flex w-full flex-wrap items-center gap-1 rounded-md px-2 py-1 text-left text-sm',
                    t.id === topicId ? 'bg-primary-soft text-primary-ink' : 'hover:bg-surface-2',
                  )}
                >
                  <span className="mr-auto">{t.title}</span>
                  {stateBadge(states.data?.find((x) => x.topicId === t.id))}
                </button>
              </li>
            ))}
          </ul>
        </div>
      ))}
    </div>
  );
}

function TopicPane({ categoryId, topicId }: { categoryId: string; topicId: string }) {
  const doc = useTopicDocument(topicId);
  if (doc.isPending) return <Skeleton className="h-96 w-full lg:col-span-2" />;
  if (doc.isError) {
    return (
      <div className="lg:col-span-2">
        <ErrorState title="We couldn’t load the lesson" onRetry={() => void doc.refetch()}>
          <p>{message(doc.error)}</p>
        </ErrorState>
      </div>
    );
  }
  const draft = doc.data.document?.draft ?? null;
  return draft ? (
    // a new edit version from the server (an append, or "Load theirs") opens the draft afresh
    <DraftPane
      key={`${draft.id}:${draft.editVersion}`}
      categoryId={categoryId}
      data={doc.data}
      draft={draft}
      reload={() => void doc.refetch()}
    />
  ) : (
    <NoDraftPane categoryId={categoryId} data={doc.data} />
  );
}

function TopicHeader({ data }: { data: TopicDocument }) {
  const t = data.topic;
  return (
    <div>
      <p className="text-[13px] text-muted">
        {t.nodeExternalId && <span className="font-mono">{t.nodeExternalId} · </span>}
        {t.nodeTitle} · {t.sectionName}
      </p>
      <h2 className="text-xl font-bold">{t.title}</h2>
      {t.description && <p className="text-muted">{t.description}</p>}
    </div>
  );
}

function NoDraftPane({ categoryId, data }: { categoryId: string; data: TopicDocument }) {
  const queryClient = useQueryClient();
  const published = data.document?.published ?? null;
  const start = useMutation({
    mutationFn: (fromVersion: number | null) => createDraft(data.topic.topicId, fromVersion),
    onSuccess: (d) => {
      queryClient.setQueryData(studioKeys.topic(data.topic.topicId), d);
      void queryClient.invalidateQueries({ queryKey: studioKeys.states(data.topic.nodeId) });
    },
  });
  return (
    <>
      <div className="flex min-w-0 flex-col gap-4">
        <TopicHeader data={data} />
        {start.isError && (
          <Alert tone="error" title="No draft was opened">
            <p>{message(start.error)}</p>
          </Alert>
        )}
        {published ? (
          <>
            <Alert tone="info" title={`Version ${published.number} is published`}>
              <p>Edit it in a new draft; students keep seeing version {published.number} until a newer one is published.</p>
            </Alert>
            <div>
              <Button loading={start.isPending} onClick={() => start.mutate(null)}>
                Edit in a new draft
              </Button>
            </div>
            <PublishedPreview documentId={data.document?.id ?? ''} number={published.number} />
          </>
        ) : (
          <EmptyState title="No lesson yet">
            <p>Start a draft to write this topic’s lesson. Drafts save themselves as you type.</p>
            <Button className="mt-3" loading={start.isPending} onClick={() => start.mutate(null)}>
              Start writing
            </Button>
          </EmptyState>
        )}
      </div>
      <aside aria-label="Lesson details" className="flex min-w-0 flex-col gap-4">
        <GenerateCard topicId={data.topic.topicId} draft={null} />
        <VersionsCard categoryId={categoryId} data={data} onStartFrom={(n) => start.mutate(n)} canStart />
        <KnowledgeCard categoryId={categoryId} externalId={data.topic.nodeExternalId} />
      </aside>
    </>
  );
}

function PublishedPreview({ documentId, number }: { documentId: string; number: number }) {
  const v = useDocumentVersion(documentId, number);
  if (v.isPending) return <Skeleton className="h-40 w-full" />;
  if (v.isError) return <p className="text-danger-ink">{message(v.error)}</p>;
  return (
    <Card className="p-0">
      <LessonReadOnly body={v.data.version.body} media={v.data.media} label={`Version ${number}`} />
    </Card>
  );
}

function DraftPane({
  categoryId,
  data,
  draft,
  reload,
}: {
  categoryId: string;
  data: TopicDocument;
  draft: DocumentVersion;
  reload: () => void;
}) {
  const queryClient = useQueryClient();
  const documentId = data.document?.id ?? '';
  const [media, setMedia] = useState<Record<string, Media>>(data.media);
  const [report, setReport] = useState<{ status: string; checks: Check[]; words: number }>({
    status: draft.validationStatus,
    checks: draft.validationReport,
    words: draft.words,
  });
  const [discarding, setDiscarding] = useState(false);
  const onSaved = useCallback(
    (v: DocumentVersion) => {
      setReport({ status: v.validationStatus, checks: v.validationReport, words: v.words });
      void queryClient.invalidateQueries({ queryKey: studioKeys.states(data.topic.nodeId) });
    },
    [queryClient, data.topic.nodeId],
  );
  const autosave = useAutosave(documentId, draft.editVersion, onSaved);
  const discard = useMutation({
    mutationFn: () => discardDraft(documentId),
    onSuccess: () => {
      setDiscarding(false);
      void queryClient.invalidateQueries({ queryKey: studioKeys.all });
    },
  });
  const addMedia = useCallback((m: Media) => setMedia((all) => ({ ...all, [m.key]: m })), []);
  const [editor, setEditor] = useState<Editor | null>(null);
  const change = useCallback((body: JSONContent) => autosave.change(body), [autosave]);

  return (
    <>
      <div className="flex min-w-0 flex-col gap-3">
        <div className="flex flex-wrap items-start justify-between gap-2">
          <TopicHeader data={data} />
          <div className="flex items-center gap-2">
            <SaveIndicator state={autosave.state} />
            <Button size="sm" variant="secondary" disabled={autosave.state.kind === 'saved'} onClick={autosave.save}>
              Save now
            </Button>
          </div>
        </div>
        <p className="text-[13px] text-muted">
          Draft version {draft.number}
          {draft.baseVersionNumber !== null && `, from version ${draft.baseVersionNumber}`} · {report.words} words
          {draft.sourceType === 'AI' && ' · written by AI, not yet edited'}
          {draft.sourceType === 'MIXED' &&
            draft.promptRefs.length > 0 &&
            ` · includes AI output (${[...new Set(draft.promptRefs.map((p) => p.promptName))].join(', ')})`}
        </p>
        {autosave.state.kind === 'conflict' && (
          <Alert tone="warning" title="Someone else saved this draft">
            <p>Your changes are kept here. Keep yours to replace theirs, or load theirs and lose yours.</p>
            <div className="mt-2 flex flex-wrap gap-2">
              <Button size="sm" onClick={() => autosave.state.kind === 'conflict' && autosave.overwrite(autosave.state.current)}>
                Keep mine
              </Button>
              <Button size="sm" variant="secondary" onClick={reload}>
                Load theirs
              </Button>
            </div>
          </Alert>
        )}
        {autosave.state.kind === 'invalid' && (
          <Alert tone="error" title="This change can’t be saved">
            <p>{autosave.state.message}</p>
            {autosave.state.problems.length > 1 && (
              <ul className="mt-1 list-disc pl-5 text-[13px]">
                {autosave.state.problems.slice(0, 8).map((p, i) => (
                  <li key={i}>{p.message}</li>
                ))}
              </ul>
            )}
          </Alert>
        )}
        <LessonEditor
          categoryId={categoryId}
          allowed={data.topic.allowedBlocks}
          initial={draft.body}
          media={media}
          onMedia={addMedia}
          onChange={change}
          onEditor={setEditor}
          label={`Lesson for ${data.topic.title}`}
        />
        <div>
          <Button variant="ghost" onClick={() => setDiscarding(true)}>
            Discard this draft
          </Button>
        </div>
        {discarding && (
          <Dialog
            open
            onClose={() => setDiscarding(false)}
            title={`Discard draft version ${draft.number}?`}
            description={
              data.document?.published
                ? `Students keep seeing version ${data.document.published.number}.`
                : 'The topic goes back to having no lesson.'
            }
            footer={
              <>
                <Button variant="secondary" onClick={() => setDiscarding(false)}>
                  Cancel
                </Button>
                <Button variant="danger" loading={discard.isPending} onClick={() => discard.mutate()}>
                  Discard
                </Button>
              </>
            }
          >
            {discard.isError && (
              <Alert tone="error" title="The draft wasn’t discarded">
                <p>{message(discard.error)}</p>
              </Alert>
            )}
          </Dialog>
        )}
      </div>
      <aside aria-label="Lesson details" className="flex min-w-0 flex-col gap-4">
        <ChecksCard status={report.status} checks={report.checks} categoryId={categoryId} />
        <GenerateCard
          topicId={data.topic.topicId}
          draft={{
            editor,
            saved: autosave.state.kind === 'saved',
            editVersion: autosave.currentEditVersion,
            onInserted: autosave.addGenerated,
          }}
        />
        <VersionsCard categoryId={categoryId} data={data} canStart={false} onStartFrom={() => undefined} />
        <KnowledgeCard categoryId={categoryId} externalId={data.topic.nodeExternalId} />
      </aside>
    </>
  );
}

function SaveIndicator({ state }: { state: SaveState }) {
  const view = {
    saved: {
      icon: CheckCircle2,
      text: state.kind === 'saved' && state.at ? `Saved at ${time(state.at)}` : 'All changes saved',
      tone: 'text-success-ink',
    },
    dirty: { icon: CircleDashed, text: 'Unsaved changes', tone: 'text-muted' },
    saving: { icon: Loader2, text: 'Saving…', tone: 'text-muted' },
    invalid: { icon: AlertTriangle, text: 'Not saved', tone: 'text-danger-ink' },
    conflict: { icon: AlertTriangle, text: 'Not saved: changed elsewhere', tone: 'text-warning-ink' },
    offline: { icon: WifiOff, text: 'Not saved yet: retrying', tone: 'text-warning-ink' },
  }[state.kind];
  const Icon = view.icon;
  return (
    <p role="status" className={cn('flex items-center gap-1 text-sm', view.tone)}>
      <Icon aria-hidden="true" className={cn('size-4', state.kind === 'saving' && 'animate-spin motion-reduce:animate-none')} />
      {view.text}
    </p>
  );
}

function ChecksCard({ status, checks, categoryId }: { status: string; checks: Check[]; categoryId: string }) {
  return (
    <Card className="flex flex-col gap-2 p-4">
      <h3 className="font-bold">Checks</h3>
      {status === 'PASSED' ? (
        <p className="flex items-center gap-1 text-sm text-success-ink">
          <CheckCircle2 aria-hidden="true" className="size-4" /> No problems found.
        </p>
      ) : (
        <ul className="flex flex-col gap-1.5 text-[13px]" aria-label="Checks">
          {checks.map((c, i) => (
            <li key={i} className={c.level === 'ERROR' ? 'text-danger-ink' : 'text-warning-ink'}>
              {c.message}
            </li>
          ))}
        </ul>
      )}
      {checks.some((c) => c.code.startsWith('MEDIA_')) && (
        <Link to={`/admin/learning/${categoryId}/media`} className="text-[13px] font-semibold">
          Open the media library
        </Link>
      )}
    </Card>
  );
}

function VersionsCard({
  categoryId,
  data,
  canStart,
  onStartFrom,
}: {
  categoryId: string;
  data: TopicDocument;
  canStart: boolean;
  onStartFrom: (n: number) => void;
}) {
  const [viewing, setViewing] = useState<number | null>(null);
  const doc = data.document;
  const others = doc?.versions.filter((v) => v.status !== 'DRAFT') ?? [];
  return (
    <Card className="flex flex-col gap-2 p-4">
      <h3 className="font-bold">Versions</h3>
      {others.length === 0 ? (
        <p className="text-[13px] text-muted">Nothing has been reviewed or published yet. Review arrives with publishing.</p>
      ) : (
        <ul className="flex flex-col gap-1.5 text-sm" aria-label="Versions">
          {others.map((v) => (
            <li key={v.id} className="flex flex-wrap items-center gap-1">
              <span className="mr-auto">
                Version {v.number} <Badge tone={v.status === 'PUBLISHED' ? 'free' : 'neutral'}>{STATUS_NAMES[v.status]}</Badge>
              </span>
              <Button size="sm" variant="ghost" onClick={() => setViewing(v.number)}>
                View
              </Button>
              {canStart && (
                <Button
                  size="sm"
                  variant="ghost"
                  aria-label={`New draft from version ${v.number}`}
                  onClick={() => onStartFrom(v.number)}
                >
                  Draft from it
                </Button>
              )}
            </li>
          ))}
        </ul>
      )}
      {doc && doc.events.length > 0 && (
        <details className="text-[13px]">
          <summary className="cursor-pointer font-semibold">History</summary>
          <ul className="mt-1 flex flex-col gap-1 text-muted">
            {doc.events.map((e) => (
              <li key={e.id}>
                {date(e.createdAt)}: version {e.versionNumber} {e.action.toLowerCase().replace(/_/g, ' ')}
                {e.note && ` (${e.note})`}
              </li>
            ))}
          </ul>
        </details>
      )}
      {viewing !== null && doc && (
        <Dialog open onClose={() => setViewing(null)} title={`Version ${viewing}`} className="max-w-3xl">
          <PublishedPreview documentId={doc.id} number={viewing} />
          <p className="mt-2 text-[13px] text-muted">
            <Link to={`/admin/learning/${categoryId}/media`}>Media library</Link>
          </p>
        </Dialog>
      )}
    </Card>
  );
}

/** The approved knowledge records of the subtopic, from the category's active package (read only). */
function KnowledgeCard({ categoryId, externalId }: { categoryId: string; externalId: string | null }) {
  const packages = usePackages(categoryId);
  const active = packages.data?.find((p) => p.status === 'ACTIVE') ?? null;
  const units = useSubtopicUnits(active?.id ?? '', active && externalId ? externalId : null);
  if (!active || !externalId) return null;
  return (
    <Card className="flex flex-col gap-2 p-4">
      <h3 className="font-bold">Approved knowledge</h3>
      <p className="text-[13px] text-muted">
        {active.name} {active.version}, {externalId}
      </p>
      {units.isPending ? (
        <Skeleton className="h-16 w-full" />
      ) : units.isError ? (
        <p className="text-[13px] text-muted">No records for this subtopic.</p>
      ) : (
        <ul className="flex max-h-72 flex-col gap-1 overflow-y-auto text-[13px]" aria-label="Knowledge records">
          {units.data.map((u) => (
            <li key={u.knowledgeId}>
              <span className="font-mono">{u.knowledgeId}</span> {u.conceptTitle}{' '}
              <span className="text-muted">({u.qualificationLevel === 'A_LEVEL' ? 'A Level' : u.qualificationLevel})</span>
            </li>
          ))}
        </ul>
      )}
    </Card>
  );
}
