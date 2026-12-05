import { CheckboxField, SelectField } from '@/components/ui';
import type { LearningScope } from '@/features/billing/api';
import { useAdminCategories } from '@/features/admin/catalog/api';
import { useLearningSettingsList } from '@/features/admin/learning/api';

/**
 * Whether a plan also opens the Learn area's paid chapters (Learning Phase 5). The first chapter of each subject is
 * free to every signed-in student whatever this says. Plans made before this field existed open none.
 */
export function LearningFields({
  scope,
  categoryIds,
  error,
  onScope,
  onCategories,
}: {
  scope: LearningScope;
  categoryIds: string[];
  error: string | undefined;
  onScope: (v: LearningScope) => void;
  onCategories: (v: string[]) => void;
}) {
  const settings = useLearningSettingsList();
  const categories = useAdminCategories();
  const withLearning = (settings.data ?? [])
    .map((s) => ({ id: s.categoryId, name: categories.data?.find((c) => c.id === s.categoryId)?.name ?? 'Category' }))
    .sort((a, b) => a.name.localeCompare(b.name));
  // keep categories chosen before, even if Learning was turned off for them since
  const listed = [
    ...withLearning,
    ...categoryIds
      .filter((id) => !withLearning.some((c) => c.id === id))
      .map((id) => ({
        id,
        name: categories.data?.find((c) => c.id === id)?.name ?? 'A category without Learning',
      })),
  ];

  return (
    <fieldset className="flex flex-col gap-3 rounded-md border border-border p-4">
      <legend className="px-1 text-sm font-semibold">Learning (lessons)</legend>
      <p className="text-[13px] text-muted">The first chapter of each subject is free to every signed-in student anyway.</p>
      <SelectField label="Paid chapters this plan opens" value={scope} onChange={(e) => onScope(e.target.value as LearningScope)}>
        <option value="NONE">None: exams only</option>
        <option value="ALL">Every category</option>
        <option value="CATEGORIES">Chosen categories</option>
      </SelectField>
      {scope === 'CATEGORIES' && (
        <div className="flex flex-col gap-1" aria-describedby={error ? 'learning-categories-error' : undefined}>
          {listed.length === 0 ? (
            <p className="text-muted">No category uses Learning yet (Admin → Learning).</p>
          ) : (
            listed.map((c) => (
              <CheckboxField
                key={c.id}
                label={c.name}
                checked={categoryIds.includes(c.id)}
                onChange={(e) =>
                  onCategories(e.target.checked ? [...categoryIds, c.id] : categoryIds.filter((id) => id !== c.id))
                }
              />
            ))
          )}
          {error && (
            <p id="learning-categories-error" className="text-sm text-danger-ink">
              {error}
            </p>
          )}
        </div>
      )}
    </fieldset>
  );
}
