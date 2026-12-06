import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import {
  Alert,
  Badge,
  Button,
  Card,
  CheckboxField,
  Dialog,
  ErrorState,
  SelectField,
  Skeleton,
  TextAreaField,
  TextField,
} from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { useAdminCategories } from '@/features/admin/catalog/api';
import { ScopeFields } from './PromptScope';
import {
  addVersion,
  archivePrompt,
  copyPrompt,
  deleteBrief,
  deletePrompt,
  previewPrompt,
  promptKeys,
  rollbackPrompt,
  saveBrief,
  SCOPE_NAMES,
  SCOPES,
  scopeTarget,
  updatePrompt,
  useBriefs,
  usePrompt,
  usePromptVersion,
  useScopeTargets,
  type Brief,
  type PromptDetail,
  type Qualification,
  type ScopeLevel,
} from './promptsApi';
import { VersionEditor } from './VersionEditor';

function message(error: unknown) {
  return error instanceof ApiError ? error.message : 'Please try again.';
}

function date(iso: string) {
  return new Date(iso).toLocaleString(undefined, {
    day: 'numeric',
    month: 'short',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

/** Admin → Learning → category → Prompts → one prompt: its settings, versions, briefs and a preview. */
export function PromptPage() {
  const { categoryId = '', promptId = '' } = useParams();
  const prompt = usePrompt(promptId);
  const categories = useAdminCategories();
  const categoryName = categories.data?.find((c) => c.id === categoryId)?.name ?? 'Category';
  const [notice, setNotice] = useState<string | null>(null);

  return (
    <div className="flex flex-col gap-5">
      <title>{`${prompt.data?.prompt.name ?? 'Prompt'} · Leenex Labs`}</title>
      <nav aria-label="Breadcrumb" className="text-sm text-muted">
        <Link to="/admin/learning">Learning</Link> <span aria-hidden="true">/</span>{' '}
        <Link to={`/admin/learning/${categoryId}`}>{categoryName}</Link> <span aria-hidden="true">/</span>{' '}
        <Link to={`/admin/learning/${categoryId}/prompts${prompt.data ? `?section=${prompt.data.prompt.sectionKey}` : ''}`}>
          Prompts
        </Link>
      </nav>
      {prompt.isPending ? (
        <Skeleton className="h-64 w-full" />
      ) : prompt.isError ? (
        <ErrorState title="We couldn’t load the prompt" onRetry={() => void prompt.refetch()}>
          <p>{message(prompt.error)}</p>
        </ErrorState>
      ) : (
        <>
          {notice && <Alert tone="success" title={notice} />}
          <Header categoryId={categoryId} detail={prompt.data} onNotice={setNotice} />
          <Settings key={prompt.data.prompt.version} detail={prompt.data} onNotice={setNotice} />
          <Versions categoryId={categoryId} detail={prompt.data} onNotice={setNotice} />
          <NewVersion key={`v${prompt.data.current.id}`} detail={prompt.data} onNotice={setNotice} />
          <Briefs promptId={promptId} />
          <PreviewCard categoryId={categoryId} detail={prompt.data} />
        </>
      )}
    </div>
  );
}

function Header({ categoryId, detail, onNotice }: { categoryId: string; detail: PromptDetail; onNotice: (n: string) => void }) {
  const p = detail.prompt;
  const targets = useScopeTargets(categoryId);
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [copying, setCopying] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const archive = useMutation({
    mutationFn: () => archivePrompt(p.id, p.status === 'ACTIVE'),
    onSuccess: (d) => {
      onNotice(d.prompt.status === 'ARCHIVED' ? 'Archived: it no longer applies anywhere.' : 'Restored. Turn it on to use it.');
      void queryClient.invalidateQueries({ queryKey: promptKeys.all });
    },
  });
  const remove = useMutation({
    mutationFn: () => deletePrompt(p.id),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: promptKeys.all });
      void navigate(`/admin/learning/${categoryId}/prompts?section=${p.sectionKey}`);
    },
  });
  const narrowest = p.scopeLevel === 'SUBTOPIC';
  return (
    <div className="flex flex-col gap-3">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <p className="font-mono text-xs text-muted">
            {p.sectionKey} / {p.key}
          </p>
          <h1 className="text-2xl font-extrabold tracking-tight">{p.name}</h1>
          <div className="mt-1 flex flex-wrap gap-2">
            <Badge tone="neutral">{scopeTarget(p, targets.title)}</Badge>
            {p.enabled ? <Badge tone="free">On</Badge> : <Badge tone="warning">Off</Badge>}
            {p.status === 'ARCHIVED' && <Badge tone="neutral">Archived</Badge>}
            {p.source === 'PACKAGE' && <Badge tone="primary">From {p.sourcePackageCode}</Badge>}
          </div>
        </div>
        <div className="flex flex-wrap gap-2">
          {!narrowest && p.status === 'ACTIVE' && (
            <Button variant="secondary" onClick={() => setCopying(true)}>
              Customise for…
            </Button>
          )}
          <Button variant="secondary" loading={archive.isPending} onClick={() => archive.mutate()}>
            {p.status === 'ACTIVE' ? 'Archive' : 'Restore'}
          </Button>
          <Button variant="danger" onClick={() => setDeleting(true)}>
            Delete
          </Button>
        </div>
      </div>
      {p.description && <p className="text-muted">{p.description}</p>}
      {!p.ready && (
        <Alert tone="warning" title="This prompt needs a system instruction">
          <p>Save a new version with one; then it can be turned on.</p>
        </Alert>
      )}
      {archive.isError && (
        <Alert tone="error" title="That didn’t work">
          <p>{message(archive.error)}</p>
        </Alert>
      )}
      {copying && <CopyDialog categoryId={categoryId} detail={detail} onClose={() => setCopying(false)} />}
      {deleting && (
        <Dialog
          open
          onClose={() => setDeleting(false)}
          title={`Delete “${p.name}”?`}
          description="Its versions and briefs go with it. A prompt that has been used can only be archived."
          footer={
            <>
              <Button variant="secondary" onClick={() => setDeleting(false)}>
                Cancel
              </Button>
              <Button variant="danger" loading={remove.isPending} onClick={() => remove.mutate()}>
                Delete
              </Button>
            </>
          }
        >
          {remove.isError && (
            <Alert tone="error" title="It wasn’t deleted">
              <p>{message(remove.error)}</p>
            </Alert>
          )}
        </Dialog>
      )}
    </div>
  );
}

