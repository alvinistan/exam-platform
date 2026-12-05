import { useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Check, CheckCheck, GitMerge, Link2, Pencil, Plus, Trash2, X } from 'lucide-react';
import { Alert, Badge, Button, Card, CheckboxField, Dialog, ErrorState, SelectField, Skeleton, TextField } from '@/components/ui';
import type { BadgeTone } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { curriculumName, useCurricula } from '@/features/admin/library/api';
import {
  KINDS,
  RELATIONS,
  addEdge,
  addFact,
  addNode,
  addOutcome,
  aiKeys,
  approveAllProposed,
  deleteEdge,
  deleteFact,
  deleteOutcome,
  kindLabel,
  mergeNodes,
  setEdgeStatus,
  updateNode,
  useGraph,
  useNode,
  type Graph,
  type GraphNode,
  type GraphStatus,
  type NodeDetail,
  type NodeKind,
  type Relation,
} from './api';

const message = (e: unknown) =>
  e instanceof ApiError ? (e.problem?.errors?.[0]?.message ?? e.problem?.detail ?? e.message) : 'That didn’t work. Try again.';

const STATUS: Record<GraphStatus, { label: string; tone: BadgeTone }> = {
  PROPOSED: { label: 'To review', tone: 'warning' },
  APPROVED: { label: 'Approved', tone: 'free' },
  REJECTED: { label: 'Rejected', tone: 'neutral' },
};

const ORIGIN = { STRUCTURE: 'From approved chapters', AI: 'Suggested by AI', MANUAL: 'Added by an admin' } as const;

const pages = (from: number, to: number) => (from === to ? `p. ${from}` : `pp. ${from}–${to}`);

/**
 * The knowledge map (AI extension Phase 5b): the chapters, topics and concepts of a curriculum, how they connect,
 * where each is taught, its syllabus outcomes and checked facts.
 */
