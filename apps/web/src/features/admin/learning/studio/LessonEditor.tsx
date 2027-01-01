import { useEffect, useMemo, useState, type ReactNode } from 'react';
import { EditorContent, useEditor, useEditorState, type Editor, type JSONContent } from '@tiptap/react';
import 'katex/dist/katex.min.css';
import {
  Bold,
  CircleHelp,
  Code,
  FileDown,
  FileUp,
  Image as ImageIcon,
  Italic,
  Link as LinkIcon,
  List,
  ListOrdered,
  Minus,
  NotebookText,
  Sigma,
  Subscript as SubIcon,
  Superscript as SupIcon,
  Table as TableIcon,
  Underline,
} from 'lucide-react';
import { FormulaDialog } from '@/components/ui/FormulaDialog';
import { cn } from '@/lib/cn';
import { CALLOUT_NAMES, LessonNodes, type CalloutTone, type LessonNodeContext, type QuestionAttrs } from './lessonContext';
import { ALL_BLOCKS, lessonExtensions } from './lessonExtensions';
import { ArticleImportDialog } from './ArticleImportDialog';
import { DownloadDialog, ImageDialog, LinkDialog, QuestionDialog } from './StudioDialogs';
import type { BlockKey, Media } from './studioApi';

type Editing =
  | { type: 'image' | 'download' | 'question' | 'equation'; pos: number | null; attrs: Record<string, unknown> | null }
  | { type: 'link' };

function ToolButton({
  label,
  active,
  disabled,
  onClick,
  children,
}: {
  label: string;
  active?: boolean;
  disabled?: boolean;
  onClick: () => void;
  children: ReactNode;
}) {
  return (
    <button
      type="button"
      aria-label={label}
      title={label}
      {...(active !== undefined ? { 'aria-pressed': active } : {})}
      disabled={disabled}
      onClick={onClick}
      className={cn(
        'inline-flex h-9 min-w-9 items-center justify-center gap-1 rounded-md px-2 text-sm text-ink hover:bg-surface-2 disabled:opacity-40',
        active && 'bg-primary-soft text-primary-ink',
      )}
    >
      {children}
    </button>
  );
}

/**
 * The Content Studio editor. Only the blocks the topic's section allows are in its schema and toolbar; the server
 * checks the same list on every save. Atom blocks (images, equations, questions, downloads) are edited in dialogs.
 */
