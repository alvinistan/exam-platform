import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ArrowDown, ArrowUp } from 'lucide-react';
import { Alert, Badge, Button, Dialog, ErrorState, SelectField, Skeleton, TextField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { SectionIcon } from '@/features/learning/SectionIcon';
import { saveOverrides, sectionKeys, useItemSections, type ItemSection, type ItemSections } from './sectionsApi';

type Shown = 'inherit' | 'on' | 'off';

interface Row {
  section: ItemSection;
  shown: Shown;
  name: string;
}

/**
 * How the sections look for one tree item and everything inside it. Anything left on "Same as above" follows the
 * category and the items above, so later changes there still reach this item.
 */
export function SectionOverridesDialog({
  nodeId,
  title,
  onClose,
  onSaved,
}: {
  nodeId: string;
  title: string;
  onClose: () => void;
  onSaved: () => void;
}) {
  const item = useItemSections(nodeId);
  return (
    <Dialog
      open
      onClose={onClose}
      title={`Sections in “${title}”`}
      description="Changes here apply to this item and everything inside it."
    >
      {item.isPending ? (
        <Skeleton className="h-40 w-full" />
      ) : item.isError ? (
        <ErrorState title="We couldn’t load the sections" onRetry={() => void item.refetch()} />
      ) : (
        <OverridesForm item={item.data} onClose={onClose} onSaved={onSaved} />
      )}
    </Dialog>
  );
}

export function OverridesForm({ item, onClose, onSaved }: { item: ItemSections; onClose: () => void; onSaved: () => void }) {
  const queryClient = useQueryClient();
  const [rows, setRows] = useState<Row[]>(() =>
    item.sections.map((s) => ({
      section: s,
      shown: s.own?.enabled == null ? 'inherit' : s.own.enabled ? 'on' : 'off',
      name: s.own?.name ?? '',
    })),
  );
  // keep: this item's own order (if any) stays; custom: the order on screen; inherit: the order from above
  const [order, setOrder] = useState<'keep' | 'custom' | 'inherit'>('keep');
  const hasOwnOrder = item.sections.some((s) => s.own?.position != null);
  const save = useMutation({
    mutationFn: () =>
      saveOverrides(
        item.nodeId,
        rows.map((r, i) => ({
          sectionId: r.section.sectionId,
          enabled: r.shown === 'inherit' ? null : r.shown === 'on',
          name: r.name.trim() === '' ? null : r.name.trim(),
          position: order === 'custom' ? i : order === 'keep' ? (r.section.own?.position ?? null) : null,
        })),
      ),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: sectionKeys.all });
      onSaved();
    },
  });
  const update = (i: number, change: Partial<Row>) => setRows(rows.map((r, j) => (j === i ? { ...r, ...change } : r)));
  const move = (i: number, by: number) => {
    const next = [...rows];
    const [row] = next.splice(i, 1);
    next.splice(i + by, 0, row as Row);
    setRows(next);
    setOrder('custom');
  };
  const useInheritedOrder = () => {
    setRows([...rows].sort((a, b) => a.section.inherited.position - b.section.inherited.position));
    setOrder('inherit');
  };
  const nameError = rows.some((r) => r.name.trim().length > 60);

  return (
    <div className="flex flex-col gap-3">
      <ol className="flex flex-col gap-2" aria-label="Sections for this item">
        {rows.map((r, i) => {
          const s = r.section;
          const from = s.inheritedFrom ? ` (from “${s.inheritedFrom}”)` : ' (category)';
          return (
            <li key={s.sectionId} className="flex flex-col gap-2 rounded-md border border-border p-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span className="flex items-center gap-2 font-semibold">
                  <SectionIcon iconKey={s.iconKey} className="size-4 text-primary" />
                  {r.name.trim() || s.inherited.name}
                  {!s.categoryEnabled && <Badge tone="warning">Off for the whole category</Badge>}
                  {!s.studentVisible && <Badge tone="neutral">Admins only</Badge>}
                </span>
                <span className="flex gap-1">
                  <Button
                    size="sm"
                    variant="ghost"
                    aria-label={`Move ${s.inherited.name} up`}
                    disabled={i === 0}
                    onClick={() => move(i, -1)}
                  >
                    <ArrowUp aria-hidden="true" className="size-4" />
                  </Button>
                  <Button
                    size="sm"
                    variant="ghost"
                    aria-label={`Move ${s.inherited.name} down`}
                    disabled={i === rows.length - 1}
                    onClick={() => move(i, 1)}
                  >
                    <ArrowDown aria-hidden="true" className="size-4" />
                  </Button>
                </span>
              </div>
              <div className="grid gap-2 sm:grid-cols-2">
                <SelectField
                  label={`Show ${s.inherited.name}`}
                  value={r.shown}
                  disabled={!s.categoryEnabled}
                  onChange={(e) => update(i, { shown: e.target.value as Shown })}
                >
                  <option value="inherit">
                    Same as above: {s.inherited.enabled ? 'shown' : 'hidden'}
                    {from}
                  </option>
                  <option value="on">Shown</option>
                  <option value="off">Hidden</option>
                </SelectField>
                <TextField
                  label={`Name of ${s.inherited.name} here`}
                  placeholder={s.inherited.name}
                  help="Empty = same as above."
                  value={r.name}
                  maxLength={60}
                  onChange={(e) => update(i, { name: e.target.value })}
                />
              </div>
            </li>
          );
        })}
      </ol>
      <div className="flex flex-wrap items-center gap-2 text-[15px]">
        {order === 'custom' ? (
          <span>The order on screen will be saved for this item.</span>
        ) : order === 'inherit' || !hasOwnOrder ? (
          <span className="text-muted">The order comes from above.</span>
        ) : (
          <span>This item has its own order.</span>
        )}
        {(order === 'custom' || (order === 'keep' && hasOwnOrder)) && (
          <Button size="sm" variant="secondary" onClick={useInheritedOrder}>
            Use the order from above
          </Button>
        )}
      </div>
      {nameError && (
        <Alert tone="error" title="A name is too long">
          <p>Names have at most 60 characters.</p>
        </Alert>
      )}
      {save.isError && (
        <Alert tone="error" title="The sections weren’t saved">
          <p>{save.error instanceof ApiError ? save.error.message : 'Please try again.'}</p>
        </Alert>
      )}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>
          Cancel
        </Button>
        <Button loading={save.isPending} disabled={nameError} onClick={() => save.mutate()}>
          Save
        </Button>
      </div>
    </div>
  );
}