export function KnowledgeMapPage() {
  const curricula = useCurricula();
  const [params, setParams] = useSearchParams();
  const curriculumId = params.get('curriculum') ?? curricula.data?.[0]?.id ?? '';
  const selected = params.get('node');
  const graph = useGraph(curriculumId);
  const queryClient = useQueryClient();
  const [showRejected, setShowRejected] = useState(false);
  const [adding, setAdding] = useState(false);
  const [notice, setNotice] = useState<string>();
  const select = (nodeId: string | null) => {
    const next = new URLSearchParams(params);
    if (curriculumId) next.set('curriculum', curriculumId);
    if (nodeId) next.set('node', nodeId);
    else next.delete('node');
    setParams(next);
  };
  const approveAll = useMutation({
    mutationFn: () => approveAllProposed(curriculumId),
    onSuccess: (r) => {
      setNotice(`${r.approved} approved.`);
      void queryClient.invalidateQueries({ queryKey: [...aiKeys.all] });
    },
  });

  return (
    <div className="flex flex-col gap-6">
      <div>
        <h1 className="text-2xl font-extrabold tracking-tight">Knowledge map</h1>
        <p className="max-w-2xl text-muted">
          What each curriculum covers and how its parts connect. Chapters and topics come from approved materials. Anything
          suggested by AI waits here for your review; only approved items are used for search and question writing.
        </p>
      </div>

      <Card className="flex flex-col gap-4 p-5 md:flex-row md:items-end">
        <div className="md:w-96">
          <SelectField
            label="Curriculum"
            value={curriculumId}
            onChange={(e) => {
              setParams(new URLSearchParams({ curriculum: e.target.value }));
              setNotice(undefined);
            }}
          >
            {curricula.data?.length === 0 && <option value="">No curricula yet</option>}
            {curricula.data?.map((c) => (
              <option key={c.id} value={c.id}>
                {curriculumName(c)}
              </option>
            ))}
          </SelectField>
        </div>
        <CheckboxField label="Show rejected" checked={showRejected} onChange={(e) => setShowRejected(e.target.checked)} />
        <div className="flex flex-wrap gap-2 md:ml-auto">
          {graph.data && graph.data.proposed > 0 && (
            <Button variant="secondary" loading={approveAll.isPending} onClick={() => approveAll.mutate()}>
              <CheckCheck aria-hidden="true" className="size-4" /> Approve all to review ({graph.data.proposed})
            </Button>
          )}
          <Button disabled={!curriculumId} onClick={() => setAdding(true)}>
            <Plus aria-hidden="true" className="size-4" /> Add
          </Button>
        </div>
      </Card>
      {notice && <Alert tone="success" title={notice} />}

      {!curriculumId ? (
        <p className="text-ink-2">
          Add a curriculum and approve a material in the <Link to="/admin/library">material library</Link> first.
        </p>
      ) : graph.isPending ? (
        <Skeleton className="h-64" />
      ) : graph.isError ? (
        <ErrorState onRetry={() => void graph.refetch()} />
      ) : graph.data.nodes.length === 0 ? (
        <Card className="p-6">
          <p className="text-ink-2">
            Nothing here yet. Approve a material of this curriculum in the <Link to="/admin/library">material library</Link>: its
            chapters and topics appear here within a minute or so.
          </p>
        </Card>
      ) : (
        <div className="grid gap-6 lg:grid-cols-[minmax(0,2fr)_minmax(0,3fr)]">
          <NodeList graph={graph.data} showRejected={showRejected} selected={selected} onSelect={select} />
          {selected ? (
            <NodePanel key={selected} id={selected} graph={graph.data} onSelect={select} />
          ) : (
            <Card className="p-6">
              <p className="text-ink-2">Choose a chapter, topic or concept to see where it is taught and how it connects.</p>
            </Card>
          )}
        </div>
      )}
      {adding && (
        <AddNodeDialog
          curriculumId={curriculumId}
          onClose={() => setAdding(false)}
          onAdded={(d) => {
            setAdding(false);
            void queryClient.invalidateQueries({ queryKey: [...aiKeys.all] });
            select(d.node.id);
          }}
        />
      )}
    </div>
  );
}

function NodeList({
  graph,
  showRejected,
  selected,
  onSelect,
}: {
  graph: Graph;
  showRejected: boolean;
  selected: string | null;
  onSelect: (id: string) => void;
}) {
  const visible = graph.nodes.filter((n) => showRejected || n.status !== 'REJECTED');
  const byId = new Map(visible.map((n) => [n.id, n]));
  const contains = graph.edges.filter((e) => e.relation === 'CONTAINS' && e.status !== 'REJECTED');
  const children = (id: string) =>
    contains
      .filter((e) => e.fromId === id)
      .map((e) => byId.get(e.toId))
      .filter((n): n is GraphNode => n !== undefined);
  const hasParent = new Set(contains.map((e) => e.toId));
  const order = (a: GraphNode, b: GraphNode) => a.name.localeCompare(b.name, undefined, { numeric: true });
  const roots = visible.filter((n) => n.kind !== 'CONCEPT' && !hasParent.has(n.id)).sort(order);
  const concepts = visible.filter((n) => n.kind === 'CONCEPT').sort(order);

  const row = (n: GraphNode, depth: number, seen: Set<string>): React.ReactNode => (
    <li key={`${n.id}-${depth}`}>
      <button
        type="button"
        onClick={() => onSelect(n.id)}
        aria-current={selected === n.id ? 'true' : undefined}
        className={`flex w-full items-center justify-between gap-2 rounded-md px-2 py-1.5 text-left hover:bg-surface-2 ${
          selected === n.id ? 'bg-primary-soft font-semibold' : ''
        }`}
        style={{ paddingLeft: `${0.5 + depth * 1.25}rem` }}
      >
        <span className="min-w-0 truncate">
          {n.name}
          <span className="ml-2 text-[12.5px] font-normal text-muted">{kindLabel(n.kind)}</span>
        </span>
        {n.status !== 'APPROVED' && <Badge tone={STATUS[n.status].tone}>{STATUS[n.status].label}</Badge>}
      </button>
      {!seen.has(n.id) && (
        <ul>
          {children(n.id)
            .sort(order)
            .map((c) => row(c, depth + 1, new Set([...seen, n.id])))}
        </ul>
      )}
    </li>
  );

  return (
    <Card className="flex flex-col gap-4 p-5">
      <section aria-labelledby="chapters">
        <h2 id="chapters" className="mb-2 text-lg font-bold">
          Chapters and topics
        </h2>
        {roots.length === 0 ? (
          <p className="text-ink-2">None yet.</p>
        ) : (
          <ul aria-labelledby="chapters">{roots.map((n) => row(n, 0, new Set()))}</ul>
        )}
      </section>
      <section aria-labelledby="concepts">
        <h2 id="concepts" className="mb-2 text-lg font-bold">
          Concepts
        </h2>
        {concepts.length === 0 ? (
          <p className="text-[14px] text-muted">
            None yet. Use <strong>Suggest concepts</strong> on an approved material, or add one.
          </p>
        ) : (
          <ul aria-labelledby="concepts">{concepts.map((n) => row(n, 0, new Set()))}</ul>
        )}
      </section>
    </Card>
  );
}