export function LessonEditor({
  categoryId,
  allowed,
  initial,
  media,
  onMedia,
  onChange,
  label,
  onEditor,
}: {
  /** Gives the page the editor, to insert AI output at the cursor. */
  onEditor?: (editor: Editor | null) => void;
  categoryId: string;
  allowed: BlockKey[];
  initial: JSONContent;
  media: Record<string, Media>;
  onMedia: (m: Media) => void;
  onChange: (body: JSONContent) => void;
  label: string;
}) {
  const extensions = useMemo(() => lessonExtensions(allowed), [allowed]);
  const has = (k: BlockKey) => allowed.includes(k);
  const editor = useEditor({
    extensions,
    content: initial,
    immediatelyRender: true,
    editorProps: {
      attributes: {
        role: 'textbox',
        'aria-multiline': 'true',
        'aria-label': label,
        class: 'lesson-body min-h-96 px-4 py-3 text-[16px] leading-relaxed focus:outline-none',
      },
    },
    onUpdate: ({ editor: e }) => onChange(e.getJSON()),
  });
  const s = useEditorState({
    editor,
    selector: ({ editor: e }) => ({
      bold: e.isActive('bold'),
      italic: e.isActive('italic'),
      underline: e.isActive('underline'),
      sub: e.isActive('subscript'),
      sup: e.isActive('superscript'),
      code: e.isActive('code'),
      link: e.isActive('link'),
      bullet: e.isActive('bulletList'),
      ordered: e.isActive('orderedList'),
      table: e.isActive('table'),
      callout: e.isActive('callout'),
      summary: e.isActive('summary'),
      heading: ([2, 3, 4, 5, 6] as const).find((l) => e.isActive('heading', { level: l })) ?? 0,
    }),
  });
  const [editing, setEditing] = useState<Editing | null>(null);
  const [importing, setImporting] = useState(false);
  useEffect(() => {
    onEditor?.(editor);
    return () => onEditor?.(null);
  }, [editor, onEditor]);

  const context: LessonNodeContext = useMemo(
    () => ({ media, edit: (type, pos, attrs) => setEditing({ type, pos, attrs }) }),
    [media],
  );

  /** Inserts a new atom node, or replaces the attributes of the one being edited. */
  const place = (type: string, pos: number | null, attrs: Record<string, unknown>) => {
    if (pos === null) {
      editor.chain().focus().insertContent({ type, attrs }).run();
    } else {
      editor
        .chain()
        .focus()
        .command(({ tr }) => {
          tr.setNodeMarkup(pos, undefined, attrs);
          return true;
        })
        .run();
    }
    setEditing(null);
  };

  const chain = () => editor.chain().focus();

  return (
    <div className="flex flex-col rounded-lg border border-border bg-surface">
      <div role="toolbar" aria-label="Formatting" className="flex flex-wrap items-center gap-1 border-b border-border p-1.5">
        <ToolButton label="Import article" onClick={() => setImporting(true)}>
          <FileUp aria-hidden="true" className="size-4" /> Import article
        </ToolButton>
        {has('heading') && (
          <select
            aria-label="Text style"
            className="h-9 rounded-md border border-border bg-surface px-2 text-sm"
            value={s.heading}
            onChange={(e) => {
              const level = Number(e.target.value);
              if (level === 0) chain().setParagraph().run();
              else
                chain()
                  .setHeading({ level: level as 2 | 3 | 4 | 5 | 6 })
                  .run();
            }}
          >
            <option value={0}>Paragraph</option>
            <option value={2}>Heading 2</option>
            <option value={3}>Heading 3</option>
            <option value={4}>Heading 4</option>
          </select>
        )}
        <ToolButton label="Bold" active={s.bold} onClick={() => chain().toggleBold().run()}>
          <Bold aria-hidden="true" className="size-4" />
        </ToolButton>
        <ToolButton label="Italic" active={s.italic} onClick={() => chain().toggleItalic().run()}>
          <Italic aria-hidden="true" className="size-4" />
        </ToolButton>
        <ToolButton label="Underline" active={s.underline} onClick={() => chain().toggleUnderline().run()}>
          <Underline aria-hidden="true" className="size-4" />
        </ToolButton>
        <ToolButton label="Subscript" active={s.sub} onClick={() => chain().toggleSubscript().run()}>
          <SubIcon aria-hidden="true" className="size-4" />
        </ToolButton>
        <ToolButton label="Superscript" active={s.sup} onClick={() => chain().toggleSuperscript().run()}>
          <SupIcon aria-hidden="true" className="size-4" />
        </ToolButton>
        <ToolButton label="Code" active={s.code} onClick={() => chain().toggleCode().run()}>
          <Code aria-hidden="true" className="size-4" />
        </ToolButton>
        <ToolButton label="Link" active={s.link} onClick={() => setEditing({ type: 'link' })}>
          <LinkIcon aria-hidden="true" className="size-4" />
        </ToolButton>
        {has('list') && (
          <>
            <ToolButton label="Bulleted list" active={s.bullet} onClick={() => chain().toggleBulletList().run()}>
              <List aria-hidden="true" className="size-4" />
            </ToolButton>
            <ToolButton label="Numbered list" active={s.ordered} onClick={() => chain().toggleOrderedList().run()}>
              <ListOrdered aria-hidden="true" className="size-4" />
            </ToolButton>
          </>
        )}
        {has('table') && (
          <ToolButton label="Insert a table" onClick={() => chain().insertTable({ rows: 3, cols: 3, withHeaderRow: true }).run()}>
            <TableIcon aria-hidden="true" className="size-4" />
          </ToolButton>
        )}
        {has('image') && (
          <ToolButton label="Insert an image" onClick={() => setEditing({ type: 'image', pos: null, attrs: null })}>
            <ImageIcon aria-hidden="true" className="size-4" />
          </ToolButton>
        )}
        {has('equation') && (
          <ToolButton label="Insert an equation" onClick={() => setEditing({ type: 'equation', pos: null, attrs: null })}>
            <Sigma aria-hidden="true" className="size-4" />
          </ToolButton>
        )}
        {has('callout') && (
          <select
            aria-label={s.callout ? 'Callout type' : 'Make a callout'}
            className="h-9 rounded-md border border-border bg-surface px-2 text-sm"
            value=""
            onChange={(e) => {
              const v = e.target.value;
              if (v === 'remove') chain().lift('callout').run();
              else if (s.callout) chain().updateAttributes('callout', { tone: v }).run();
              else chain().wrapIn('callout', { tone: v }).run();
            }}
          >
            <option value="">{s.callout ? 'Callout type…' : 'Callout…'}</option>
            {(Object.keys(CALLOUT_NAMES) as CalloutTone[]).map((t) => (
              <option key={t} value={t}>
                {CALLOUT_NAMES[t]}
              </option>
            ))}
            {s.callout && <option value="remove">Not a callout</option>}
          </select>
        )}
        {has('summary') && (
          <ToolButton
            label={s.summary ? 'Not a summary' : 'Summary block'}
            active={s.summary}
            onClick={() => (s.summary ? chain().lift('summary').run() : chain().wrapIn('summary').run())}
          >
            <NotebookText aria-hidden="true" className="size-4" />
          </ToolButton>
        )}
        {has('divider') && (
          <ToolButton label="Divider" onClick={() => chain().setHorizontalRule().run()}>
            <Minus aria-hidden="true" className="size-4" />
          </ToolButton>
        )}
        {has('question') && (
          <ToolButton label="Add a question" onClick={() => setEditing({ type: 'question', pos: null, attrs: null })}>
            <CircleHelp aria-hidden="true" className="size-4" />
          </ToolButton>
        )}
        {has('download') && (
          <ToolButton label="Add a download" onClick={() => setEditing({ type: 'download', pos: null, attrs: null })}>
            <FileDown aria-hidden="true" className="size-4" />
          </ToolButton>
        )}
      </div>
      {s.table && (
        <div role="toolbar" aria-label="Table" className="flex flex-wrap gap-1 border-b border-border bg-surface-2 p-1.5 text-sm">
          <ToolButton label="Add a row" onClick={() => chain().addRowAfter().run()}>
            + Row
          </ToolButton>
          <ToolButton label="Add a column" onClick={() => chain().addColumnAfter().run()}>
            + Column
          </ToolButton>
          <ToolButton label="Delete the row" onClick={() => chain().deleteRow().run()}>
            − Row
          </ToolButton>
          <ToolButton label="Delete the column" onClick={() => chain().deleteColumn().run()}>
            − Column
          </ToolButton>
          <ToolButton label="Delete the table" onClick={() => chain().deleteTable().run()}>
            Delete table
          </ToolButton>
        </div>
      )}
      <LessonNodes.Provider value={context}>
        <EditorContent editor={editor} />
      </LessonNodes.Provider>

      {importing && (
        <ArticleImportDialog
          editor={editor}
          categoryId={categoryId}
          allowed={allowed}
          media={media}
          onMedia={onMedia}
          onClose={() => setImporting(false)}
        />
      )}
      {editing?.type === 'link' && (
        <LinkDialog
          initial={(editor.getAttributes('link').href as string | undefined) ?? ''}
          onSave={(href) => {
            chain().extendMarkRange('link').setLink({ href }).run();
            setEditing(null);
          }}
          onRemove={() => {
            chain().extendMarkRange('link').unsetLink().run();
            setEditing(null);
          }}
          onClose={() => setEditing(null)}
        />
      )}
      {editing?.type === 'image' && (
        <ImageDialog
          categoryId={categoryId}
          initial={
            editing.attrs
              ? {
                  mediaKey: String(editing.attrs.mediaKey ?? ''),
                  alt: String(editing.attrs.alt ?? ''),
                  caption: (editing.attrs.caption as string | null) ?? null,
                }
              : null
          }
          onSave={(v, m) => {
            if (m) onMedia(m);
            place('image', editing.pos, { ...v });
          }}
          onClose={() => setEditing(null)}
        />
      )}
      {editing?.type === 'download' && (
        <DownloadDialog
          categoryId={categoryId}
          initial={
            editing.attrs ? { mediaKey: String(editing.attrs.mediaKey ?? ''), label: String(editing.attrs.label ?? '') } : null
          }
          onSave={(v, m) => {
            if (m) onMedia(m);
            place('download', editing.pos, { ...v });
          }}
          onClose={() => setEditing(null)}
        />
      )}
      {editing?.type === 'question' && (
        <QuestionDialog
          initial={editing.attrs ? (editing.attrs as unknown as QuestionAttrs) : null}
          onSave={(v) => place('question', editing.pos, { ...v })}
          onClose={() => setEditing(null)}
        />
      )}
      {editing?.type === 'equation' && (
        <FormulaDialog
          initial={editing.attrs ? { latex: String(editing.attrs.latex ?? ''), display: true } : null}
          onInsert={({ latex }) => place('equation', editing.pos, { latex })}
          onClose={() => setEditing(null)}
        />
      )}
    </div>
  );
}

/** A version shown as students will see its blocks, without editing (versions other than the draft). */
export function LessonReadOnly({ body, media, label }: { body: JSONContent; media: Record<string, Media>; label: string }) {
  const extensions = useMemo(() => lessonExtensions(ALL_BLOCKS), []);
  const editor = useEditor({
    extensions,
    content: body,
    editable: false,
    immediatelyRender: true,
    editorProps: { attributes: { 'aria-label': label, class: 'lesson-body px-4 py-3 text-[16px] leading-relaxed' } },
  });
  const context = useMemo(() => ({ media }), [media]);
  return (
    <LessonNodes.Provider value={context}>
      <EditorContent editor={editor} />
    </LessonNodes.Provider>
  );
}

