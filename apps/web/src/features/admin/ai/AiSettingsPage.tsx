import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { CircleCheck, CircleDashed, KeyRound, ListPlus, Pencil, Plus, Save } from 'lucide-react';
import { Alert, Badge, Button, Card, CheckboxField, Dialog, ErrorState, SelectField, Skeleton, TextField } from '@/components/ui';
import type { BadgeTone } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import {
  PROVIDERS,
  SCOPES,
  TASKS,
  addModel,
  aiKeys,
  chooseModel,
  money,
  providerLabel,
  removeProviderKey,
  saveProviderKey,
  setBudget,
  taskLabel,
  updateModel,
  useBudgets,
  useModels,
  useProviderModels,
  useProviders,
  useTasks,
  useUsage,
  type AiModel,
  type Budget,
  type ModelInput,
  type Provider,
  type ProviderStatus,
  type TaskSetting,
  type UsageStatus,
} from './api';

const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

const message = (e: unknown) =>
  e instanceof ApiError ? (e.problem?.errors?.[0]?.message ?? e.problem?.detail ?? e.message) : 'That didn’t work. Try again.';

/**
 * AI settings (AI extension Phase 5, ADR-019, ADR-023): the providers' keys, the models the platform may use and their
 * prices, which model does each task, the spending limits, and every call made.
 */
export function AiSettingsPage() {
  return (
    <div className="flex flex-col gap-6">
      <div>
        <h1 className="text-2xl font-extrabold tracking-tight">AI settings</h1>
        <p className="max-w-2xl text-muted">
          Choose which AI models the platform may use and how much it may spend. Paid models are blocked until a budget above $0
          is set. Free models are never stopped by the budget, and no task ever switches to another model by itself.
        </p>
      </div>
      <ProvidersCard />
      <BudgetsCard />
      <TasksCard />
      <ModelsCard />
      <UsageCard />
    </div>
  );
}

function ProvidersCard() {
  const providers = useProviders();
  const [editing, setEditing] = useState<ProviderStatus | null>(null);
  return (
    <Card className="flex flex-col gap-4 p-6">
      <div>
        <h2 className="text-lg font-bold">Providers</h2>
        <p className="text-[14px] text-muted">
          Add each provider’s API key here. It is checked with the provider, stored encrypted, and never shown again, only its
          last four characters. A key set on the server in <code>.env</code> is used when none is saved here.
        </p>
      </div>
      {providers.isPending ? (
        <Skeleton className="h-20" />
      ) : providers.isError ? (
        <ErrorState onRetry={() => void providers.refetch()} />
      ) : (
        <ul className="grid gap-3 sm:grid-cols-3" aria-label="Providers">
          {providers.data.map((p) => (
            <li key={p.provider} className="flex min-w-0 flex-col gap-3 rounded-md border border-border p-4">
              <div className="flex min-w-0 items-start gap-3">
                {p.configured ? (
                  <CircleCheck aria-hidden="true" className="mt-0.5 size-5 flex-none text-success" />
                ) : (
                  <CircleDashed aria-hidden="true" className="mt-0.5 size-5 flex-none text-muted" />
                )}
                <div className="min-w-0">
                  <p className="font-semibold">{p.name}</p>
                  <p className="text-[13px] text-muted">{keyLabel(p)}</p>
                  {p.configured && <p className="truncate text-[12.5px] text-subtle">{p.baseUrl}</p>}
                </div>
              </div>
              {p.unreadable && (
                <p className="text-[13px] font-semibold text-warning-ink">The saved key can’t be read any more. Save it again.</p>
              )}
              <div>
                <Button
                  size="sm"
                  variant="secondary"
                  aria-label={`${p.keySource === 'SAVED' ? 'Change' : 'Add'} the key: ${p.name}`}
                  onClick={() => setEditing(p)}
                >
                  <KeyRound aria-hidden="true" className="size-4" />
                  {p.keySource === 'SAVED' ? 'Change' : 'Add'} the key
                </Button>
              </div>
            </li>
          ))}
        </ul>
      )}
      {editing && <KeyDialog provider={editing} onClose={() => setEditing(null)} />}
    </Card>
  );
}