function Settings({ detail, onNotice }: { detail: PromptDetail; onNotice: (n: string) => void }) {
  const p = detail.prompt;
  const queryClient = useQueryClient();
  const [name, setName] = useState(p.name);
  const [description, setDescription] = useState(p.description ?? '');
  const [enabled, setEnabled] = useState(p.enabled);
  const save = useMutation({
    mutationFn: () =>
      updatePrompt(p.id, { name: name.trim(), description: description.trim() || null, enabled, version: p.version }),
    onSuccess: () => {
      onNotice('Saved.');
      void queryClient.invalidateQueries({ queryKey: promptKeys.all });
    },
  });
  return (
    <Card className="flex flex-col gap-3 p-5">
      <h2 className="text-lg font-bold">Settings</h2>
      <div className="grid gap-3 sm:grid-cols-2">
        <TextField label="Name" value={name} maxLength={120} onChange={(e) => setName(e.target.value)} />
        <TextField label="Description" value={description} maxLength={1000} onChange={(e) => setDescription(e.target.value)} />
      </div>
      <CheckboxField
        label="On"
        help={p.ready ? 'Only prompts that are on take part.' : 'Needs a version with a system instruction first.'}
        checked={enabled}
        disabled={(!p.ready && !enabled) || p.status === 'ARCHIVED'}
        onChange={(e) => setEnabled(e.target.checked)}
      />
      {save.isError && (
        <Alert tone="error" title="It wasn’t saved">
          <p>{message(save.error)}</p>
        </Alert>
      )}
      <div>
        <Button loading={save.isPending} disabled={name.trim() === ''} onClick={() => save.mutate()}>
          Save settings
        </Button>
      </div>
    </Card>
  );
}

