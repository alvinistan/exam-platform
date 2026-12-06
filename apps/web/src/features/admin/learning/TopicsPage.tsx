import { useState, type FormEvent } from 'react';
import { Link, useParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ArrowDown, ArrowUp, Copy, Trash2 } from 'lucide-react';
import {
  Alert,
  Badge,
  Button,
  Card,
  CheckboxField,
  Dialog,
  ErrorState,
  Skeleton,
  TextAreaField,
  TextField,
  buttonClasses,
} from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { useAdminCategories } from '@/features/admin/catalog/api';
import { SectionIcon } from '@/features/learning/SectionIcon';
import { useAdminLessonTree, type LessonNode } from './api';
import { ExamPracticeCard } from './ExamPracticeCard';
import {
  copyTopics,
  createTopic,
  deleteTopic,
  moveTopic,
  sectionKeys,
  updateTopic,
  useItemTopics,
  type ItemSection,
  type Topic,
} from './sectionsApi';

function message(error: unknown) {
  return error instanceof ApiError ? error.message : 'Please try again.';
}

/** Admin → Learning → category → a subtopic's topics, section by section (DESIGN §3.3). */
export function TopicsPage() {
  const { categoryId = '', nodeId = '' } = useParams();
  const queryClient = useQueryClient();
  const categories = useAdminCategories();
  const tree = useAdminLessonTree(categoryId, true);
  const topics = useItemTopics(nodeId);
  const [notice, setNotice] = useState<string | null>(null);
  const [editing, setEditing] = useState<Topic | null>(null);
  const [copying, setCopying] = useState(false);
  const refresh = () => void queryClient.invalidateQueries({ queryKey: sectionKeys.all });
  const move = useMutation({ mutationFn: ({ t, to }: { t: Topic; to: number }) => moveTopic(t.id, to), onSuccess: refresh });
  const remove = useMutation({
    mutationFn: (t: Topic) => deleteTopic(t.id),
    onSuccess: (_, t) => {
      setNotice(`“${t.title}” deleted.`);
      refresh();
    },
  });

  const categoryName = categories.data?.find((c) => c.id === categoryId)?.name ?? 'Category';
  const nodes = tree.data?.nodes ?? [];
  const path: LessonNode[] = [];
  for (let n = nodes.find((x) => x.id === nodeId); n; n = nodes.find((x) => x.id === n?.parentId)) path.unshift(n);
  const levelName = tree.data?.levels.find((l) => l.depth === path.at(-1)?.depth)?.name;
  const title = topics.data?.title ?? path.at(-1)?.title ?? 'Topics';

  return (
    <div className="flex flex-col gap-5">
      <title>{`Topics · ${title} · Leenex Labs`}</title>
      <nav aria-label="Breadcrumb" className="text-sm text-muted">
        <Link to="/admin/learning">Learning</Link> <span aria-hidden="true">/</span>{' '}
        <Link to={`/admin/learning/${categoryId}`}>{categoryName}</Link>
        {path.slice(0, -1).map((n) => (
          <span key={n.id}>
            {' '}
            <span aria-hidden="true">/</span> {n.title}
          </span>
        ))}
      </nav>
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          {levelName && <p className="text-xs font-bold tracking-wider text-muted uppercase">{levelName}</p>}
          <h1 className="text-2xl font-extrabold tracking-tight">{title}</h1>
          <p className="text-muted">The topics inside each section, and the exam topics students practise after them.</p>
        </div>
        {topics.isSuccess && (
          <div className="flex flex-wrap gap-2">
            <Link className={buttonClasses('secondary', 'md')} to={`/admin/learning/${categoryId}/items/${nodeId}/preview`}>
              Preview as a student
            </Link>
            <Button variant="secondary" onClick={() => setCopying(true)}>
              <Copy aria-hidden="true" className="size-4" /> Copy topics to…
            </Button>
          </div>
        )}
      </div>
      {notice && <Alert tone="success" title={notice} />}
      {[move, remove].map((m, i) =>
        m.isError ? (
          <Alert key={i} tone="error" title="That didn’t work">
            <p>{message(m.error)}</p>
          </Alert>
        ) : null,
      )}
      {topics.isPending ? (
        <div aria-busy="true" className="flex flex-col gap-3">
          <p role="status" className="sr-only">
            Loading topics…
          </p>
          <Skeleton className="h-28 w-full" />
          <Skeleton className="h-28 w-full" />
        </div>
      ) : topics.isError ? (
        <ErrorState title="We couldn’t load the topics" onRetry={() => void topics.refetch()}>
          <p>{message(topics.error)}</p>
        </ErrorState>
      ) : (
        topics.data.sections.map(({ section, topics: list }) => (
          <SectionBlock
            key={section.sectionId}
            nodeId={nodeId}
            section={section}
            topics={list}
            busy={move.isPending}
            onMove={(t, to) => {
              setNotice(null);
              move.mutate({ t, to });
            }}
            onEdit={setEditing}
            onDelete={(t) => {
              setNotice(null);
              remove.mutate(t);
            }}
            onAdded={(t) => {
              setNotice(`“${t.title}” added.`);
              refresh();
            }}
          />
        ))
      )}
      {topics.isSuccess && <ExamPracticeCard categoryId={categoryId} nodeId={nodeId} />}
      {editing && (
        <TopicDialog
          topic={editing}
          onClose={() => setEditing(null)}
          onSaved={(t) => {
            setEditing(null);
            setNotice(`“${t.title}” saved.`);
            refresh();
          }}
        />
      )}
      {copying && tree.data && (
        <CopyDialog
          nodeId={nodeId}
          path={path}
          nodes={nodes}
          levels={tree.data.levels}
          onClose={() => setCopying(false)}
          onDone={(text) => {
            setCopying(false);
            setNotice(text);
            refresh();
          }}
        />
      )}
    </div>
  );
}

