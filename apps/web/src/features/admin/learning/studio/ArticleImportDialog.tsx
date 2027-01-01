import { useState } from 'react';
import type { Editor } from '@tiptap/react';
import { Alert, Button, CheckboxField, Dialog, TextAreaField } from '@/components/ui';
import { apiFetch } from '@/lib/api/client';
import { LessonContent } from '@/features/learning/LessonContent';
import { lessonImportSize, MAX_IMPORT_BYTES, parseLessonImport, type LessonImport } from './lessonImport';
import type { BlockKey, Media } from './studioApi';

const SAMPLE = JSON.stringify({
  type: 'doc',
  content: [
    { type: 'heading', attrs: { level: 2 }, content: [{ type: 'text', text: 'Water' }] },
    {
      type: 'question',
      attrs: {
        kind: 'SHORT', prompt: 'Why is water polar?', options: [],
        hint: 'Think about electron sharing.', answer: 'Oxygen attracts shared electrons more strongly than hydrogen.',
        feedback: 'The bent shape produces an uneven charge distribution.',
      },
    },
  ],
}, null, 2);

interface Preview extends LessonImport {
  media: Record<string, Media>;
}

/** Import native learning blocks; no HTML execution, no publishing, and no direct database writes. */
export function ArticleImportDialog({ editor, categoryId, allowed, media, onMedia, onClose }: {
  editor: Editor;
  categoryId: string;
  allowed: BlockKey[];
  media: Record<string, Media>;
  onMedia: (m: Media) => void;
  onClose: () => void;
}) {
  const [source, setSource] = useState('');
  const [preview, setPreview] = useState<Preview | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [replace, setReplace] = useState(false);
  const change = (value: string) => {
    setSource(value);
    setPreview(null);
    setError(null);
    setReplace(false);
  };

  async function checkSource() {
    setError(null);
    setPreview(null);
    setBusy(true);
    try {
      const parsed = parseLessonImport(source, allowed);
      // ProseMirror verifies the actual editor schema, including nested content constraints.
      const node = editor.schema.nodeFromJSON(parsed.body);
      node.check();
      // Resolve every referenced asset from this category. Unregistered filenames/URLs are not media keys.
      const resolved: Record<string, Media> = {};
      for (let i = 0; i < parsed.mediaKeys.length; i += 8) {
        const files = await Promise.all(parsed.mediaKeys.slice(i, i + 8).map(async (key) => {
          let file: Media;
          try {
            file = media[key] ?? await apiFetch<Media>(`/admin/lessons/media/${key}`);
          } catch {
            throw new Error(`Media ${key} could not be loaded. Upload the file to the Learning media library and use its actual key.`);
          }
          const typeMatches = key.endsWith('.pdf') ? file.contentType === 'application/pdf'
            : file.contentType === 'image/png' || file.contentType === 'image/jpeg';
          if (file.categoryId !== categoryId || file.key !== key || !typeMatches) {
            throw new Error(`Media ${key} is not an eligible file in this category.`);
          }
          return file;
        }));
        for (const f of files) resolved[f.key] = f;
      }
      setPreview({ ...parsed, media: resolved });
    } catch (e) {
      setError(e instanceof Error ? e.message : 'The article could not be validated.');
    } finally {
      setBusy(false);
    }
  }

  function apply() {
    if (!preview) return;
    setError(null);
    try {
      const old = editor.getJSON();
      const oldContent = old.content ?? [];
      const isBlank = oldContent.length === 1 && oldContent[0]?.type === 'paragraph' && !oldContent[0].content?.length;
      const next = {
        type: 'doc',
        content: replace || isBlank ? preview.body.content ?? [] : [...oldContent, ...(preview.body.content ?? [])],
      };
      if (lessonImportSize(JSON.stringify(next)) > MAX_IMPORT_BYTES) {
        throw new Error('The combined draft exceeds 512 KB. Split it into more topics.');
      }
      const doc = editor.schema.nodeFromJSON(next);
      doc.check();
      // One editor transaction: normal onUpdate/autosave, and undo/redo work like other edits.
      const applied = editor.commands.command(({ tr }) => {
        tr.replaceWith(0, tr.doc.content.size, doc.content);
        return true;
      });
      if (!applied) throw new Error('The editor did not accept the article.');
      Object.values(preview.media).forEach(onMedia);
      onClose();
    } catch (e) {
      setError(e instanceof Error ? e.message : 'The draft was not changed.');
    }
  }

  return (
    <Dialog
      open
      className="w-[min(760px,calc(100vw-32px))]"
      onClose={() => { if (!busy) onClose(); }}
      title="Import article"
      description="Paste or upload native lesson JSON. Preview before inserting it into the current draft. Nothing is published."
      footer={
        <>
          <Button variant="secondary" disabled={busy} onClick={onClose}>Cancel</Button>
          {preview ? (
            <Button onClick={apply}>{replace ? 'Replace draft content' : 'Append to draft'}</Button>
          ) : (
            <Button loading={busy} disabled={!source.trim()} onClick={() => void checkSource()}>Validate and preview</Button>
          )}
        </>
      }
    >
      <div className="flex flex-col gap-4">
        <label className="flex flex-col gap-1 text-sm font-semibold">
          JSON file
          <input
            type="file"
            accept=".json,application/json"
            disabled={busy}
            className="rounded-md border border-border p-2 text-sm font-normal"
            onChange={(event) => {
              const file = event.currentTarget.files?.[0];
              event.currentTarget.value = '';
              if (!file) return;
              if (file.size > MAX_IMPORT_BYTES) {
                change('');
                setError('The JSON file may be at most 512 KB.');
                return;
              }
              setBusy(true);
              void file.text().then(change).catch(() => {
                change('');
                setError('The JSON file could not be read.');
              }).finally(() => setBusy(false));
            }}
          />
        </label>
        <TextAreaField
          label="Article JSON"
          rows={8}
          value={source}
          disabled={busy}
          onChange={(e) => change(e.target.value)}
        />
        <div className="flex flex-wrap items-center gap-2">
          <Button size="sm" variant="secondary" disabled={busy} onClick={() => change(SAMPLE)}>Load sample format</Button>
          <span className="text-[13px] text-muted">Use native doc blocks. Images and PDF files must be uploaded first.</span>
        </div>
        {error && <Alert tone="error" title="Article not imported"><p>{error}</p></Alert>}
        {preview && (
          <>
            <Alert tone="success" title="Ready to insert">
              <p>{preview.body.content?.length ?? 0} blocks · {preview.questions} interactive questions · {preview.mediaKeys.length} media files. The server will validate again on save.</p>
            </Alert>
            <div className="rounded-md border border-border p-4">
              <h3 className="mb-3 text-base font-bold">Student preview</h3>
              <LessonContent body={preview.body} media={preview.media} label="Imported article preview" />
            </div>
            <CheckboxField
              label="Replace existing draft content instead of appending"
              help="This replaces only the current draft. Published versions remain unchanged."
              checked={replace}
              onChange={(event) => setReplace(event.target.checked)}
            />
          </>
        )}
      </div>
    </Dialog>
  );
}