function NodePanel({ id, graph, onSelect }: { id: string; graph: Graph; onSelect: (id: string | null) => void }) {
  const queryClient = useQueryClient();
  const detail = useNode(id);
  const [dialog, setDialog] = useState<'edit' | 'link' | 'merge' | null>(null);
  const [error, setError] = useState<string>();
  const refresh = () => void queryClient.invalidateQueries({ queryKey: [...aiKeys.all] });
  const act = useMutation({
    mutationFn: (fn: () => Promise<unknown>) => fn(),
    onSuccess: () => {
      setError(undefined);
      refresh();
    },
    onError: (e) => setError(message(e)),
  });

  if (detail.isPending) return <Skeleton className="h-64" />;
  if (detail.isError) return <ErrorState onRetry={() => void detail.refetch()} />;
  const d = detail.data;
  const n = d.node;
  const setStatus = (status: GraphStatus) =>
    act.mutate(() => updateNode(n, { name: n.name, description: n.description, status }));

  return (
    <Card className="flex flex-col gap-5 p-6" aria-labelledby="node-name">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <p className="text-[13px] font-semibold tracking-wide text-muted uppercase">{kindLabel(n.kind)}</p>
          <h2 id="node-name" className="text-xl font-extrabold">
            {n.name}
          </h2>
          <p className="mt-1 flex flex-wrap items-center gap-2 text-[13px] text-muted">
            <Badge tone={STATUS[n.status].tone}>{STATUS[n.status].label}</Badge>
            {ORIGIN[n.origin]}
          </p>
          {n.description && <p className="mt-2 text-ink-2">{n.description}</p>}
        </div>
        <div className="flex flex-wrap gap-2">
          {n.status !== 'APPROVED' && (
            <Button size="sm" onClick={() => setStatus('APPROVED')}>
              <Check aria-hidden="true" className="size-4" /> Approve
            </Button>
          )}
          {n.status !== 'REJECTED' && (
            <Button size="sm" variant="secondary" onClick={() => setStatus('REJECTED')}>
              <X aria-hidden="true" className="size-4" /> Reject
            </Button>
          )}
          <Button size="sm" variant="ghost" onClick={() => setDialog('edit')}>
            <Pencil aria-hidden="true" className="size-4" /> Edit
          </Button>
          <Button size="sm" variant="ghost" onClick={() => setDialog('merge')}>
            <GitMerge aria-hidden="true" className="size-4" /> Merge
          </Button>
        </div>
      </div>
      {error && <Alert tone="error" title={error} />}

      <section aria-labelledby="links" className="flex flex-col gap-2">
        <div className="flex items-center justify-between gap-2">
          <h3 id="links" className="font-bold">
            Links
          </h3>
          <Button size="sm" variant="secondary" onClick={() => setDialog('link')}>
            <Link2 aria-hidden="true" className="size-4" /> Add a link
          </Button>
        </div>
        {d.edges.length === 0 ? (
          <p className="text-[14px] text-muted">No links yet.</p>
        ) : (
          <ul className="flex flex-col divide-y divide-border">
            {d.edges.map((e) => (
              <li key={e.edge.id} className="flex flex-wrap items-center justify-between gap-2 py-2">
                <span className="min-w-0 text-[14.5px]">
                  {describe(e.edge.relation, e.direction)}{' '}
                  <button
                    type="button"
                    className="font-semibold text-primary hover:underline"
                    onClick={() => onSelect(e.otherId)}
                  >
                    {e.otherName}
                  </button>
                  {e.edge.status !== 'APPROVED' && (
                    <Badge className="ml-2" tone={STATUS[e.edge.status].tone}>
                      {STATUS[e.edge.status].label}
                    </Badge>
                  )}
                </span>
                <span className="flex gap-1">
                  {e.edge.status === 'PROPOSED' && (
                    <Button
                      size="sm"
                      variant="ghost"
                      aria-label={`Approve link to ${e.otherName}`}
                      onClick={() => act.mutate(() => setEdgeStatus(e.edge.id, 'APPROVED'))}
                    >
                      <Check aria-hidden="true" className="size-4" />
                    </Button>
                  )}
                  <Button
                    size="sm"
                    variant="ghost"
                    aria-label={`Remove link to ${e.otherName}`}
                    onClick={() => act.mutate(() => deleteEdge(e.edge.id))}
                  >
                    <Trash2 aria-hidden="true" className="size-4" />
                  </Button>
                </span>
              </li>
            ))}
          </ul>
        )}
      </section>

      {n.kind !== 'CONCEPT' && <Outcomes detail={d} onChange={refresh} />}
      <Facts detail={d} onChange={refresh} />

      <section aria-labelledby="sources" className="flex flex-col gap-2">
        <h3 id="sources" className="font-bold">
          Where it is taught ({n.sourceCount})
        </h3>
        {d.sources.length === 0 ? (
          <p className="text-[14px] text-muted">No pieces of approved material are linked yet.</p>
        ) : (
          <ul className="flex flex-col gap-2">
            {d.sources.map((s) => (
              <li key={s.chunkId} className="rounded-md border border-border p-3">
                <p className="text-[13px] font-semibold">
                  <Link to={`/admin/library/${s.materialId}`}>{s.materialTitle}</Link>
                  <span className="font-normal text-muted">
                    {' '}
                    · {s.sectionTitle ?? 'No chapter'} · {pages(s.pageFrom, s.pageTo)}
                  </span>
                </p>
                <p className="mt-1 line-clamp-4 text-[14px] whitespace-pre-line text-ink-2">{s.text}</p>
              </li>
            ))}
          </ul>
        )}
      </section>

      {dialog === 'edit' && (
        <EditDialog
          node={n}
          onClose={() => setDialog(null)}
          onSaved={() => {
            setDialog(null);
            refresh();
          }}
        />
      )}
      {dialog === 'link' && (
        <LinkDialog
          node={n}
          graph={graph}
          onClose={() => setDialog(null)}
          onSaved={() => {
            setDialog(null);
            refresh();
          }}
        />
      )}
      {dialog === 'merge' && (
        <MergeDialog
          node={n}
          graph={graph}
          onClose={() => setDialog(null)}
          onSaved={() => {
            setDialog(null);
            refresh();
          }}
        />
      )}
    </Card>
  );
}