function SectionBlock({
  nodeId,
  section,
  topics,
  busy,
  onMove,
  onEdit,
  onDelete,
  onAdded,
}: {
  nodeId: string;
  section: ItemSection;
  topics: Topic[];
  busy: boolean;
  onMove: (t: Topic, to: number) => void;
  onEdit: (t: Topic) => void;
  onDelete: (t: Topic) => void;
  onAdded: (t: Topic) => void;
}) {
  const [title, setTitle] = useState('');
  const [tried, setTried] = useState(false);
  const add = useMutation({
    mutationFn: () =>
      createTopic(nodeId, {
        sectionId: section.sectionId,
        title: title.trim(),
        description: null,
        enabled: true,
        studentVisible: true,
      }),
    onSuccess: (t) => {
      setTitle('');
      setTried(false);
      onAdded(t);
    },
  });
  const name = section.effective.name;
  const { categoryId = '' } = useParams();
  const onSubmit = (e: FormEvent) => {
    e.preventDefault();
    setTried(true);
    if (title.trim() !== '') add.mutate();
  };

  return (
    <Card className="flex flex-col gap-3 p-5" aria-labelledby={`section-${section.sectionId}`}>
      <div className="flex flex-wrap items-center gap-2">
        <SectionIcon iconKey={section.iconKey} className="size-5 text-primary" />
        <h2 id={`section-${section.sectionId}`} className="text-lg font-bold">
          {name}
        </h2>
        {!section.effective.enabled && <Badge tone="warning">Hidden here</Badge>}
        {!section.studentVisible && <Badge tone="neutral">Admins only</Badge>}
      </div>
      {topics.length === 0 ? (
        <p className="text-muted">No topics yet.</p>
      ) : (
        <ol className="flex flex-col gap-2" aria-label={`Topics in ${name}`}>
          {topics.map((t, i) => (
            <li
              key={t.id}
              className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border bg-surface px-3 py-2"
            >
              <div className="min-w-0">
                <p className="flex flex-wrap items-center gap-2 font-semibold">
                  {t.title}
                  {!t.enabled && <Badge tone="warning">Off</Badge>}
                  {!t.studentVisible && <Badge tone="neutral">Admins only</Badge>}
                </p>
                {t.description && <p className="text-[13px] text-muted">{t.description}</p>}
              </div>
              <div className="flex flex-wrap gap-1">
                <Link
                  className={buttonClasses('ghost', 'sm')}
                  aria-label={`Write the lesson for ${t.title}`}
                  to={`/admin/learning/${categoryId}/studio?node=${nodeId}&topic=${t.id}`}
                >
                  Write
                </Link>
                <Button size="sm" variant="ghost" aria-label={`Edit ${t.title}`} onClick={() => onEdit(t)}>
                  Edit
                </Button>
                <Button
                  size="sm"
                  variant="ghost"
                  aria-label={`Move ${t.title} up`}
                  disabled={i === 0 || busy}
                  onClick={() => onMove(t, i - 1)}
                >
                  <ArrowUp aria-hidden="true" className="size-4" />
                </Button>
                <Button
                  size="sm"
                  variant="ghost"
                  aria-label={`Move ${t.title} down`}
                  disabled={i === topics.length - 1 || busy}
                  onClick={() => onMove(t, i + 1)}
                >
                  <ArrowDown aria-hidden="true" className="size-4" />
                </Button>
                <Button size="sm" variant="ghost" aria-label={`Delete ${t.title}`} onClick={() => onDelete(t)}>
                  <Trash2 aria-hidden="true" className="size-4" />
                </Button>
              </div>
            </li>
          ))}
        </ol>
      )}
      <form onSubmit={onSubmit} className="flex flex-wrap items-end gap-2" noValidate>
        <div className="min-w-60 flex-1">
          <TextField
            label={`New topic in ${name}`}
            value={title}
            maxLength={200}
            error={tried && title.trim() === '' ? 'Enter a title.' : undefined}
            onChange={(e) => setTitle(e.target.value)}
          />
        </div>
        <Button type="submit" variant="secondary" loading={add.isPending}>
          Add
        </Button>
      </form>
      {add.isError && (
        <Alert tone="error" title="The topic wasn’t added">
          <p>{message(add.error)}</p>
        </Alert>
      )}
    </Card>
  );
}

