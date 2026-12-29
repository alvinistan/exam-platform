import { useEffect, useId, useState, type ReactNode } from 'react';
import { Link, useBlocker } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ArrowRight, Check, CircleCheck, CircleX, Upload } from 'lucide-react';
import { BrandLockup } from '@/components/layout/Brand';
import { Alert, Badge, Button, Card, CheckboxField, Dialog, ErrorState, Skeleton, TextField } from '@/components/ui';
import { uploadImage } from '@/features/admin/questions/api';
import { appearanceKey, saveAppearance, useAppearanceQuery } from '@/features/appearance/api';
import { contrast, DEFAULT_APPEARANCE, isHex, MIN_CONTRAST, PRESETS, themeVars, type Appearance } from '@/features/appearance/theme';
import { ApiError } from '@/lib/api/problem';
import { cn } from '@/lib/cn';

const message = (error: unknown) => (error instanceof ApiError ? error.message : 'Please try again.');

/** Admin → Appearance: the site's colour, button shape, layouts and logo, tried in a preview before saving. */
export function AppearancePage() {
  const saved = useAppearanceQuery();
  const [savedVersion, setSavedVersion] = useState<number | null>(null);
  return (
    <div className="flex flex-col gap-5">
      <title>Appearance · Edubito</title>
      <div>
        <h1 className="text-2xl font-extrabold tracking-tight">Appearance</h1>
        <p className="text-muted">Change the site’s colours, layout and logo. Nothing changes for students until you save.</p>
      </div>
      {saved.isPending ? (
        <Skeleton className="h-96 w-full" />
      ) : saved.isError ? (
        <ErrorState title="We couldn’t load the appearance" onRetry={() => void saved.refetch()} />
      ) : (
        <AppearanceForm
          key={saved.data.version}
          saved={saved.data}
          justSaved={savedVersion === saved.data.version}
          onSaved={setSavedVersion}
        />
      )}
    </div>
  );
}

const fields = ['primaryColor', 'buttonShape', 'pageWidth', 'chapterLayout', 'homeLayout', 'logoKey', 'showName', 'homeColor', 'earlierStudents'] as const;