function Versions({ categoryId, detail, onNotice }: { categoryId: string; detail: PromptDetail; onNotice: (n: string) => void }) {
  const queryClient = useQueryClient();
  const [viewing, setViewing] = useState<string | null>(null);
  const version = usePromptVersion(detail.prompt.id, viewing);
  const rollback = useMutation({
    mutationFn: (versionId: string) => rollbackPrompt(detail.prompt.id, versionId),
    onSuccess: (d) => {
      onNotice(`Version ${d.prompt.currentVersion} is now current.`);
      void queryClient.invalidateQueries({ queryKey: promptKeys.all });
    },
  });
  return (
    <Card className="flex flex-col gap-3 p-5">
      <h2 className="text-lg font-bold">Versions</h2>
      <p className="text-[13px] text-muted">Versions never change. Going back points the prompt at an older one.</p>
      <ol className="flex flex-col gap-2" aria-label="Versions">
        {detail.versions.map((v) => (
          <li key={v.id} className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border px-3 py-2">
            <span className="flex flex-wrap items-center gap-2">
              <span className="font-semibold">Version {v.number}</span>
              {v.current && <Badge tone="primary">Current</Badge>}
              <span className="text-[13px] text-muted">
                {date(v.createdAt)}
                {v.note && ` · ${v.note}`}
              </span>
            </span>
            <span className="flex gap-1">
              <Button
                size="sm"
                variant="ghost"
                aria-expanded={viewing === v.id}
                onClick={() => setViewing(viewing === v.id ? null : v.id)}
              >
                {viewing === v.id ? 'Hide' : 'Show'} version {v.number}
              </Button>
              {!v.current && (
                <Button
                  size="sm"
                  variant="secondary"
                  loading={rollback.isPending && rollback.variables === v.id}
                  onClick={() => rollback.mutate(v.id)}
                >
                  Use version {v.number}
                </Button>
              )}
            </span>
            {viewing === v.id && (
              <div className="w-full">
                {version.isPending ? (
                  <Skeleton className="h-16 w-full" />
                ) : version.isError ? (
                  <p className="text-danger-ink">{message(version.error)}</p>
                ) : (
                  <VersionText system={version.data.systemInstruction} user={version.data.userTemplate} />
                )}
              </div>
            )}
          </li>
        ))}
      </ol>
      {rollback.isError && (
        <Alert tone="error" title="The version wasn’t changed">
          <p>{message(rollback.error)}</p>
        </Alert>
      )}
      <p className="text-[13px] text-muted">
        Category: <Link to={`/admin/learning/${categoryId}`}>back to Learning</Link>
      </p>
    </Card>
  );
}

function VersionText({ system, user }: { system: string | null; user: string }) {
  return (
    <div className="mt-2 flex flex-col gap-2 text-[13px]">
      <p className="font-semibold">System instruction</p>
      <pre className="max-h-64 overflow-auto rounded-md bg-surface-2 p-3 whitespace-pre-wrap">{system ?? '(none)'}</pre>
      <p className="font-semibold">User template</p>
      <pre className="max-h-64 overflow-auto rounded-md bg-surface-2 p-3 whitespace-pre-wrap">{user}</pre>
    </div>
  );
}