function keyLabel(p: ProviderStatus) {
  if (p.keySource === 'SAVED') {
    const when = p.keyUpdatedAt ? `, ${dateTime.format(new Date(p.keyUpdatedAt))}` : '';
    return `Key saved here (…${p.keyHint ?? ''}${when})`;
  }
  if (p.keySource === 'ENVIRONMENT') return 'Key set in the server’s .env';
  return 'No key';
}

function KeyDialog({ provider, onClose }: { provider: ProviderStatus; onClose: () => void }) {
  const queryClient = useQueryClient();
  const compatible = provider.provider === 'COMPATIBLE';
  const [apiKey, setApiKey] = useState('');
  const [baseUrl, setBaseUrl] = useState(compatible ? provider.baseUrl : '');
  const [name, setName] = useState(compatible ? provider.name : '');
  const [test, setTest] = useState(true);
  const [tried, setTried] = useState(false);
  const done = () => {
    void queryClient.invalidateQueries({ queryKey: aiKeys.all });
    onClose();
  };
  const save = useMutation({
    mutationFn: () =>
      saveProviderKey(provider.provider, {
        apiKey: apiKey.trim(),
        baseUrl: compatible ? baseUrl.trim() || null : null,
        name: compatible ? name.trim() || null : null,
        test,
      }),
    onSuccess: done,
  });
  const remove = useMutation({ mutationFn: () => removeProviderKey(provider.provider), onSuccess: done });
  const keyError = apiKey.trim().length < 8 ? 'Paste the API key.' : undefined;
  const urlError = compatible && !/^https:\/\//.test(baseUrl.trim()) ? 'Enter an address starting with https://.' : undefined;
  return (
    <Dialog
      open
      onClose={onClose}
      title={`${provider.name} API key`}
      description="The key is checked with the provider, then stored encrypted. It is never shown again."
      footer={
        <>
          {provider.keySource === 'SAVED' && (
            <Button variant="ghost" loading={remove.isPending} onClick={() => remove.mutate()} className="mr-auto">
              Remove the saved key
            </Button>
          )}
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" form="provider-key" loading={save.isPending} onClick={() => setTried(true)}>
            Save the key
          </Button>
        </>
      }
    >
      <form
        id="provider-key"
        className="flex flex-col gap-3"
        onSubmit={(e) => {
          e.preventDefault();
          setTried(true);
          if (!keyError && !urlError) save.mutate();
        }}
      >
        <TextField
          label="API key"
          type="password"
          autoComplete="off"
          spellCheck={false}
          value={apiKey}
          error={tried ? keyError : undefined}
          {...(provider.keySource === 'SAVED' ? { help: `Replaces the saved key ending …${provider.keyHint ?? ''}.` } : {})}
          onChange={(e) => setApiKey(e.target.value)}
        />
        {compatible && (
          <>
            <TextField
              label="API address"
              value={baseUrl}
              placeholder="https://openrouter.ai/api/v1"
              error={tried ? urlError : undefined}
              onChange={(e) => setBaseUrl(e.target.value)}
            />
            <TextField label="Name shown here" value={name} maxLength={80} onChange={(e) => setName(e.target.value)} />
          </>
        )}
        <CheckboxField
          label="Check the key with the provider first"
          help="Off: saved without checking, for example while the provider is down."
          checked={test}
          onChange={(e) => setTest(e.target.checked)}
        />
        {(save.isError || remove.isError) && (
          <Alert tone="error" title="Nothing was changed">
            <p>{message(save.error ?? remove.error)}</p>
          </Alert>
        )}
      </form>
    </Dialog>
  );
}

