import { SelectField } from '@/components/ui';
import { SCOPE_NAMES, SCOPES, useScopeTargets, type ScopeLevel } from './promptsApi';

/** Scope level and, where it needs one, what it points at. Only levels narrower than {@code above} are offered. */
export function ScopeFields({
  categoryId,
  scope,
  target,
  above,
  onScope,
  onTarget,
  error,
}: {
  categoryId: string;
  scope: ScopeLevel;
  target: string;
  above?: ScopeLevel;
  onScope: (s: ScopeLevel) => void;
  onTarget: (t: string) => void;
  error: string | undefined;
}) {
  const targets = useScopeTargets(categoryId);
  const levels = SCOPES.filter((s) => above === undefined || SCOPES.indexOf(s) > SCOPES.indexOf(above));
  const needsTarget = scope !== 'GLOBAL' && scope !== 'CATEGORY';
  const options = targets.options(scope);
  return (
    <div className="grid gap-3 sm:grid-cols-2">
      <SelectField
        label="Applies to"
        value={scope}
        onChange={(e) => {
          onScope(e.target.value as ScopeLevel);
          onTarget('');
        }}
      >
        {levels.map((s) => (
          <option key={s} value={s}>
            {SCOPE_NAMES[s]}
          </option>
        ))}
      </SelectField>
      {needsTarget && (
        <div className="flex flex-col gap-1">
          <SelectField
            label={`Which ${SCOPE_NAMES[scope].toLowerCase()}`}
            value={target}
            aria-invalid={error ? true : undefined}
            onChange={(e) => onTarget(e.target.value)}
          >
            <option value="">Choose…</option>
            {options.map((o) => (
              <option key={o.value} value={o.value}>
                {o.label}
              </option>
            ))}
          </SelectField>
          {error && <p className="text-sm text-danger-ink">{error}</p>}
        </div>
      )}
    </div>
  );
}