function NewVersion({ detail, onNotice }: { detail: PromptDetail; onNotice: (n: string) => void }) {
  const queryClient = useQueryClient();
  const next = Math.max(...detail.versions.map((v) => v.number)) + 1;
  const save = useMutation({
    mutationFn: (v: Parameters<typeof addVersion>[1]) => addVersion(detail.prompt.id, v),
    onSuccess: (d) => {
      onNotice(`Version ${d.prompt.currentVersion} saved and now current.`);
      void queryClient.invalidateQueries({ queryKey: promptKeys.all });
    },
  });
  const c = detail.current;
  return (
    <Card className="flex flex-col gap-3 p-5">
      <h2 className="text-lg font-bold">New version</h2>
      <p className="text-[13px] text-muted">Starts from the current version. Saving makes it version {next} and current.</p>
      <VersionEditor
        id="new-version"
        initial={{
          systemInstruction: c.systemInstruction,
          userTemplate: c.userTemplate,
          outputFormat: c.outputFormat,
          outputSchema: c.outputSchema,
          modelId: c.modelId,
          temperature: c.temperature,
          maxOutputTokens: c.maxOutputTokens,
          maxOutputChars: c.maxOutputChars,
          knowledgeScope: c.knowledgeScope,
          qualificationFilter: c.qualificationFilter,
          note: null,
        }}
        onSubmit={(v) => save.mutate(v)}
      />
      {save.isError && (
        <Alert tone="error" title="The version wasn’t saved">
          <p>{message(save.error)}</p>
        </Alert>
      )}
      <div>
        <Button type="submit" form="new-version" loading={save.isPending}>
          Save as version {next}
        </Button>
      </div>
    </Card>
  );
}

function Briefs({ promptId }: { promptId: string }) {
  const queryClient = useQueryClient();
  const briefs = useBriefs(promptId);
  const [editing, setEditing] = useState<Brief | { nodeExternalId: ''; text: '' } | null>(null);
  const remove = useMutation({
    mutationFn: (id: string) => deleteBrief(promptId, id),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: promptKeys.all }),
  });
  return (
    <Card className="flex flex-col gap-3 p-5">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div>
          <h2 className="text-lg font-bold">Briefs</h2>
          <p className="text-[13px] text-muted">
            Per-subtopic instructions, by canonical id, filled in as <code>{'{{brief}}'}</code>.
          </p>
        </div>
        <Button variant="secondary" onClick={() => setEditing({ nodeExternalId: '', text: '' })}>
          Add a brief
        </Button>
      </div>
      {briefs.isPending ? (
        <Skeleton className="h-16 w-full" />
      ) : briefs.isError ? (
        <ErrorState title="We couldn’t load the briefs" onRetry={() => void briefs.refetch()} />
      ) : briefs.data.length === 0 ? (
        <p className="text-muted">No briefs.</p>
      ) : (
        <ul className="flex max-h-96 flex-col gap-2 overflow-y-auto" aria-label="Briefs">
          {briefs.data.map((b) => (
            <li
              key={b.nodeExternalId}
              className="flex items-start justify-between gap-2 rounded-md border border-border px-3 py-2"
            >
              <span className="min-w-0">
                <span className="font-mono text-sm font-semibold">{b.nodeExternalId}</span>
                <span className="line-clamp-2 block text-[13px] text-muted">{b.text}</span>
              </span>
              <span className="flex flex-none gap-1">
                <Button size="sm" variant="ghost" aria-label={`Edit brief ${b.nodeExternalId}`} onClick={() => setEditing(b)}>
                  Edit
                </Button>
                <Button
                  size="sm"
                  variant="ghost"
                  aria-label={`Delete brief ${b.nodeExternalId}`}
                  onClick={() => remove.mutate(b.nodeExternalId)}
                >
                  Delete
                </Button>
              </span>
            </li>
          ))}
        </ul>
      )}
      {editing && <BriefDialog promptId={promptId} brief={editing} onClose={() => setEditing(null)} />}
    </Card>
  );
}

function BriefDialog({
  promptId,
  brief,
  onClose,
}: {
  promptId: string;
  brief: { nodeExternalId: string; text: string };
  onClose: () => void;
}) {
  const queryClient = useQueryClient();
  const [id, setId] = useState(brief.nodeExternalId);
  const [text, setText] = useState(brief.text);
  const save = useMutation({
    mutationFn: () => saveBrief(promptId, id.trim(), text),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: promptKeys.all });
      onClose();
    },
  });
  return (
    <Dialog
      open
      onClose={onClose}
      title={brief.nodeExternalId ? `Brief for ${brief.nodeExternalId}` : 'Add a brief'}
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button loading={save.isPending} disabled={id.trim() === '' || text.trim() === ''} onClick={() => save.mutate()}>
            Save brief
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        {!brief.nodeExternalId && (
          <TextField
            label="Subtopic id"
            help="The canonical id, for example C01-S02."
            value={id}
            maxLength={60}
            onChange={(e) => setId(e.target.value)}
          />
        )}
        <TextAreaField label="Brief" rows={8} value={text} maxLength={20000} onChange={(e) => setText(e.target.value)} />
        {save.isError && (
          <Alert tone="error" title="The brief wasn’t saved">
            <p>{message(save.error)}</p>
          </Alert>
        )}
      </div>
    </Dialog>
  );
}