function AppearanceForm({ saved, justSaved, onSaved }: { saved: Appearance; justSaved: boolean; onSaved: (version: number) => void }) {
  const queryClient = useQueryClient();
  const [draft, setDraft] = useState(saved);
  const set = (change: Partial<Appearance>) => setDraft((d) => ({ ...d, ...change }));
  const dirty = fields.some((f) => draft[f] !== saved[f]);
  const validColor = isHex(draft.primaryColor);
  const ratio = validColor ? contrast(draft.primaryColor, '#ffffff') : 0;
  const readable = ratio >= MIN_CONTRAST;
  const homeReadable = draft.homeColor === null || (isHex(draft.homeColor) && contrast(draft.homeColor, '#ffffff') >= MIN_CONTRAST);

  const save = useMutation({
    mutationFn: () => {
      const { primaryColor, buttonShape, pageWidth, chapterLayout, homeLayout, logoKey, showName, homeColor, earlierStudents } = draft;
      return saveAppearance({ primaryColor, buttonShape, pageWidth, chapterLayout, homeLayout, logoKey, showName, homeColor, earlierStudents }, saved.version);
    },
    onSuccess: (next) => {
      onSaved(next.version);
      queryClient.setQueryData(appearanceKey, next);
    },
  });
  const upload = useMutation({
    mutationFn: uploadImage,
    onSuccess: (image) => set({ logoKey: image.key, logoUrl: image.url }),
  });

  const blocker = useBlocker(dirty && !save.isPending);
  useEffect(() => {
    if (!dirty) return;
    const warn = (e: BeforeUnloadEvent) => e.preventDefault();
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [dirty]);

  return (
    <div className="grid items-start gap-5 xl:grid-cols-[minmax(0,1fr)_340px]">
      <div className="flex min-w-0 flex-col gap-5">
        <Card className="flex flex-col gap-4 p-5">
          <fieldset className="flex flex-col gap-3">
            <legend className="mb-1 text-lg font-bold">Main colour</legend>
            <p className="text-[14.5px] text-muted">
              Used for buttons, links and highlights. The page background and borders follow it. Green, red and amber stay as they
              are, because they show right, wrong and warnings.
            </p>
            <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-3">
              {PRESETS.map((p) => (
                <label
                  key={p.color}
                  className="flex min-h-12 cursor-pointer items-center gap-2.5 rounded-md border border-border-strong px-3 py-2 text-[14.5px] font-semibold has-checked:border-ink has-checked:ring-1 has-checked:ring-ink has-focus-visible:shadow-[0_0_0_3px_#fff,0_0_0_5px_var(--color-info)]"
                >
                  <input
                    type="radio"
                    name="preset"
                    className="sr-only"
                    checked={draft.primaryColor.toLowerCase() === p.color}
                    onChange={() => set({ primaryColor: p.color })}
                  />
                  <span className="grid size-7 flex-none place-items-center rounded-full text-white" style={{ backgroundColor: p.color }}>
                    {draft.primaryColor.toLowerCase() === p.color && <Check aria-hidden="true" className="size-4" />}
                  </span>
                  {p.name}
                </label>
              ))}
            </div>
          </fieldset>
          <div className="flex flex-wrap items-end gap-3">
            <input
              type="color"
              aria-label="Pick your own colour"
              value={validColor ? draft.primaryColor.toLowerCase() : saved.primaryColor}
              onChange={(e) => set({ primaryColor: e.target.value })}
              className="h-11 w-14 cursor-pointer rounded-md border border-border-strong bg-surface p-1"
            />
            <div className="w-40">
              <TextField
                label="Your own colour"
                value={draft.primaryColor}
                maxLength={7}
                spellCheck={false}
                onChange={(e) => set({ primaryColor: e.target.value.trim() })}
              />
            </div>
            <p role="status" className={cn('flex min-h-11 items-center gap-1.5 text-[14.5px]', readable ? 'text-success-ink' : 'text-danger-ink')}>
              {readable ? <CircleCheck aria-hidden="true" className="size-4" /> : <CircleX aria-hidden="true" className="size-4 flex-none" />}
              {!validColor ? 'Enter a colour like #0a52d6.' : readable ? 'White button text is easy to read.' : 'Too light for white button text. Choose a darker colour.'}
            </p>
          </div>
        </Card>

        <Card className="flex flex-col gap-4 p-5">
          <h2 className="text-lg font-bold">Home page</h2>
          <CheckboxField
            label="Use the main colour on the home page"
            help="Turn this off to give the large bands on the home page their own colour."
            checked={draft.homeColor === null}
            onChange={(e) => set({ homeColor: e.target.checked ? null : draft.primaryColor })}
          />
          {draft.homeColor !== null && (
            <div className="flex flex-wrap items-end gap-3">
              <div role="group" aria-label="Ready-made home page colours" className="flex w-full flex-wrap gap-2.5">
                {PRESETS.map((p) => (
                  <button
                    key={p.color}
                    type="button"
                    aria-pressed={draft.homeColor?.toLowerCase() === p.color}
                    onClick={() => set({ homeColor: p.color })}
                    className="flex min-h-11 cursor-pointer items-center gap-2 rounded-md border border-border-strong px-3 text-[14.5px] font-semibold aria-pressed:border-ink aria-pressed:ring-1 aria-pressed:ring-ink"
                  >
                    <span aria-hidden="true" className="size-6 rounded-full" style={{ backgroundColor: p.color }} />
                    {p.name}
                  </button>
                ))}
              </div>
              <input
                type="color"
                aria-label="Pick your own home page colour"
                value={isHex(draft.homeColor) ? draft.homeColor.toLowerCase() : draft.primaryColor}
                onChange={(e) => set({ homeColor: e.target.value })}
                className="h-11 w-14 cursor-pointer rounded-md border border-border-strong bg-surface p-1"
              />
              <div className="w-44">
                <TextField
                  label="Home page colour"
                  value={draft.homeColor}
                  maxLength={7}
                  spellCheck={false}
                  error={homeReadable ? undefined : 'Too light for the white heading.'}
                  onChange={(e) => set({ homeColor: e.target.value.trim() })}
                />
              </div>
            </div>
          )}
          <div className="max-w-md">
            <TextField
              label="Students you taught before this website"
              help="Real students only, for example from your classes. The home page adds everyone who registers and shows the total from 67."
              inputMode="numeric"
              maxLength={6}
              value={String(draft.earlierStudents)}
              onChange={(e) => set({ earlierStudents: Math.min(100_000, Number(e.target.value.replace(/\D/g, ''))) })}
            />
          </div>
        </Card>

        <Card className="flex flex-col gap-4 p-5">
          <h2 className="text-lg font-bold">Logo</h2>
          <div className="flex flex-wrap items-center gap-4">
            <span className="flex min-h-16 items-center rounded-md border border-border bg-white px-4 py-2">
              <BrandLockup logoUrl={draft.logoUrl} showName={draft.showName} />
            </span>
            <label className="inline-flex min-h-11 cursor-pointer items-center gap-2 rounded-button border border-border-strong bg-surface px-[18px] py-2.5 text-[15px] font-semibold hover:bg-surface-2 has-focus-visible:shadow-[0_0_0_3px_#fff,0_0_0_5px_var(--color-info)]">
              <Upload aria-hidden="true" className="size-4" />
              {upload.isPending ? 'Uploading…' : 'Upload a logo'}
              <input
                type="file"
                accept="image/png,image/jpeg,image/webp"
                className="sr-only"
                disabled={upload.isPending}
                onChange={(e) => {
                  const file = e.target.files?.[0];
                  e.target.value = '';
                  if (file) upload.mutate(file);
                }}
              />
            </label>
            {draft.logoKey && (
              <Button variant="ghost" onClick={() => set({ logoKey: null, logoUrl: null, showName: true })}>
                Use the Edubito symbol
              </Button>
            )}
          </div>
          <p className="text-[14px] text-muted">
            PNG, JPEG or WebP, up to 2 MB. A PNG with a transparent background looks best. It is also the browser tab’s icon.
            Receipts keep the company’s own logo.
          </p>
          {upload.isError && (
            <Alert tone="error" title="The logo wasn’t uploaded">
              {message(upload.error)}
            </Alert>
          )}
          <CheckboxField
            label="Show the name Edubito beside the logo"
            help={draft.logoKey ? 'Turn this off if your logo already has the name in it.' : 'Upload a logo first to turn this off.'}
            checked={draft.showName}
            disabled={!draft.logoKey}
            onChange={(e) => set({ showName: e.target.checked })}
          />
        </Card>

        <Card className="flex flex-col gap-5 p-5">
          <h2 className="text-lg font-bold">Layout</h2>
          <Choice label="Button shape" value={draft.buttonShape} onChange={(buttonShape) => set({ buttonShape })}
            options={[['ROUNDED', 'Rounded'], ['SQUARE', 'Square'], ['PILL', 'Pill']]} />
          <Choice label="Page width" value={draft.pageWidth} onChange={(pageWidth) => set({ pageWidth })}
            options={[['STANDARD', 'Standard'], ['WIDE', 'Wide']]} />
          <Choice label="Home page" value={draft.homeLayout} onChange={(homeLayout) => set({ homeLayout })}
            options={[['SPLIT', 'Heading beside the course'], ['CENTERED', 'Heading in the centre']]} />
          <Choice label="Chapters in a course" value={draft.chapterLayout} onChange={(chapterLayout) => set({ chapterLayout })}
            options={[['LIST', 'List'], ['CARDS', 'Cards']]} />
          <p className="text-[14px] text-muted">
            How lesson pages open (scroll, accordion or tabs) is set for each course in <Link to="/admin/learning">Learning</Link>.
          </p>
        </Card>
      </div>

      <div className="flex flex-col gap-4 xl:sticky xl:top-6">
        <Preview draft={validColor ? draft : { ...draft, primaryColor: saved.primaryColor }} />
        {save.isError && (
          <Alert tone="error" title="The appearance wasn’t saved">
            {(save.error instanceof ApiError && save.error.problem?.errors?.[0]?.message) || message(save.error)}
          </Alert>
        )}
        {!dirty && justSaved && (
          <p role="status" className="flex items-center gap-1.5 text-[14.5px] text-success-ink">
            <CircleCheck aria-hidden="true" className="size-4" /> Saved. Visitors see this on their next page load.
          </p>
        )}
        <div className="flex flex-wrap gap-2.5">
          <Button loading={save.isPending} disabled={!dirty || !readable || !homeReadable} onClick={() => save.mutate()}>
            Save appearance
          </Button>
          <Button variant="secondary" disabled={!dirty || save.isPending} onClick={() => setDraft(saved)}>
            Undo changes
          </Button>
          <Button variant="ghost" disabled={save.isPending} onClick={() => setDraft({ ...DEFAULT_APPEARANCE, version: saved.version })}>
            Fill in the defaults
          </Button>
        </div>
      </div>
      <Dialog
        open={blocker.state === 'blocked'}
        onClose={() => blocker.reset?.()}
        title="Leave without saving?"
        description="Your appearance changes haven’t been saved."
        footer={
          <>
            <Button variant="secondary" onClick={() => blocker.reset?.()}>
              Stay here
            </Button>
            <Button variant="danger" onClick={() => blocker.proceed?.()}>
              Leave
            </Button>
          </>
        }
      />
    </div>
  );
}

function Choice<T extends string>(props: {
  label: string;
  value: T;
  options: readonly (readonly [T, string])[];
  onChange: (value: T) => void;
}) {
  const name = useId();
  return (
    <fieldset>
      <legend className="mb-2 text-sm font-semibold">{props.label}</legend>
      <div className="flex flex-wrap gap-2.5">
        {props.options.map(([value, text]) => (
          <label
            key={value}
            className="flex min-h-11 cursor-pointer items-center gap-2 rounded-md border border-border-strong px-3.5 py-2 text-[14.5px] font-medium has-checked:border-primary has-checked:bg-primary-soft has-checked:font-semibold has-checked:text-primary-ink"
          >
            <input
              type="radio"
              name={name}
              checked={props.value === value}
              onChange={() => props.onChange(value)}
              className="size-4 accent-primary"
            />
            {text}
          </label>
        ))}
      </div>
    </fieldset>
  );
}

/** A small piece of the site drawn with the unsaved choices: the tokens are set on this box only. */
function Preview({ draft }: { draft: Appearance }) {
  return (
    <section aria-label="Preview" style={themeVars({ ...draft, pageWidth: 'STANDARD' })} className="overflow-hidden rounded-lg border border-border bg-bg">
      <div className="flex items-center justify-between gap-3 border-b border-border bg-surface px-4 py-3">
        <BrandLockup logoUrl={draft.logoUrl} showName={draft.showName} />
        <span className="text-[14px] font-semibold text-primary">Courses</span>
      </div>
      <div className={cn('home-hero flex flex-col gap-3 p-4 text-white', draft.homeLayout === 'CENTERED' && 'items-center text-center')}>
        <PreviewText>Understand more. Remember better.</PreviewText>
        <p className="text-xl leading-tight font-extrabold">Learn the concepts. Build your exam confidence.</p>
        {/* pictures of buttons, not controls */}
        <div aria-hidden="true" className="flex flex-wrap gap-2">
          <span className="inline-flex min-h-10 items-center gap-1.5 rounded-button bg-white px-4 text-[14.5px] font-semibold text-primary-ink">
            Main button <ArrowRight className="size-4" />
          </span>
          <span className="inline-flex min-h-10 items-center rounded-button border border-white/70 px-4 text-[14.5px] font-semibold">
            Second
          </span>
        </div>
      </div>
      <div className={cn('px-4 pb-4 text-[14.5px]', draft.chapterLayout === 'CARDS' ? 'grid grid-cols-2 gap-2' : 'flex flex-col')}>
        {['Chapter one', 'Chapter two'].map((name, i) => (
          <div key={name} className={cn('flex flex-wrap items-center justify-between gap-2 border border-border bg-surface p-3', draft.chapterLayout === 'CARDS' ? 'rounded-md' : 'first:rounded-t-md last:rounded-b-md last:border-t-0')}>
            <span className="font-semibold">
              <span className="text-primary">{i + 1}.</span> {name}
            </span>
            <Badge tone={i === 0 ? 'free' : 'primary'}>{i === 0 ? 'Free' : 'Topic'}</Badge>
          </div>
        ))}
      </div>
    </section>
  );
}

const PreviewText = ({ children }: { children: ReactNode }) => <p className="text-[13.5px] font-semibold">{children}</p>;
