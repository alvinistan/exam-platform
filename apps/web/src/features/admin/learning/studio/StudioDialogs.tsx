import { useRef, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { FileText, Upload } from 'lucide-react';
import { Alert, Badge, Button, CheckboxField, Dialog, SelectField, Skeleton, TextAreaField, TextField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { cn } from '@/lib/cn';
import type { QuestionAttrs } from './lessonContext';
import { isPdf, publishable, studioKeys, uploadMedia, useMediaLibrary, type Media } from './studioApi';

function message(error: unknown) {
  return error instanceof ApiError ? error.message : 'Please try again.';
}

/** The category's images or PDFs to choose from, with an upload button. */
export function MediaPicker({
  categoryId,
  kind,
  selected,
  onSelect,
}: {
  categoryId: string;
  kind: 'IMAGE' | 'PDF';
  selected: string | null;
  onSelect: (m: Media) => void;
}) {
  const queryClient = useQueryClient();
  const [q, setQ] = useState('');
  const library = useMediaLibrary(categoryId, kind, q, 0);
  const input = useRef<HTMLInputElement>(null);
  const upload = useMutation({
    mutationFn: (file: File) => uploadMedia(categoryId, file),
    onSuccess: (m) => {
      // only the media lists: refetching the open lesson would replace what is being edited
      void queryClient.invalidateQueries({ queryKey: [...studioKeys.all, 'media'] });
      onSelect(m);
    },
  });
  return (
    <div className="flex flex-col gap-3">
      <div className="flex flex-wrap items-end gap-2">
        <div className="min-w-48 flex-1">
          <TextField label="Search" value={q} onChange={(e) => setQ(e.target.value)} />
        </div>
        <input
          ref={input}
          type="file"
          hidden
          accept={kind === 'PDF' ? 'application/pdf' : 'image/png,image/jpeg,image/webp'}
          aria-label={kind === 'PDF' ? 'PDF to upload' : 'Image to upload'}
          onChange={(e) => {
            const file = e.target.files?.[0];
            if (file) upload.mutate(file);
            e.target.value = '';
          }}
        />
        <Button variant="secondary" loading={upload.isPending} onClick={() => input.current?.click()}>
          <Upload aria-hidden="true" className="size-4" /> Upload {kind === 'PDF' ? 'a PDF' : 'an image'}
        </Button>
      </div>
      {upload.isError && (
        <Alert tone="error" title="The file wasn’t uploaded">
          <p>{message(upload.error)}</p>
        </Alert>
      )}
      {library.isPending ? (
        <Skeleton className="h-32 w-full" />
      ) : library.isError ? (
        <Alert tone="error" title="We couldn’t load the media" />
      ) : library.data.items.length === 0 ? (
        <p className="text-muted">{kind === 'PDF' ? 'No PDFs yet.' : 'No images yet.'} Upload one.</p>
      ) : (
        <ul
          className="grid max-h-72 grid-cols-2 gap-2 overflow-y-auto sm:grid-cols-3"
          aria-label={kind === 'PDF' ? 'PDFs' : 'Images'}
        >
          {library.data.items.map((m) => (
            <li key={m.key}>
              <button
                type="button"
                aria-pressed={selected === m.key}
                onClick={() => onSelect(m)}
                className={cn(
                  'flex w-full flex-col gap-1 rounded-md border p-2 text-left text-[13px]',
                  selected === m.key ? 'border-primary bg-primary-soft' : 'border-border bg-surface',
                )}
              >
                {isPdf(m) ? (
                  <FileText aria-hidden="true" className="size-8 text-muted" />
                ) : (
                  <img src={m.url} alt="" className="h-20 w-full rounded object-cover" />
                )}
                <span className="truncate">{m.fileName ?? m.altText ?? m.key}</span>
                {!publishable(m) && <Badge tone="warning">Rights or check needed</Badge>}
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

export interface ImageValue {
  mediaKey: string;
  alt: string;
  caption: string | null;
}

export function ImageDialog({
  categoryId,
  initial,
  onSave,
  onClose,
}: {
  categoryId: string;
  initial: ImageValue | null;
  onSave: (value: ImageValue, media: Media | null) => void;
  onClose: () => void;
}) {
  const [media, setMedia] = useState<Media | null>(null);
  const [key, setKey] = useState(initial?.mediaKey ?? '');
  const [alt, setAlt] = useState(initial?.alt ?? '');
  const [caption, setCaption] = useState(initial?.caption ?? '');
  const [tried, setTried] = useState(false);
  const errors = {
    key: key ? undefined : 'Choose or upload an image.',
    alt: alt.trim() ? undefined : 'Describe the image for people who can’t see it.',
  };
  return (
    <Dialog
      open
      onClose={onClose}
      title={initial ? 'Edit image' : 'Insert an image'}
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button
            onClick={() => {
              setTried(true);
              if (!errors.key && !errors.alt) onSave({ mediaKey: key, alt: alt.trim(), caption: caption.trim() || null }, media);
            }}
          >
            {initial ? 'Save image' : 'Insert image'}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        <MediaPicker
          categoryId={categoryId}
          kind="IMAGE"
          selected={key || null}
          onSelect={(m) => {
            setMedia(m);
            setKey(m.key);
            if (!alt && m.altText) setAlt(m.altText);
            if (!caption && m.caption) setCaption(m.caption);
          }}
        />
        {tried && errors.key && <p className="text-sm text-danger-ink">{errors.key}</p>}
        <TextField
          label="Alt text"
          help="What the image shows, for screen readers."
          value={alt}
          maxLength={500}
          error={tried ? errors.alt : undefined}
          onChange={(e) => setAlt(e.target.value)}
        />
        <TextField label="Caption (optional)" value={caption} maxLength={1000} onChange={(e) => setCaption(e.target.value)} />
      </div>
    </Dialog>
  );
}

export function DownloadDialog({
  categoryId,
  initial,
  onSave,
  onClose,
}: {
  categoryId: string;
  initial: { mediaKey: string; label: string } | null;
  onSave: (value: { mediaKey: string; label: string }, media: Media | null) => void;
  onClose: () => void;
}) {
  const [media, setMedia] = useState<Media | null>(null);
  const [key, setKey] = useState(initial?.mediaKey ?? '');
  const [label, setLabel] = useState(initial?.label ?? '');
  const [tried, setTried] = useState(false);
  const errors = {
    key: key ? undefined : 'Choose or upload a PDF.',
    label: label.trim() ? undefined : 'Give the download a label.',
  };
  return (
    <Dialog
      open
      onClose={onClose}
      title={initial ? 'Edit download' : 'Add a download'}
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button
            onClick={() => {
              setTried(true);
              if (!errors.key && !errors.label) onSave({ mediaKey: key, label: label.trim() }, media);
            }}
          >
            {initial ? 'Save download' : 'Add download'}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        <MediaPicker
          categoryId={categoryId}
          kind="PDF"
          selected={key || null}
          onSelect={(m) => {
            setMedia(m);
            setKey(m.key);
            if (!label && m.fileName) setLabel(m.fileName.replace(/\.pdf$/i, ''));
          }}
        />
        {tried && errors.key && <p className="text-sm text-danger-ink">{errors.key}</p>}
        <TextField
          label="Label"
          value={label}
          maxLength={200}
          error={tried ? errors.label : undefined}
          onChange={(e) => setLabel(e.target.value)}
        />
      </div>
    </Dialog>
  );
}

const EMPTY_QUESTION: QuestionAttrs = {
  kind: 'MCQ',
  prompt: '',
  options: [
    { text: '', correct: true },
    { text: '', correct: false },
  ],
  answer: null,
  hint: null,
  feedback: null,
};

/** A practice question inside the lesson (learning material, not exam bank content). */
export function QuestionDialog({
  initial,
  onSave,
  onClose,
}: {
  initial: QuestionAttrs | null;
  onSave: (value: QuestionAttrs) => void;
  onClose: () => void;
}) {
  const start = initial ?? EMPTY_QUESTION;
  const [kind, setKind] = useState(start.kind);
  const [prompt, setPrompt] = useState(start.prompt);
  const [options, setOptions] = useState(start.options.length >= 2 ? start.options : EMPTY_QUESTION.options);
  const [answer, setAnswer] = useState(start.answer ?? '');
  const [hint, setHint] = useState(start.hint ?? '');
  const [feedback, setFeedback] = useState(start.feedback ?? '');
  const [tried, setTried] = useState(false);
  const error = !prompt.trim()
    ? 'Write the question.'
    : kind === 'MCQ' && options.some((o) => !o.text.trim())
      ? 'Every option needs text.'
      : kind === 'MCQ' && !options.some((o) => o.correct)
        ? 'Mark at least one option correct.'
        : kind === 'SHORT' && !answer.trim()
          ? 'Write the answer.'
          : null;
  const setOption = (i: number, change: Partial<{ text: string; correct: boolean }>) =>
    setOptions(options.map((o, j) => (j === i ? { ...o, ...change } : o)));
  return (
    <Dialog
      open
      onClose={onClose}
      title={initial ? 'Edit question' : 'Add a question'}
      description="Practice inside the lesson. Students see the answer, hint and feedback only when they ask."
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button
            onClick={() => {
              setTried(true);
              if (error) return;
              onSave({
                kind,
                prompt: prompt.trim(),
                options: kind === 'MCQ' ? options.map((o) => ({ text: o.text.trim(), correct: o.correct })) : [],
                answer: answer.trim() || null,
                hint: hint.trim() || null,
                feedback: feedback.trim() || null,
              });
            }}
          >
            {initial ? 'Save question' : 'Add question'}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        <SelectField label="Type" value={kind} onChange={(e) => setKind(e.target.value as QuestionAttrs['kind'])}>
          <option value="MCQ">Multiple choice</option>
          <option value="SHORT">Short answer</option>
        </SelectField>
        <TextAreaField label="Question" rows={3} value={prompt} maxLength={2000} onChange={(e) => setPrompt(e.target.value)} />
        {kind === 'MCQ' && (
          <fieldset className="flex flex-col gap-2">
            <legend className="mb-1 text-sm font-semibold">Options</legend>
            {options.map((o, i) => (
              <div key={i} className="flex flex-wrap items-end gap-2">
                <div className="min-w-48 flex-1">
                  <TextField
                    label={`Option ${String.fromCharCode(65 + i)}`}
                    value={o.text}
                    maxLength={500}
                    onChange={(e) => setOption(i, { text: e.target.value })}
                  />
                </div>
                <CheckboxField
                  label="Correct"
                  checked={o.correct}
                  onChange={(e) => setOption(i, { correct: e.target.checked })}
                />
                {options.length > 2 && (
                  <Button
                    size="sm"
                    variant="ghost"
                    aria-label={`Remove option ${String.fromCharCode(65 + i)}`}
                    onClick={() => setOptions(options.filter((_, j) => j !== i))}
                  >
                    Remove
                  </Button>
                )}
              </div>
            ))}
            {options.length < 6 && (
              <div>
                <Button size="sm" variant="secondary" onClick={() => setOptions([...options, { text: '', correct: false }])}>
                  Add an option
                </Button>
              </div>
            )}
          </fieldset>
        )}
        <TextAreaField
          label={kind === 'SHORT' ? 'Answer' : 'Answer explanation (optional)'}
          rows={2}
          value={answer}
          maxLength={2000}
          onChange={(e) => setAnswer(e.target.value)}
        />
        <TextField label="Hint (optional)" value={hint} maxLength={2000} onChange={(e) => setHint(e.target.value)} />
        <TextAreaField
          label="Feedback (optional)"
          rows={2}
          value={feedback}
          maxLength={2000}
          onChange={(e) => setFeedback(e.target.value)}
        />
        {tried && error && <p className="text-sm text-danger-ink">{error}</p>}
      </div>
    </Dialog>
  );
}

export function LinkDialog({
  initial,
  onSave,
  onRemove,
  onClose,
}: {
  initial: string;
  onSave: (href: string) => void;
  onRemove: () => void;
  onClose: () => void;
}) {
  const [href, setHref] = useState(initial);
  const [tried, setTried] = useState(false);
  const valid = /^(https:\/\/\S+|mailto:\S+)$/.test(href.trim());
  return (
    <Dialog
      open
      onClose={onClose}
      title={initial ? 'Edit link' : 'Add a link'}
      footer={
        <>
          {initial && (
            <Button variant="ghost" onClick={onRemove}>
              Remove link
            </Button>
          )}
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button
            onClick={() => {
              setTried(true);
              if (valid) onSave(href.trim());
            }}
          >
            Save link
          </Button>
        </>
      }
    >
      <TextField
        label="Address"
        help="Starts with https:// or mailto:."
        value={href}
        maxLength={2000}
        error={tried && !valid ? 'Links must start with https:// or mailto:.' : undefined}
        onChange={(e) => setHref(e.target.value)}
      />
    </Dialog>
  );
}
