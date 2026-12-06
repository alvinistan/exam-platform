import { useState, type FormEvent } from 'react';
import { Link } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ArrowDown, ArrowUp, Plus, Trash2 } from 'lucide-react';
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
  TextField,
  buttonClasses,
} from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { SectionIcon } from '@/features/learning/SectionIcon';
import {
  addDefaultSections,
  createSection,
  deleteSection,
  reorderSections,
  sectionKeys,
  updateSection,
  useCategorySections,
  type CategorySections,
  type Section,
} from './sectionsApi';

const KEY = /^[a-z0-9]+(-[a-z0-9]+)*$/;

function message(error: unknown) {
  return error instanceof ApiError ? error.message : 'Please try again.';
}

/**
 * Admin → Learning → category: the learning sections every subtopic of the category is built from (DESIGN §3.3).
 * Names, order, icons and allowed blocks are data; subjects, chapters and subtopics can override them in the tree.
 */
export function SectionsCard({ categoryId }: { categoryId: string }) {
  const queryClient = useQueryClient();
  const sections = useCategorySections(categoryId);
  const [dialog, setDialog] = useState<{ section: Section | null } | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const refresh = () => void queryClient.invalidateQueries({ queryKey: sectionKeys.all });
  const reorder = useMutation({
    mutationFn: (ids: string[]) => reorderSections(categoryId, ids),
    onSuccess: refresh,
  });
  const remove = useMutation({
    mutationFn: (s: Section) => deleteSection(s.id),
    onSuccess: (_, s) => {
      setNotice(`“${s.name}” deleted.`);
      refresh();
    },
  });
  const defaults = useMutation({
    mutationFn: () => addDefaultSections(categoryId),
    onSuccess: () => {
      setNotice('The missing default sections were added at the end.');
      refresh();
    },
  });

  if (sections.isPending) {
    return (
      <Card className="p-5" aria-busy="true">
        <p role="status" className="sr-only">
          Loading sections…
        </p>
        <Skeleton className="h-24 w-full" />
      </Card>
    );
  }
  if (sections.isError) return <ErrorState title="We couldn’t load the sections" onRetry={() => void sections.refetch()} />;
  const list = sections.data.sections;
  const move = (index: number, by: number) => {
    const ids = list.map((s) => s.id);
    const [id] = ids.splice(index, 1);
    ids.splice(index + by, 0, id as string);
    setNotice(null);
    reorder.mutate(ids);
  };

  return (
    <Card className="flex flex-col gap-4 p-5">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h2 className="text-lg font-bold">Sections</h2>
          <p className="text-muted">
            Every subtopic is organised into these sections, in this order. A subject, chapter or subtopic can rename, reorder or
            turn off a section for everything inside it (use <strong>Sections</strong> in the tree).
          </p>
        </div>
        <Button onClick={() => setDialog({ section: null })}>
          <Plus aria-hidden="true" className="size-4" /> Add section
        </Button>
      </div>
      {notice && <Alert tone="success" title={notice} />}
      {[reorder, remove, defaults].map((m, i) =>
        m.isError ? (
          <Alert key={i} tone="error" title="That didn’t work">
            <p>{message(m.error)}</p>
          </Alert>
        ) : null,
      )}
      {list.length === 0 ? (
        <p className="text-muted">This category has no sections yet.</p>
      ) : (
        <ol className="flex flex-col gap-2" aria-label="Sections">
          {list.map((s, i) => (
            <li
              key={s.id}
              className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border bg-surface px-3 py-2"
            >
              <div className="flex min-w-0 flex-wrap items-center gap-2">
                <SectionIcon iconKey={s.iconKey} className="size-5 text-primary" />
                <span className="font-semibold">{s.name}</span>
                <span className="text-[13px] text-muted">{s.key}</span>
                {!s.enabled && <Badge tone="warning">Off</Badge>}
                {!s.studentVisible && <Badge tone="neutral">Admins only</Badge>}
                <span className="text-[13px] text-muted">
                  {s.topics} {s.topics === 1 ? 'topic' : 'topics'}
                </span>
              </div>
              <div className="flex flex-wrap gap-1">
                <Link
                  className={buttonClasses('ghost', 'sm')}
                  aria-label={`Prompts of ${s.name}`}
                  to={`/admin/learning/${categoryId}/prompts?section=${s.key}`}
                >
                  Prompts
                </Link>
                <Button size="sm" variant="ghost" aria-label={`Edit ${s.name}`} onClick={() => setDialog({ section: s })}>
                  Edit
                </Button>
                <Button
                  size="sm"
                  variant="ghost"
                  aria-label={`Move ${s.name} up`}
                  disabled={i === 0 || reorder.isPending}
                  onClick={() => move(i, -1)}
                >
                  <ArrowUp aria-hidden="true" className="size-4" />
                </Button>
                <Button
                  size="sm"
                  variant="ghost"
                  aria-label={`Move ${s.name} down`}
                  disabled={i === list.length - 1 || reorder.isPending}
                  onClick={() => move(i, 1)}
                >
                  <ArrowDown aria-hidden="true" className="size-4" />
                </Button>
                <Button
                  size="sm"
                  variant="ghost"
                  aria-label={`Delete ${s.name}`}
                  title={s.topics > 0 ? 'Delete its topics first, or turn it off' : undefined}
                  disabled={s.topics > 0}
                  loading={remove.isPending && remove.variables?.id === s.id}
                  onClick={() => {
                    setNotice(null);
                    remove.mutate(s);
                  }}
                >
                  <Trash2 aria-hidden="true" className="size-4" />
                </Button>
              </div>
            </li>
          ))}
        </ol>
      )}
      {sections.data.missingDefaults.length > 0 && (
        <div>
          <Button variant="secondary" loading={defaults.isPending} onClick={() => defaults.mutate()}>
            Add the missing default sections ({sections.data.missingDefaults.length})
          </Button>
        </div>
      )}
      {dialog && (
        <SectionDialog
          categoryId={categoryId}
          catalog={sections.data}
          section={dialog.section}
          onClose={() => setDialog(null)}
          onSaved={(s) => {
            setDialog(null);
            setNotice(`“${s.name}” saved.`);
            refresh();
          }}
        />
      )}
    </Card>
  );
}