function describe(relation: Relation, direction: 'IN' | 'OUT') {
  const out = direction === 'OUT';
  switch (relation) {
    case 'CONTAINS':
      return out ? 'Contains' : 'Part of';
    case 'COVERS':
      return out ? 'Covers' : 'Covered in';
    case 'PREREQUISITE':
      return out ? 'Learn before' : 'Learn after';
    default:
      return 'Related to';
  }
}

function Outcomes({ detail, onChange }: { detail: NodeDetail; onChange: () => void }) {
  const [code, setCode] = useState('');
  const [text, setText] = useState('');
  const [error, setError] = useState<string>();
  const add = useMutation({
    mutationFn: () => addOutcome(detail.node.id, code.trim() || null, text.trim()),
    onSuccess: () => {
      setCode('');
      setText('');
      setError(undefined);
      onChange();
    },
    onError: (e) => setError(message(e)),
  });
  const remove = useMutation({ mutationFn: deleteOutcome, onSuccess: onChange });
  return (
    <section aria-labelledby="outcomes" className="flex flex-col gap-2">
      <h3 id="outcomes" className="font-bold">
        Syllabus outcomes
      </h3>
      {detail.outcomes.length > 0 && (
        <ul className="flex flex-col gap-1">
          {detail.outcomes.map((o) => (
            <li key={o.id} className="flex items-start justify-between gap-2 text-[14.5px]">
              <span>
                {o.code && <span className="mr-2 font-semibold tabular-nums">{o.code}</span>}
                {o.text}
              </span>
              <Button
                size="sm"
                variant="ghost"
                aria-label={`Remove outcome ${o.code ?? o.text}`}
                onClick={() => remove.mutate(o.id)}
              >
                <Trash2 aria-hidden="true" className="size-4" />
              </Button>
            </li>
          ))}
        </ul>
      )}
      <form
        className="flex flex-col gap-2 sm:flex-row sm:items-end"
        noValidate
        onSubmit={(e) => {
          e.preventDefault();
          if (text.trim().length < 3) {
            setError('Write the outcome as the syllabus states it.');
            return;
          }
          add.mutate();
        }}
      >
        <div className="sm:w-28">
          <TextField label="Code" value={code} onChange={(e) => setCode(e.target.value)} maxLength={40} />
        </div>
        <div className="flex-1">
          <TextField label="Outcome" value={text} onChange={(e) => setText(e.target.value)} error={error} maxLength={1000} />
        </div>
        <Button type="submit" size="sm" variant="secondary" loading={add.isPending}>
          Add outcome
        </Button>
      </form>
    </section>
  );
}