function TopicDialog({ topic, onClose, onSaved }: { topic: Topic; onClose: () => void; onSaved: (t: Topic) => void }) {
  const [title, setTitle] = useState(topic.title);
  const [description, setDescription] = useState(topic.description ?? '');
  const [enabled, setEnabled] = useState(topic.enabled);
  const [visible, setVisible] = useState(topic.studentVisible);
  const [tried, setTried] = useState(false);
  const save = useMutation({
    mutationFn: () =>
      updateTopic(topic.id, {
        title: title.trim(),
        description: description.trim() || null,
        enabled,
        studentVisible: visible,
        version: topic.version,
      }),
    onSuccess: onSaved,
  });
  return (
    <Dialog
      open
      onClose={onClose}
      title={`Edit ${topic.title}`}
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button
            loading={save.isPending}
            onClick={() => {
              setTried(true);
              if (title.trim() !== '') save.mutate();
            }}
          >
            Save
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        <TextField
          label="Title"
          value={title}
          maxLength={200}
          error={tried && title.trim() === '' ? 'Enter a title.' : undefined}
          onChange={(e) => setTitle(e.target.value)}
        />
        <TextAreaField
          label="Description (optional)"
          rows={3}
          value={description}
          maxLength={2000}
          onChange={(e) => setDescription(e.target.value)}
        />
        <CheckboxField label="On" checked={enabled} onChange={(e) => setEnabled(e.target.checked)} />
        <CheckboxField
          label="Students can see it"
          help="Turn off for a working topic only admins see."
          checked={visible}
          onChange={(e) => setVisible(e.target.checked)}
        />
        {save.isError && (
          <Alert tone="error" title="The topic wasn’t saved">
            <p>{message(save.error)}</p>
          </Alert>
        )}
      </div>
    </Dialog>
  );
}