function SectionDialog({
  categoryId,
  catalog,
  section,
  onClose,
  onSaved,
}: {
  categoryId: string;
  catalog: CategorySections;
  section: Section | null;
  onClose: () => void;
  onSaved: (s: Section) => void;
}) {
  const [name, setName] = useState(section?.name ?? '');
  const [key, setKey] = useState(section?.key ?? '');
  const [description, setDescription] = useState(section?.description ?? '');
  const [icon, setIcon] = useState(section?.iconKey ?? 'book-open');
  const [enabled, setEnabled] = useState(section?.enabled ?? true);
  const [visible, setVisible] = useState(section?.studentVisible ?? true);
  const [types, setTypes] = useState<string[]>(section?.contentTypes ?? catalog.blockTypes.map((b) => b.key));
  const [tried, setTried] = useState(false);
  const save = useMutation({
    mutationFn: () => {
      const input = {
        name: name.trim(),
        description: description.trim() || null,
        iconKey: icon,
        enabled,
        studentVisible: visible,
        contentTypes: types,
      };
      return section
        ? updateSection(section.id, { ...input, version: section.version })
        : createSection(categoryId, { ...input, key: key.trim() || null });
    },
    onSuccess: onSaved,
  });
  const errors = {
    name: name.trim() === '' ? 'Enter a name.' : undefined,
    key:
      !section && key.trim() !== '' && (!KEY.test(key.trim()) || key.trim().length > 40)
        ? 'Use lower-case letters, digits and hyphens.'
        : undefined,
    types: types.length === 0 ? 'Allow at least one kind of block.' : undefined,
  };
  const onSubmit = (e: FormEvent) => {
    e.preventDefault();
    setTried(true);
    if (!errors.name && !errors.key && !errors.types) save.mutate();
  };

  return (
    <Dialog
      open
      onClose={onClose}
      title={section ? `Edit ${section.name}` : 'Add a section'}
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" form="section-form" loading={save.isPending}>
            Save
          </Button>
        </>
      }
    >
      <form id="section-form" onSubmit={onSubmit} className="flex flex-col gap-3" noValidate>
        <TextField
          label="Name"
          value={name}
          maxLength={60}
          error={tried ? errors.name : undefined}
          onChange={(e) => setName(e.target.value)}
        />
        {section ? (
          <p className="text-[13px] text-muted">
            Key: <span className="font-semibold">{section.key}</span>. It names the section’s prompts and can’t change.
          </p>
        ) : (
          <TextField
            label="Key (optional)"
            help="Names the section’s prompts and can’t change later. Left empty, it is made from the name."
            value={key}
            maxLength={40}
            error={tried ? errors.key : undefined}
            onChange={(e) => setKey(e.target.value)}
          />
        )}
        <TextField
          label="Description (optional)"
          value={description}
          maxLength={500}
          onChange={(e) => setDescription(e.target.value)}
        />
        <div className="flex items-end gap-2">
          <div className="flex-1">
            <SelectField label="Icon" value={icon} onChange={(e) => setIcon(e.target.value)}>
              {catalog.icons.map((i) => (
                <option key={i} value={i}>
                  {i.replace(/-/g, ' ')}
                </option>
              ))}
            </SelectField>
          </div>
          <span className="mb-2.5 rounded-md border border-border p-2">
            <SectionIcon iconKey={icon} className="size-5 text-primary" />
          </span>
        </div>
        <CheckboxField
          label="On"
          help="When off, the section is hidden everywhere in this category."
          checked={enabled}
          onChange={(e) => setEnabled(e.target.checked)}
        />
        <CheckboxField
          label="Students can see it"
          help="Turn off for a working section only admins see."
          checked={visible}
          onChange={(e) => setVisible(e.target.checked)}
        />
        <fieldset className="flex flex-col gap-2" aria-describedby={tried && errors.types ? 'section-types-error' : undefined}>
          <legend className="text-sm font-semibold">Blocks its pages may use</legend>
          <div className="grid gap-1 sm:grid-cols-2">
            {catalog.blockTypes.map((b) => (
              <CheckboxField
                key={b.key}
                label={b.label}
                checked={types.includes(b.key)}
                onChange={(e) =>
                  setTypes(
                    e.target.checked
                      ? catalog.blockTypes.map((o) => o.key).filter((k) => k === b.key || types.includes(k))
                      : types.filter((k) => k !== b.key),
                  )
                }
              />
            ))}
          </div>
          {tried && errors.types && (
            <p id="section-types-error" className="text-sm text-danger-ink">
              {errors.types}
            </p>
          )}
        </fieldset>
        {save.isError && (
          <Alert tone="error" title="The section wasn’t saved">
            <p>{message(save.error)}</p>
          </Alert>
        )}
      </form>
    </Dialog>
  );
}