function Facts({ detail, onChange }: { detail: NodeDetail; onChange: () => void }) {
  const [statement, setStatement] = useState('');
  const [chunkId, setChunkId] = useState(detail.sources[0]?.chunkId ?? '');
  const [error, setError] = useState<string>();
  const add = useMutation({
    mutationFn: () => addFact(detail.node.id, statement.trim(), chunkId),
    onSuccess: () => {
      setStatement('');
      setError(undefined);
      onChange();
    },
    onError: (e) => setError(message(e)),
  });
  const remove = useMutation({ mutationFn: deleteFact, onSuccess: onChange });
  return (
    <section aria-labelledby="facts" className="flex flex-col gap-2">
      <h3 id="facts" className="font-bold">
        Checked facts
      </h3>
      <p className="text-[13px] text-muted">
        Statements you have checked against the material. Each one cites where it comes from.
      </p>
      {detail.facts.length > 0 && (
        <ul className="flex flex-col gap-1">
          {detail.facts.map((f) => (
            <li key={f.id} className="flex items-start justify-between gap-2 text-[14.5px]">
              <span>
                {f.statement}
                <span className="block text-[12.5px] text-muted">
                  {f.materialTitle}, {pages(f.pageFrom, f.pageTo)}
                </span>
              </span>
              <Button size="sm" variant="ghost" aria-label={`Remove fact: ${f.statement}`} onClick={() => remove.mutate(f.id)}>
                <Trash2 aria-hidden="true" className="size-4" />
              </Button>
            </li>
          ))}
        </ul>
      )}
      {detail.sources.length === 0 ? (
        <p className="text-[13px] text-muted">A fact needs a source: link this node to approved material first.</p>
      ) : (
        <form
          className="flex flex-col gap-2"
          noValidate
          onSubmit={(e) => {
            e.preventDefault();
            if (statement.trim().length < 3) {
              setError('Write the fact.');
              return;
            }
            add.mutate();
          }}
        >
          <TextField
            label="Fact"
            value={statement}
            onChange={(e) => setStatement(e.target.value)}
            error={error}
            maxLength={1000}
          />
          <SelectField label="Source" value={chunkId} onChange={(e) => setChunkId(e.target.value)}>
            {detail.sources.map((s) => (
              <option key={s.chunkId} value={s.chunkId}>
                {s.materialTitle}, {pages(s.pageFrom, s.pageTo)}: {s.text.slice(0, 60)}…
              </option>
            ))}
          </SelectField>
          <Button type="submit" size="sm" variant="secondary" className="self-start" loading={add.isPending}>
            Add fact
          </Button>
        </form>
      )}
    </section>
  );
}