/** Copies this subtopic's topics to others on the same level; titles already in a section are skipped. */
function CopyDialog({
  nodeId,
  path,
  nodes,
  levels,
  onClose,
  onDone,
}: {
  nodeId: string;
  path: LessonNode[];
  nodes: LessonNode[];
  levels: { depth: number; name: string; pluralName: string }[];
  onClose: () => void;
  onDone: (notice: string) => void;
}) {
  const self = path.at(-1);
  const depth = self?.depth ?? 0;
  const peers = nodes.filter((n) => n.depth === depth && n.id !== nodeId);
  const parentOf = (id: string | null) => nodes.find((n) => n.id === id);
  const [chosen, setChosen] = useState<string[]>([]);
  const copy = useMutation({
    mutationFn: () => copyTopics(nodeId, chosen),
    onSuccess: (r) =>
      onDone(
        `${r.created} ${r.created === 1 ? 'topic' : 'topics'} copied to ${r.items} ${r.items === 1 ? 'item' : 'items'}` +
          (r.skipped > 0 ? `; ${r.skipped} already there.` : '.'),
      ),
  });
  const plural = levels.find((l) => l.depth === depth)?.pluralName.toLowerCase() ?? 'items';
  // shortcuts: everything under each ancestor of this item, nearest first
  const shortcuts = path
    .slice(0, -1)
    .reverse()
    .map((a) => {
      const under = peers.filter((p) => {
        for (let n: LessonNode | undefined = p; n; n = parentOf(n.parentId)) if (n.parentId === a.id) return true;
        return false;
      });
      return {
        label: `Every other ${levels.find((l) => l.depth === depth)?.name.toLowerCase() ?? 'item'} in “${a.title}”`,
        ids: under.map((p) => p.id),
      };
    })
    .filter((s) => s.ids.length > 0);

  return (
    <Dialog
      open
      onClose={onClose}
      title="Copy topics"
      description={`Adds this item’s topics to the ${plural} you choose, after their own. A topic whose title is already in that section is skipped.`}
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button disabled={chosen.length === 0} loading={copy.isPending} onClick={() => copy.mutate()}>
            Copy to {chosen.length} {chosen.length === 1 ? 'item' : 'items'}
          </Button>
        </>
      }
    >
      {peers.length === 0 ? (
        <p className="text-muted">There are no other {plural} to copy to.</p>
      ) : (
        <div className="flex flex-col gap-3">
          <div className="flex flex-wrap gap-2">
            {shortcuts.map((s) => (
              <Button key={s.label} size="sm" variant="secondary" onClick={() => setChosen(s.ids)}>
                {s.label}
              </Button>
            ))}
            {chosen.length > 0 && (
              <Button size="sm" variant="ghost" onClick={() => setChosen([])}>
                Clear
              </Button>
            )}
          </div>
          <fieldset className="flex max-h-72 flex-col gap-1 overflow-y-auto">
            <legend className="sr-only">Copy to</legend>
            {peers.map((p) => (
              <CheckboxField
                key={p.id}
                label={`${parentOf(p.parentId)?.title ? `${parentOf(p.parentId)?.title} › ` : ''}${p.title}`}
                checked={chosen.includes(p.id)}
                onChange={(e) => setChosen(e.target.checked ? [...chosen, p.id] : chosen.filter((id) => id !== p.id))}
              />
            ))}
          </fieldset>
          {copy.isError && (
            <Alert tone="error" title="Nothing was copied">
              <p>{message(copy.error)}</p>
            </Alert>
          )}
        </div>
      )}
    </Dialog>
  );
}