function BudgetsCard() {
  const budgets = useBudgets();
  return (
    <Card className="flex flex-col gap-4 p-6">
      <div>
        <h2 className="text-lg font-bold">Budget</h2>
        <p className="text-[14px] text-muted">
          In US dollars. Every paid call is estimated before it is sent and stopped if it would pass a limit. Costs shown are
          estimates from the prices below; the provider’s bill is the final figure.
        </p>
      </div>
      {budgets.isPending ? (
        <Skeleton className="h-24" />
      ) : budgets.isError ? (
        <ErrorState onRetry={() => void budgets.refetch()} />
      ) : (
        <>
          {budgets.data.find((b) => b.scope === 'MONTH')?.limitUsd === 0 && (
            <Alert tone="warning" title="Paid AI calls are blocked">
              <p>The monthly budget is $0. Only models marked free can be used until you set a budget.</p>
            </Alert>
          )}
          <div className="grid gap-4 sm:grid-cols-3">
            {SCOPES.flatMap((sc) => budgets.data.filter((b) => b.scope === sc.value)).map((b) => (
              <BudgetForm key={`${b.scope}-${b.version}`} budget={b} />
            ))}
          </div>
        </>
      )}
    </Card>
  );
}

function BudgetForm({ budget }: { budget: Budget }) {
  const queryClient = useQueryClient();
  const scope = SCOPES.find((s) => s.value === budget.scope);
  const [value, setValue] = useState(String(budget.limitUsd));
  const [error, setError] = useState<string>();
  const save = useMutation({
    mutationFn: (n: number) => setBudget(budget, n),
    onSuccess: (next) => queryClient.setQueryData(aiKeys.budgets(), next),
    onError: (e) => setError(message(e)),
  });
  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    const n = Number(value);
    if (value.trim() === '' || !Number.isFinite(n) || n < 0 || n > 100000) {
      setError('Enter an amount from 0 to 100,000.');
      return;
    }
    setError(undefined);
    save.mutate(n);
  };
  return (
    <form onSubmit={submit} className="flex flex-col gap-2 rounded-md border border-border p-4" noValidate>
      <TextField
        label={`${scope?.label ?? budget.scope} (USD)`}
        help={scope?.help ?? ''}
        inputMode="decimal"
        value={value}
        onChange={(e) => setValue(e.target.value)}
        error={error}
      />
      {budget.spentUsd !== null && (
        <p className="text-[13px] text-ink-2">
          Spent {budget.scope === 'MONTH' ? 'this month' : 'today'}: <strong>{money(budget.spentUsd)}</strong>
        </p>
      )}
      <Button type="submit" size="sm" variant="secondary" loading={save.isPending} disabled={value === String(budget.limitUsd)}>
        <Save aria-hidden="true" className="size-4" /> Save
      </Button>
    </form>
  );
}

function TasksCard() {
  const tasks = useTasks();
  const models = useModels();
  const providers = useProviders();
  return (
    <Card className="flex flex-col gap-4 p-6">
      <div>
        <h2 className="text-lg font-bold">Model for each task</h2>
        <p className="text-[14px] text-muted">
          Changing a model here takes effect on the next call. Checking questions must use a different provider from writing them,
          so one model never checks its own work.
        </p>
      </div>
      {tasks.isPending || models.isPending ? (
        <Skeleton className="h-40" />
      ) : tasks.isError || models.isError ? (
        <ErrorState onRetry={() => void Promise.all([tasks.refetch(), models.refetch()])} />
      ) : (
        <ul className="flex flex-col divide-y divide-border" aria-label="Tasks">
          {TASKS.map((t) => {
            const setting = tasks.data.find((x) => x.task === t.value);
            return setting ? (
              <TaskRow
                key={`${t.value}-${setting.version}`}
                setting={setting}
                models={models.data}
                configured={(p) => providers.data?.find((x) => x.provider === p)?.configured ?? false}
              />
            ) : null;
          })}
        </ul>
      )}
    </Card>
  );
}