function AddNodeDialog({
  curriculumId,
  onClose,
  onAdded,
}: {
  curriculumId: string;
  onClose: () => void;
  onAdded: (d: NodeDetail) => void;
}) {
  const [kind, setKind] = useState<NodeKind>('CONCEPT');
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [error, setError] = useState<string>();
  const save = useMutation({
    mutationFn: () => addNode(curriculumId, kind, name.trim(), description.trim() || null),
    onSuccess: onAdded,
    onError: (e) => setError(message(e)),
  });
  return (
    <Dialog
      open
      onClose={onClose}
      title="Add to the knowledge map"
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" form="add-node" loading={save.isPending}>
            Add
          </Button>
        </>
      }
    >
      <form
        id="add-node"
        className="flex flex-col gap-4"
        noValidate
        onSubmit={(e) => {
          e.preventDefault();
          if (!name.trim()) {
            setError('Enter a name.');
            return;
          }
          save.mutate();
        }}
      >
        <SelectField label="Kind" value={kind} onChange={(e) => setKind(e.target.value as NodeKind)}>
          {KINDS.map((k) => (
            <option key={k.value} value={k.value}>
              {k.label}
            </option>
          ))}
        </SelectField>
        <TextField label="Name" value={name} onChange={(e) => setName(e.target.value)} error={error} maxLength={200} />
        <TextField
          label="Description (optional)"
          value={description}
          onChange={(e) => setDescription(e.target.value)}
          maxLength={2000}
        />
      </form>
    </Dialog>
  );
}

function EditDialog({ node, onClose, onSaved }: { node: GraphNode; onClose: () => void; onSaved: () => void }) {
  const [name, setName] = useState(node.name);
  const [description, setDescription] = useState(node.description ?? '');
  const [error, setError] = useState<string>();
  const save = useMutation({
    mutationFn: () => updateNode(node, { name: name.trim(), description: description.trim() || null, status: node.status }),
    onSuccess: onSaved,
    onError: (e) => setError(message(e)),
  });
  return (
    <Dialog
      open
      onClose={onClose}
      title={`Edit ${kindLabel(node.kind).toLowerCase()}`}
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" form="edit-node" loading={save.isPending}>
            Save
          </Button>
        </>
      }
    >
      <form
        id="edit-node"
        className="flex flex-col gap-4"
        noValidate
        onSubmit={(e) => {
          e.preventDefault();
          if (!name.trim()) {
            setError('Enter a name.');
            return;
          }
          save.mutate();
        }}
      >
        <TextField label="Name" value={name} onChange={(e) => setName(e.target.value)} error={error} maxLength={200} />
        <TextField label="Description" value={description} onChange={(e) => setDescription(e.target.value)} maxLength={2000} />
      </form>
    </Dialog>
  );
}

