import { useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { BookOpenCheck, Plus } from 'lucide-react';
import {
  Alert,
  Badge,
  Breadcrumbs,
  Button,
  Card,
  CheckboxField,
  Dialog,
  ErrorState,
  SelectField,
  Skeleton,
  TextField,
} from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { cn } from '@/lib/cn';
import { useAdminCategories } from '@/features/admin/catalog/api';
import { SectionIcon } from '@/features/learning/SectionIcon';
import { ScopeFields } from './PromptScope';
import {
  createPrompt,
  EMPTY_VERSION,
  promptKeys,
  SCOPE_NAMES,
  scopeTarget,
  usePrompts,
  useScopeTargets,
  useResolution,
  type PromptSummary,
  type ScopeLevel,
} from './promptsApi';
import { useCategorySections } from './sectionsApi';
import { VersionEditor } from './VersionEditor';

/** The section key of the syllabus prompt (knowledge-service PromptService.TREE_SECTION). */
const TREE_SECTION = 'syllabus-tree';

const KEY = /^[a-z0-9]+(-[a-z0-9]+)*$/;

function message(error: unknown) {
  return error instanceof ApiError ? error.message : 'Please try again.';
}

/**
 * Admin → Learning → category → Prompts (ADR-022 §4): each section's collection of prompts, with their scopes, and
 * which one applies for a given subtopic.
 */
export function PromptsPage() {
  const { categoryId = '' } = useParams();
  const [params, setParams] = useSearchParams();
  const categories = useAdminCategories();
  const sections = useCategorySections(categoryId);
  const sectionKey = params.get('section') ?? sections.data?.sections[0]?.key ?? '';
  const [archived, setArchived] = useState(false);
  const [creating, setCreating] = useState(false);
  const prompts = usePrompts(categoryId, sectionKey, archived);
  const targets = useScopeTargets(categoryId);
  const categoryName = categories.data?.find((c) => c.id === categoryId)?.name ?? 'Category';
  // the syllabus prompt isn't a lesson section: it turns a syllabus into chapters and subtopics
  const isTree = sectionKey === TREE_SECTION;
  const section = isTree ? { name: 'Syllabus' } : sections.data?.sections.find((s) => s.key === sectionKey);
  const byKey = new Map<string, PromptSummary[]>();
  for (const p of prompts.data ?? []) byKey.set(p.key, [...(byKey.get(p.key) ?? []), p]);

  return (
    <div className="flex flex-col gap-5">
      <title>{`Prompts · ${categoryName} · Leenex Labs`}</title>
      <Breadcrumbs
        items={[
          { label: 'Learning', to: '/admin/learning' },
          { label: categoryName, to: `/admin/learning/${categoryId}` },
          { label: 'Prompts' },
        ]}
      />
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h1 className="text-2xl font-extrabold tracking-tight">Prompts</h1>
          <p className="text-muted">
            Each section has its own prompts. For each prompt key, the most specific prompt that is on applies: subtopic, then
            chapter, subject, qualification, package, category, and finally every category.
          </p>
        </div>
        {section && (
          <Button onClick={() => setCreating(true)}>
            <Plus aria-hidden="true" className="size-4" /> New prompt
          </Button>
        )}
      </div>
      {sections.isError ? (
        <ErrorState title="We couldn’t load the sections" onRetry={() => void sections.refetch()} />
      ) : (
        <nav aria-label="Sections" className="flex flex-wrap gap-2">
          {(sections.data?.sections ?? []).map((s) => (
            <button
              key={s.id}
              type="button"
              aria-current={s.key === sectionKey ? 'page' : undefined}
              onClick={() => setParams({ section: s.key })}
              className={cn(
                'flex items-center gap-1.5 rounded-full border px-3 py-1.5 text-sm font-semibold',
                s.key === sectionKey ? 'border-primary bg-primary-soft text-primary-ink' : 'border-border bg-surface',
              )}
            >
              <SectionIcon iconKey={s.iconKey} className="size-3.5" />
              {s.name}
            </button>
          ))}
          <button
            type="button"
            aria-current={isTree ? 'page' : undefined}
            onClick={() => setParams({ section: TREE_SECTION })}
            className={cn(
              'flex items-center gap-1.5 rounded-full border border-dashed px-3 py-1.5 text-sm font-semibold',
              isTree ? 'border-primary bg-primary-soft text-primary-ink' : 'border-border bg-surface',
            )}
          >
            <BookOpenCheck aria-hidden="true" className="size-3.5" />
            Syllabus → tree
          </button>
        </nav>
      )}
      {isTree && (
        <Alert tone="info" title="The syllabus prompt">
          <p>
            It reads the syllabus pages and lists the chapters, subtopics and learning outcomes for{' '}
            <strong>Chapters and subtopics from the syllabus</strong>. It can be set for every category or for this one. Use{' '}
            <code>{'{{syllabus}}'}</code>, <code>{'{{material_title}}'}</code> and <code>{'{{instructions}}'}</code>; the platform
            adds the output format itself.
          </p>
        </Alert>
      )}
      {section && (
        <Card className="flex flex-col gap-4 p-5">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h2 className="text-lg font-bold">{section.name} prompts</h2>
            <CheckboxField label="Show archived" checked={archived} onChange={(e) => setArchived(e.target.checked)} />
          </div>
          {prompts.isPending ? (
            <Skeleton className="h-24 w-full" />
          ) : prompts.isError ? (
            <ErrorState title="We couldn’t load the prompts" onRetry={() => void prompts.refetch()} />
          ) : byKey.size === 0 ? (
            <p className="text-muted">No prompts in this section yet.</p>
          ) : (
            [...byKey.entries()].map(([key, list]) => (
              <section key={key} aria-labelledby={`key-${key}`} className="flex flex-col gap-2">
                <h3 id={`key-${key}`} className="font-mono text-sm font-semibold">
                  {key}
                </h3>
                <ul className="flex flex-col gap-2" aria-label={`Prompts with key ${key}`}>
                  {list.map((p) => (
                    <li
                      key={p.id}
                      className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border bg-surface px-3 py-2"
                    >
                      <div className="flex min-w-0 flex-wrap items-center gap-2">
                        <Link to={`/admin/learning/${categoryId}/prompts/${p.id}`} className="font-semibold">
                          {p.name}
                        </Link>
                        <Badge tone="neutral">{scopeTarget(p, targets.title)}</Badge>
                        {!p.enabled && <Badge tone="warning">Off</Badge>}
                        {p.status === 'ARCHIVED' && <Badge tone="neutral">Archived</Badge>}
                        {!p.ready && <Badge tone="warning">Needs a system instruction</Badge>}
                        {p.source === 'PACKAGE' && <Badge tone="primary">From {p.sourcePackageCode}</Badge>}
                      </div>
                      <span className="text-[13px] text-muted">
                        version {p.currentVersion}
                        {p.briefs > 0 && ` · ${p.briefs} briefs`}
                      </span>
                    </li>
                  ))}
                </ul>
              </section>
            ))
          )}
        </Card>
      )}
      {section && !isTree && <WhichApplies categoryId={categoryId} sectionKey={sectionKey} />}
      {creating && section && (
        <NewPromptDialog
          categoryId={categoryId}
          sectionKey={sectionKey}
          sectionName={section.name}
          onClose={() => setCreating(false)}
        />
      )}
    </div>
  );
}

/** Which prompt of each key a subtopic (or the whole category) gets, and which ones it overrides. */
function WhichApplies({ categoryId, sectionKey }: { categoryId: string; sectionKey: string }) {
  const targets = useScopeTargets(categoryId);
  const [nodeId, setNodeId] = useState('');
  const [qualification, setQualification] = useState('');
  const resolution = useResolution(categoryId, sectionKey, nodeId, qualification);
  const subtopics = targets.options('SUBTOPIC');
  return (
    <Card className="flex flex-col gap-3 p-5">
      <h2 className="text-lg font-bold">Which prompt applies</h2>
      <div className="grid gap-3 sm:grid-cols-2">
        <SelectField label="For" value={nodeId} onChange={(e) => setNodeId(e.target.value)}>
          <option value="">The whole category</option>
          {subtopics.map((o) => (
            <option key={o.value} value={o.value}>
              {o.label}
            </option>
          ))}
        </SelectField>
        <SelectField label="Qualification" value={qualification} onChange={(e) => setQualification(e.target.value)}>
          <option value="">Not named</option>
          <option value="AS">AS</option>
          <option value="A_LEVEL">A Level</option>
        </SelectField>
      </div>
      {resolution.isPending ? (
        <Skeleton className="h-16 w-full" />
      ) : resolution.isError ? (
        <Alert tone="error" title="We couldn’t work it out">
          <p>{message(resolution.error)}</p>
        </Alert>
      ) : resolution.data.prompts.length === 0 ? (
        <p className="text-muted">No prompt applies here.</p>
      ) : (
        <ul className="flex flex-col gap-2" aria-label="Prompts that apply">
          {resolution.data.prompts.map((r) => (
            <li key={r.key} className="text-[15px]">
              <span className="font-mono text-sm font-semibold">{r.key}</span>:{' '}
              {r.chosen ? (
                <>
                  <Link to={`/admin/learning/${categoryId}/prompts/${r.chosen.id}`}>{r.chosen.name}</Link>{' '}
                  <span className="text-muted">({scopeTarget(r.chosen, targets.title)})</span>
                </>
              ) : (
                <span className="text-warning-ink">none is on</span>
              )}
              {r.overridden.length > 0 && (
                <span className="block text-[13px] text-muted">
                  Instead of: {r.overridden.map((o) => `${scopeTarget(o, targets.title)}${o.enabled ? '' : ' (off)'}`).join(', ')}
                </span>
              )}
            </li>
          ))}
        </ul>
      )}
    </Card>
  );
}

function NewPromptDialog({
  categoryId,
  sectionKey,
  sectionName,
  onClose,
}: {
  categoryId: string;
  sectionKey: string;
  sectionName: string;
  onClose: () => void;
}) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [key, setKey] = useState('');
  const [name, setName] = useState('');
  const [scope, setScope] = useState<ScopeLevel>('CATEGORY');
  const [target, setTarget] = useState('');
  const [tried, setTried] = useState(false);
  const create = useMutation({
    mutationFn: (version: Parameters<typeof createPrompt>[0]['version']) =>
      createPrompt({
        sectionKey,
        key: key.trim(),
        name: name.trim(),
        description: null,
        scopeLevel: scope,
        categoryId: scope === 'GLOBAL' ? null : categoryId,
        scopeRef: scope === 'GLOBAL' || scope === 'CATEGORY' ? null : target,
        enabled: version.systemInstruction !== null,
        version,
      }),
    onSuccess: (d) => {
      void queryClient.invalidateQueries({ queryKey: promptKeys.all });
      void navigate(`/admin/learning/${categoryId}/prompts/${d.prompt.id}`);
    },
  });
  const errors = {
    key: KEY.test(key.trim()) && key.trim().length <= 60 ? undefined : 'Use lower-case letters, digits and hyphens.',
    name: name.trim() === '' ? 'Enter a name.' : undefined,
    target:
      scope !== 'GLOBAL' && scope !== 'CATEGORY' && target === '' ? `Choose the ${SCOPE_NAMES[scope].toLowerCase()}.` : undefined,
  };
  return (
    <Dialog
      open
      onClose={onClose}
      title={`New ${sectionName} prompt`}
      description="Without a system instruction the prompt is saved off."
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" form="new-prompt" loading={create.isPending} onClick={() => setTried(true)}>
            Create
          </Button>
        </>
      }
    >
      <VersionEditor
        id="new-prompt"
        initial={EMPTY_VERSION}
        onSubmit={(v) => {
          setTried(true);
          if (!errors.key && !errors.name && !errors.target) create.mutate(v);
        }}
        before={
          <>
            <div className="grid gap-3 sm:grid-cols-2">
              <TextField
                label="Name"
                value={name}
                maxLength={120}
                error={tried ? errors.name : undefined}
                onChange={(e) => setName(e.target.value)}
              />
              <TextField
                label="Key"
                help="Prompts with the same key replace each other by scope."
                value={key}
                maxLength={60}
                error={tried ? errors.key : undefined}
                onChange={(e) => setKey(e.target.value)}
              />
            </div>
            <ScopeFields
              categoryId={categoryId}
              scope={scope}
              target={target}
              onScope={setScope}
              onTarget={setTarget}
              error={tried ? errors.target : undefined}
            />
            {create.isError && (
              <Alert tone="error" title="The prompt wasn’t created">
                <p>{message(create.error)}</p>
              </Alert>
            )}
          </>
        }
      />
    </Dialog>
  );
}