function TaskRow({
  setting,
  models,
  configured,
}: {
  setting: TaskSetting;
  models: AiModel[];
  configured: (p: Provider) => boolean;
}) {
  const queryClient = useQueryClient();
  const info = TASKS.find((t) => t.value === setting.task);
  const [modelId, setModelId] = useState(setting.modelId ?? '');
  const [same, setSame] = useState(setting.allowSameProvider);
  const [error, setError] = useState<string>();
  const [saved, setSaved] = useState(false);
  const fits = models.filter((m) => m.enabled && (setting.task === 'EMBEDDING' ? m.forEmbedding : m.forText));
  const save = useMutation({
    mutationFn: () => chooseModel(setting, modelId || null, setting.task === 'VALIDATION' && same),
    onSuccess: (next) => {
      queryClient.setQueryData(aiKeys.tasks(), next);
      setSaved(true);
    },
    onError: (e) => setError(message(e)),
  });
  const changed = modelId !== (setting.modelId ?? '') || same !== setting.allowSameProvider;
  const chosen = models.find((m) => m.id === modelId);
  return (
    <li className="flex flex-col gap-3 py-4 first:pt-0 last:pb-0 md:flex-row md:items-end">
      <div className="flex-1">
        <SelectField
          label={info?.label ?? setting.task}
          value={modelId}
          onChange={(e) => {
            setModelId(e.target.value);
            setError(undefined);
            setSaved(false);
          }}
        >
          <option value="">Not set</option>
          {fits.map((m) => (
            <option key={m.id} value={m.id}>
              {m.displayName} · {providerLabel(m.provider)}
              {m.free ? ' · free' : ''}
            </option>
          ))}
        </SelectField>
        <p className="mt-1 text-[13px] text-muted">{info?.help}</p>
        {chosen && !configured(chosen.provider) && (
          <p className="mt-1 text-[13px] text-warning-ink">
            The {providerLabel(chosen.provider)} key isn’t set. Add it under Providers.
          </p>
        )}
        {setting.task === 'EMBEDDING' && setting.modelId && changed && (
          <p className="mt-1 text-[13px] text-warning-ink">
            A new embedding model means every approved material needs new embeddings before meaning search works again.
          </p>
        )}
        {setting.task === 'VALIDATION' && (
          <CheckboxField
            className="mt-2"
            label="Allow the same provider as writing questions"
            help="Not recommended. The checking report will say so."
            checked={same}
            onChange={(e) => {
              setSame(e.target.checked);
              setSaved(false);
            }}
          />
        )}
        {error && (
          <p role="alert" className="mt-1 text-[13px] text-danger-ink">
            {error}
          </p>
        )}
        {saved && !changed && (
          <p role="status" className="mt-1 text-[13px] text-success-ink">
            Saved.
          </p>
        )}
      </div>
      <Button variant="secondary" size="sm" disabled={!changed} loading={save.isPending} onClick={() => save.mutate()}>
        <Save aria-hidden="true" className="size-4" /> Save
      </Button>
    </li>
  );
}

