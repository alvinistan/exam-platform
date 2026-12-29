import { useId, useState, type ReactNode } from 'react';
import { useMutation } from '@tanstack/react-query';
import { Check, Copy } from 'lucide-react';
import { Alert, Badge, Button, Card, Dialog, TextAreaField, TextField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';

const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

export type Values = Record<string, string | boolean>;

export interface FormTools {
  text: (name: string) => string;
  on: (name: string) => boolean;
  set: (name: string, value: string | boolean) => void;
  /** Props for a text box, with the server's message about it. */
  box: (name: string) => { value: string; error: string | undefined; onChange: (e: { target: { value: string } }) => void };
}

interface Props<T> {
  title: string;
  intro: ReactNode;
  badge: { on: boolean; label: string };
  /** What is there now; the secrets' boxes start empty. */
  initial: Values;
  savedAt: string | null;
  /** The saved secret can't be decrypted any more. */
  unreadable: boolean;
  save: (values: Values) => Promise<T>;
  /** Present when something is saved here that can be removed. */
  remove?: (() => Promise<T>) | undefined;
  removeText: string;
  onDone: (next: T) => void;
  /** Extra buttons, shown when nothing is waiting to be saved. */
  extra?: ReactNode;
  children: (tools: FormTools) => ReactNode;
}

/** One group of keys: its boxes, what is saved now, and saving or removing it. */
export function SettingForm<T>(props: Props<T>) {
  const { initial } = props;
  const [values, setValues] = useState(initial);
  const [confirm, setConfirm] = useState(false);
  const save = useMutation({ mutationFn: () => props.save(values), onSuccess: props.onDone });
  const remove = useMutation({
    mutationFn: async () => props.remove?.(),
    onSuccess: (next) => next !== undefined && props.onDone(next),
  });
  const fields = save.error instanceof ApiError ? (save.error.problem?.errors ?? []) : [];
  const shown = fields.filter((f) => f.field && f.field in values);
  const failure = remove.error ?? (shown.length === 0 ? save.error : null);
  const changed = Object.keys(values).some((k) => values[k] !== initial[k]);
  const set = (name: string, value: string | boolean) => {
    setValues((v) => ({ ...v, [name]: value }));
    if (save.isError) save.reset();
  };
  const text = (name: string) => String(values[name] ?? '');
  const titleId = useId();
  return (
    <Card className="flex flex-col gap-4 p-6">
      <div>
        <div className="flex flex-wrap items-center gap-3">
          <h2 id={titleId} className="text-lg font-bold">
            {props.title}
          </h2>
          <Badge tone={props.badge.on ? 'free' : 'neutral'}>{props.badge.label}</Badge>
        </div>
        <div className="mt-1 max-w-2xl text-[14px] text-muted">{props.intro}</div>
      </div>
      {props.unreadable && (
        <Alert tone="warning" title="The saved secret can’t be read any more">
          <p>The server’s encryption key changed. Enter the secret again and save.</p>
        </Alert>
      )}
      <form
        noValidate
        aria-labelledby={titleId}
        className="flex flex-col gap-4"
        onSubmit={(e) => {
          e.preventDefault();
          save.mutate();
        }}
      >
        {props.children({
          text,
          on: (name) => values[name] === true,
          set,
          box: (name) => ({
            value: text(name),
            error: shown.find((f) => f.field === name)?.message,
            onChange: (e) => set(name, e.target.value),
          }),
        })}
        {shown.length > 0 && (
          <Alert tone="error" title="Nothing was changed">
            <p>Look at the box marked above.</p>
          </Alert>
        )}
        {failure && (
          <Alert tone="error" title="Nothing was changed">
            <p>
              {failure instanceof ApiError
                ? (failure.problem?.errors?.[0]?.message ?? failure.problem?.detail ?? failure.message)
                : 'That didn’t work. Try again.'}
            </p>
          </Alert>
        )}
        <div className="flex flex-wrap items-center gap-3">
          <Button type="submit" loading={save.isPending} disabled={!changed && !props.unreadable}>
            Save
          </Button>
          {!changed && props.extra}
          {props.remove && (
            <Button variant="ghost" onClick={() => setConfirm(true)}>
              Remove
            </Button>
          )}
          {props.savedAt && !changed && (
            <p className="text-[13px] text-muted">Saved {dateTime.format(new Date(props.savedAt))}</p>
          )}
        </div>
      </form>
      <Dialog
        open={confirm}
        onClose={() => setConfirm(false)}
        title={`Remove: ${props.title}?`}
        description={props.removeText}
        footer={
          <>
            <Button variant="secondary" onClick={() => setConfirm(false)}>
              Keep them
            </Button>
            <Button
              variant="danger"
              loading={remove.isPending}
              onClick={() => remove.mutate(undefined, { onSettled: () => setConfirm(false) })}
            >
              Remove
            </Button>
          </>
        }
      />
    </Card>
  );
}

interface SecretProps extends ReturnType<FormTools['box']> {
  label: string;
  help: string;
  hint: string | null;
  lines?: number;
}

/** A box for a secret: always empty at first, saying which one is saved. */
export function SecretBox({ label, help, hint, lines, ...box }: SecretProps) {
  const text = hint === null ? help : `Saved${hint && `, ending …${hint}`}. Leave empty to keep it.`;
  const common = { label, help: text, autoComplete: 'off', spellCheck: false, ...box };
  return lines ? <TextAreaField rows={lines} className="font-mono text-[13px]" {...common} /> : <TextField type="password" {...common} />;
}

/** An address to copy into Google's, Apple's or PayHere's own pages. */
export function CopyLine({ label, value }: { label: string; value: string }) {
  const [copied, setCopied] = useState(false);
  return (
    <div className="flex flex-col gap-1">
      <p className="text-sm font-semibold">{label}</p>
      <div className="flex min-w-0 items-center gap-2">
        <code className="min-w-0 flex-1 rounded-md border border-border bg-surface-2 px-3 py-2 text-[13px] break-all select-all">
          {value}
        </code>
        <Button
          size="sm"
          variant="secondary"
          aria-label={`Copy: ${label}`}
          onClick={() =>
            void navigator.clipboard.writeText(value).then(
              () => setCopied(true),
              () => setCopied(false),
            )
          }
        >
          {copied ? <Check aria-hidden="true" className="size-4" /> : <Copy aria-hidden="true" className="size-4" />}
          {copied ? 'Copied' : 'Copy'}
        </Button>
      </div>
    </div>
  );
}