function LinkDialog({
  node,
  graph,
  onClose,
  onSaved,
}: {
  node: GraphNode;
  graph: Graph;
  onClose: () => void;
  onSaved: () => void;
}) {
  const [relation, setRelation] = useState<Relation>('PREREQUISITE');
  const options = useMemo(
    () =>
      graph.nodes
        .filter((x) => x.id !== node.id && x.status !== 'REJECTED')
        .sort((a, b) => a.name.localeCompare(b.name, undefined, { numeric: true })),
    [graph, node],
  );
  const [toId, setToId] = useState(options[0]?.id ?? '');
  const [error, setError] = useState<string>();
  const save = useMutation({
    mutationFn: () => addEdge(node.id, toId, relation),
    onSuccess: onSaved,
    onError: (e) => setError(message(e)),
  });
  const help = RELATIONS.find((r) => r.value === relation)?.help;
  return (
    <Dialog
      open
      onClose={onClose}
      title={`Link “${node.name}”`}
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" form="add-link" loading={save.isPending} disabled={!toId}>
            Add link
          </Button>
        </>
      }
    >
      <form
        id="add-link"
        className="flex flex-col gap-4"
        noValidate
        onSubmit={(e) => {
          e.preventDefault();
          save.mutate();
        }}
      >
        {error && <Alert tone="error" title={error} />}
        <SelectField label={`“${node.name}”…`} value={relation} onChange={(e) => setRelation(e.target.value as Relation)}>
          {RELATIONS.map((r) => (
            <option key={r.value} value={r.value}>
              {r.label}
            </option>
          ))}
        </SelectField>
        {help && <p className="-mt-2 text-[13px] text-muted">{help}</p>}
        <SelectField label="…this" value={toId} onChange={(e) => setToId(e.target.value)}>
          {options.map((o) => (
            <option key={o.id} value={o.id}>
              {o.name} ({kindLabel(o.kind)})
            </option>
          ))}
        </SelectField>
      </form>
    </Dialog>
  );
}

function MergeDialog({
  node,
  graph,
  onClose,
  onSaved,
}: {
  node: GraphNode;
  graph: Graph;
  onClose: () => void;
  onSaved: () => void;
}) {
  const same = graph.nodes.filter((x) => x.id !== node.id && x.kind === node.kind);
  const [picked, setPicked] = useState<string[]>([]);
  const [error, setError] = useState<string>();
  const save = useMutation({
    mutationFn: () => mergeNodes(node.id, picked),
    onSuccess: onSaved,
    onError: (e) => setError(message(e)),
  });
  return (
    <Dialog
      open
      onClose={onClose}
      title={`Merge into “${node.name}”`}
      description="The ones you pick are removed. Their links, sources, outcomes and facts move to this one."
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button onClick={() => save.mutate()} loading={save.isPending} disabled={picked.length === 0}>
            Merge {picked.length > 0 ? `(${picked.length})` : ''}
          </Button>
        </>
      }
    >
      {error && <Alert tone="error" title={error} />}
      {same.length === 0 ? (
        <p className="text-ink-2">There is no other {kindLabel(node.kind).toLowerCase()} to merge.</p>
      ) : (
        <fieldset className="flex flex-col gap-2">
          <legend className="sr-only">Merge these</legend>
          {same.map((o) => (
            <CheckboxField
              key={o.id}
              label={o.name}
              help={`${STATUS[o.status].label} · ${o.sourceCount} sources`}
              checked={picked.includes(o.id)}
              onChange={(e) => setPicked((p) => (e.target.checked ? [...p, o.id] : p.filter((x) => x !== o.id)))}
            />
          ))}
        </fieldset>
      )}
    </Dialog>
  );
}