function ModelsCard() {
  const models = useModels();
  const [editing, setEditing] = useState<AiModel | 'new' | null>(null);
  const [notice, setNotice] = useState<string>();
  const price = (m: AiModel) =>
    m.free
      ? 'Free'
      : [
          m.inputPricePerMtok !== null ? `${money(m.inputPricePerMtok)} in` : null,
          m.forText && m.outputPricePerMtok !== null ? `${money(m.outputPricePerMtok)} out` : null,
        ]
          .filter(Boolean)
          .join(' · ');
  return (
    <Card className="flex flex-col gap-4 p-6">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h2 className="text-lg font-bold">Models</h2>
          <p className="text-[14px] text-muted">Prices are per million tokens, as the provider publishes them.</p>
        </div>
        <Button onClick={() => setEditing('new')}>
          <Plus aria-hidden="true" className="size-4" /> Add a model
        </Button>
      </div>
      {notice && <Alert tone="success" title={notice} />}
      {models.isPending ? (
        <Skeleton className="h-24" />
      ) : models.isError ? (
        <ErrorState onRetry={() => void models.refetch()} />
      ) : models.data.length === 0 ? (
        <p className="text-ink-2">No models yet. Add one to use AI for a task.</p>
      ) : (
        <div className="overflow-x-auto">
          <table className="w-full text-left text-[14.5px]">
            <caption className="sr-only">Models</caption>
            <thead>
              <tr className="border-b border-border text-[12.5px] font-bold tracking-wider text-muted uppercase">
                <th scope="col" className="py-2 pr-4">
                  Model
                </th>
                <th scope="col" className="py-2 pr-4">
                  Provider
                </th>
                <th scope="col" className="py-2 pr-4">
                  For
                </th>
                <th scope="col" className="py-2 pr-4">
                  Price
                </th>
                <th scope="col" className="py-2">
                  <span className="sr-only">Actions</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {models.data.map((m) => (
                <tr key={m.id} className="border-b border-border last:border-0">
                  <td className="py-3 pr-4">
                    <p className="font-semibold">{m.displayName}</p>
                    <p className="text-[13px] text-muted">{m.model}</p>
                  </td>
                  <td className="py-3 pr-4">{providerLabel(m.provider)}</td>
                  <td className="py-3 pr-4">
                    <div className="flex flex-wrap gap-1">
                      {m.forEmbedding && <Badge>Embeddings</Badge>}
                      {m.forText && <Badge>Text</Badge>}
                      {!m.enabled && <Badge tone="warning">Off</Badge>}
                    </div>
                  </td>
                  <td className="py-3 pr-4 tabular-nums">{price(m)}</td>
                  <td className="py-3 text-right">
                    <Button variant="ghost" size="sm" aria-label={`Edit ${m.displayName}`} onClick={() => setEditing(m)}>
                      <Pencil aria-hidden="true" className="size-4" /> Edit
                    </Button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {editing && (
        <ModelDialog
          key={editing === 'new' ? 'new' : `${editing.id}-${editing.version}`}
          model={editing === 'new' ? null : editing}
          onClose={() => setEditing(null)}
          onSaved={(m, created) => {
            setEditing(null);
            setNotice(created ? `“${m.displayName}” added.` : `“${m.displayName}” saved.`);
          }}
        />
      )}
    </Card>
  );
}

type Errors = Partial<Record<keyof ModelInput, string>>;

function ModelDialog({
  model,
  onClose,
  onSaved,
}: {
  model: AiModel | null;
  onClose: () => void;
  onSaved: (m: AiModel, created: boolean) => void;
}) {
  const queryClient = useQueryClient();
  const providers = useProviders();
  const [f, setF] = useState({
    provider: model?.provider ?? ('OPENAI' as Provider),
    model: model?.model ?? '',
    displayName: model?.displayName ?? '',
    forEmbedding: model?.forEmbedding ?? false,
    forText: model?.forText ?? true,
    free: model?.free ?? false,
    inputPrice: model?.inputPricePerMtok?.toString() ?? '',
    outputPrice: model?.outputPricePerMtok?.toString() ?? '',
    enabled: model?.enabled ?? true,
    notes: model?.notes ?? '',
  });
  const [errors, setErrors] = useState<Errors>({});
  const [error, setError] = useState<string>();
  const [showList, setShowList] = useState(false);
  const configured = providers.data?.find((p) => p.provider === f.provider)?.configured ?? false;
  const list = useProviderModels(f.provider, showList && configured);
  const set = (change: Partial<typeof f>) => setF((x) => ({ ...x, ...change }));

  const save = useMutation({
    mutationFn: (input: ModelInput) => (model ? updateModel(model, input) : addModel(input)),
    onSuccess: (m) => {
      void queryClient.invalidateQueries({ queryKey: aiKeys.all });
      onSaved(m, !model);
    },
    onError: (e) => {
      if (e instanceof ApiError && e.problem?.errors?.length) {
        setErrors(Object.fromEntries(e.problem.errors.map((x) => [x.field, x.message])) as Errors);
      }
      setError(message(e));
    },
  });

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    const next: Errors = {};
    const price = (s: string) => (s.trim() === '' ? null : Number(s));
    const inPrice = price(f.inputPrice);
    const outPrice = price(f.outputPrice);
    if (!/^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$/.test(f.model.trim()))
      next.model = 'Use the model ID exactly as the provider gives it.';
    if (!f.displayName.trim()) next.displayName = 'Enter a name.';
    if (!f.forEmbedding && !f.forText) next.forText = 'Choose what the model is for.';
    if (inPrice !== null && (!Number.isFinite(inPrice) || inPrice < 0)) next.inputPricePerMtok = 'Enter a price of 0 or more.';
    if (outPrice !== null && (!Number.isFinite(outPrice) || outPrice < 0))
      next.outputPricePerMtok = 'Enter a price of 0 or more.';
    if (!f.free && inPrice === null) next.inputPricePerMtok = 'Enter the input price, or mark the model free.';
    if (!f.free && f.forText && outPrice === null) next.outputPricePerMtok = 'Enter the output price, or mark the model free.';
    setErrors(next);
    setError(undefined);
    if (Object.keys(next).length > 0) return;
    save.mutate({
      provider: f.provider,
      model: f.model.trim(),
      displayName: f.displayName.trim(),
      forEmbedding: f.forEmbedding,
      forText: f.forText,
      free: f.free,
      inputPricePerMtok: inPrice,
      outputPricePerMtok: f.forText ? outPrice : null,
      enabled: f.enabled,
      notes: f.notes.trim() || null,
    });
  };

  return (
    <Dialog
      open
      onClose={onClose}
      title={model ? `Edit ${model.displayName}` : 'Add a model'}
      description="Use the model ID exactly as the provider shows it. Check the provider’s price page for current prices."
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" form="model-form" loading={save.isPending}>
            Save model
          </Button>
        </>
      }
    >
      <form id="model-form" onSubmit={submit} className="flex flex-col gap-4" noValidate>
        {error && <Alert tone="error" title={error} />}
        <SelectField
          label="Provider"
          value={f.provider}
          onChange={(e) => {
            set({ provider: e.target.value as Provider });
            setShowList(false);
          }}
        >
          {PROVIDERS.map((p) => (
            <option key={p.value} value={p.value}>
              {p.label}
            </option>
          ))}
        </SelectField>
        <div className="flex flex-col gap-2">
          <TextField
            label="Model ID"
            value={f.model}
            onChange={(e) => set({ model: e.target.value })}
            error={errors.model}
            list={showList && list.data ? 'provider-models' : undefined}
            autoComplete="off"
          />
          {configured ? (
            <Button variant="ghost" size="sm" className="self-start" loading={list.isFetching} onClick={() => setShowList(true)}>
              <ListPlus aria-hidden="true" className="size-4" /> Show this provider’s models
            </Button>
          ) : (
            <p className="text-[13px] text-muted">This provider’s key isn’t set, so its list of models can’t be shown.</p>
          )}
          {list.isError && <p className="text-[13px] text-danger-ink">{message(list.error)}</p>}
          {showList && list.data && (
            <datalist id="provider-models">
              {list.data.map((id) => (
                <option key={id} value={id} />
              ))}
            </datalist>
          )}
          {showList && list.data && (
            <p className="text-[13px] text-muted">{list.data.length} models found. Start typing to pick one.</p>
          )}
        </div>
        <TextField
          label="Name shown here"
          value={f.displayName}
          onChange={(e) => set({ displayName: e.target.value })}
          error={errors.displayName}
        />
        <fieldset className="flex flex-col gap-2">
          <legend className="pb-1 text-sm font-semibold text-ink">Used for</legend>
          <CheckboxField
            label="Embeddings (meaning search)"
            help="Must be able to give 768 numbers per text."
            checked={f.forEmbedding}
            onChange={(e) => set({ forEmbedding: e.target.checked })}
          />
          <CheckboxField
            label="Text (writing, checking, reading papers)"
            checked={f.forText}
            onChange={(e) => set({ forText: e.target.checked })}
          />
          {errors.forText && <p className="text-[13px] text-danger-ink">{errors.forText}</p>}
        </fieldset>
        <CheckboxField
          label="Free model"
          help="No budget needed. If its free quota runs out, work waits; it never moves to a paid model."
          checked={f.free}
          onChange={(e) => set({ free: e.target.checked })}
        />
        {!f.free && (
          <div className="grid gap-4 sm:grid-cols-2">
            <TextField
              label="Input price (USD per million tokens)"
              inputMode="decimal"
              value={f.inputPrice}
              onChange={(e) => set({ inputPrice: e.target.value })}
              error={errors.inputPricePerMtok}
            />
            {f.forText && (
              <TextField
                label="Output price (USD per million tokens)"
                inputMode="decimal"
                value={f.outputPrice}
                onChange={(e) => set({ outputPrice: e.target.value })}
                error={errors.outputPricePerMtok}
              />
            )}
          </div>
        )}
        <CheckboxField label="Turned on" checked={f.enabled} onChange={(e) => set({ enabled: e.target.checked })} />
        <TextField label="Notes (optional)" value={f.notes} onChange={(e) => set({ notes: e.target.value })} />
      </form>
    </Dialog>
  );
}

const STATUS: Record<UsageStatus, { label: string; tone: BadgeTone }> = {
  RESERVED: { label: 'In progress', tone: 'primary' },
  SUCCEEDED: { label: 'Done', tone: 'free' },
  FAILED: { label: 'Failed', tone: 'danger' },
  BLOCKED: { label: 'Blocked', tone: 'warning' },
  UNKNOWN: { label: 'Unknown', tone: 'warning' },
  CACHED: { label: 'From cache (free)', tone: 'neutral' },
};

function UsageCard() {
  const [page, setPage] = useState(0);
  const usage = useUsage(page);
  return (
    <Card className="flex flex-col gap-4 p-6">
      <h2 className="text-lg font-bold">Usage</h2>
      {usage.isPending ? (
        <Skeleton className="h-32" />
      ) : usage.isError ? (
        <ErrorState onRetry={() => void usage.refetch()} />
      ) : (
        <>
          <dl className="grid grid-cols-2 gap-3 text-center sm:grid-cols-4">
            {[
              ['This month', money(usage.data.summary.monthUsd)],
              ['Today', money(usage.data.summary.todayUsd)],
              ['Calls this month', usage.data.summary.monthCalls],
              ['Blocked this month', usage.data.summary.monthBlocked],
            ].map(([label, value]) => (
              <div key={label as string} className="rounded-md bg-surface-2 px-3 py-3">
                <dt className="text-[13px] text-muted">{label}</dt>
                <dd className="text-xl font-extrabold tabular-nums">{value}</dd>
              </div>
            ))}
          </dl>
          {usage.data.items.length === 0 ? (
            <p className="text-ink-2">No AI calls yet.</p>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-left text-[14px]">
                <caption className="sr-only">AI calls, newest first</caption>
                <thead>
                  <tr className="border-b border-border text-[12.5px] font-bold tracking-wider text-muted uppercase">
                    <th scope="col" className="py-2 pr-3">
                      When
                    </th>
                    <th scope="col" className="py-2 pr-3">
                      Task
                    </th>
                    <th scope="col" className="py-2 pr-3">
                      Model
                    </th>
                    <th scope="col" className="py-2 pr-3">
                      Result
                    </th>
                    <th scope="col" className="py-2 pr-3 text-right">
                      Tokens in / out
                    </th>
                    <th scope="col" className="py-2 text-right">
                      Cost
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {usage.data.items.map((u) => (
                    <tr key={u.id} className="border-b border-border align-top last:border-0">
                      <td className="py-2.5 pr-3 whitespace-nowrap">{dateTime.format(new Date(u.createdAt))}</td>
                      <td className="py-2.5 pr-3">{taskLabel(u.task)}</td>
                      <td className="py-2.5 pr-3">
                        {u.model}
                        <span className="block text-[12.5px] text-muted">{providerLabel(u.provider)}</span>
                      </td>
                      <td className="py-2.5 pr-3">
                        <Badge tone={STATUS[u.status].tone}>{STATUS[u.status].label}</Badge>
                        {u.error && <span className="mt-1 block max-w-xs text-[12.5px] text-ink-2">{u.error}</span>}
                      </td>
                      <td className="py-2.5 pr-3 text-right tabular-nums">
                        {u.tokensIn.toLocaleString()} / {u.tokensOut.toLocaleString()}
                        {u.tokensEstimated && <span className="block text-[12px] text-muted">estimated</span>}
                      </td>
                      <td className="py-2.5 text-right tabular-nums">{money(u.costUsd)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          {usage.data.totalElements > usage.data.size && (
            <div className="flex items-center justify-end gap-2">
              <Button variant="secondary" size="sm" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>
                Newer
              </Button>
              <Button
                variant="secondary"
                size="sm"
                disabled={(page + 1) * usage.data.size >= usage.data.totalElements}
                onClick={() => setPage((p) => p + 1)}
              >
                Older
              </Button>
            </div>
          )}
        </>
      )}
    </Card>
  );
}