function CopyDialog({ categoryId, detail, onClose }: { categoryId: string; detail: PromptDetail; onClose: () => void }) {
  const p = detail.prompt;
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const first = SCOPES[SCOPES.indexOf(p.scopeLevel) + 1] as ScopeLevel;
  const [scope, setScope] = useState<ScopeLevel>(first);
  const [target, setTarget] = useState('');
  const copy = useMutation({
    mutationFn: () => copyPrompt(p.id, { scopeLevel: scope, categoryId, scopeRef: scope === 'CATEGORY' ? null : target || null }),
    onSuccess: (d) => {
      void queryClient.invalidateQueries({ queryKey: promptKeys.all });
      onClose();
      void navigate(`/admin/learning/${categoryId}/prompts/${d.prompt.id}`);
    },
  });
  return (
    <Dialog
      open
      onClose={onClose}
      title={`Customise “${p.name}”`}
      description={`Makes a copy that applies only to the ${SCOPE_NAMES[scope].toLowerCase()} you choose. This prompt doesn’t change.`}
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button loading={copy.isPending} disabled={scope !== 'CATEGORY' && target === ''} onClick={() => copy.mutate()}>
            Make a copy
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        <ScopeFields
          categoryId={categoryId}
          scope={scope}
          target={target}
          above={p.scopeLevel}
          onScope={setScope}
          onTarget={setTarget}
          error={undefined}
        />
        {copy.isError && (
          <Alert tone="error" title="No copy was made">
            <p>{message(copy.error)}</p>
          </Alert>
        )}
      </div>
    </Dialog>
  );
}

function PreviewCard({ categoryId, detail }: { categoryId: string; detail: PromptDetail }) {
  const targets = useScopeTargets(categoryId);
  const [nodeId, setNodeId] = useState('');
  const [qualification, setQualification] = useState<Qualification | ''>('');
  const preview = useMutation({
    mutationFn: () =>
      previewPrompt(detail.prompt.id, {
        versionId: null,
        categoryId,
        nodeId,
        qualification: qualification === '' ? null : qualification,
      }),
  });
  return (
    <Card className="flex flex-col gap-3 p-5">
      <h2 className="text-lg font-bold">Preview</h2>
      <p className="text-[13px] text-muted">
        The current version for one subtopic. The approved knowledge and the section topic are added when a lesson is generated.
      </p>
      <div className="flex flex-wrap items-end gap-2">
        <div className="min-w-56 flex-1">
          <SelectField label="Subtopic" value={nodeId} onChange={(e) => setNodeId(e.target.value)}>
            <option value="">Choose…</option>
            {targets.options('SUBTOPIC').map((o) => (
              <option key={o.value} value={o.value}>
                {o.label}
              </option>
            ))}
          </SelectField>
        </div>
        <SelectField
          label="Qualification"
          value={qualification}
          onChange={(e) => setQualification(e.target.value as Qualification | '')}
        >
          <option value="">Not named</option>
          <option value="AS">AS</option>
          <option value="A_LEVEL">A Level</option>
        </SelectField>
        <Button variant="secondary" disabled={nodeId === ''} loading={preview.isPending} onClick={() => preview.mutate()}>
          Show preview
        </Button>
      </div>
      {preview.isError && (
        <Alert tone="error" title="No preview">
          <p>{message(preview.error)}</p>
        </Alert>
      )}
      {preview.data && <VersionText system={preview.data.system} user={preview.data.user} />}
    </Card>
  );
}
