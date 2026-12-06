import { useContext } from 'react';
import { NodeViewWrapper, type NodeViewProps } from '@tiptap/react';
import { CircleHelp, FileDown, ImageOff, Pencil } from 'lucide-react';
import { renderFormula } from '@/lib/mathCheck';
import { equationHtml, LessonNodes, type QuestionAttrs } from './lessonContext';

function EditButton({ label, onClick }: { label: string; onClick: () => void }) {
  return (
    <button
      type="button"
      contentEditable={false}
      onClick={onClick}
      aria-label={label}
      className="absolute top-2 right-2 rounded-md border border-border bg-surface p-1.5 text-muted hover:text-ink focus-visible:outline-2"
    >
      <Pencil aria-hidden="true" className="size-4" />
    </button>
  );
}

export function ImageView({ node, getPos, selected }: NodeViewProps) {
  const ctx = useContext(LessonNodes);
  const key = String(node.attrs.mediaKey ?? '');
  const alt = String(node.attrs.alt ?? '');
  const caption = node.attrs.caption ? String(node.attrs.caption) : null;
  const url = ctx.media[key]?.url;
  return (
    <NodeViewWrapper as="figure" className={`relative my-4 ${selected ? 'outline-2 outline-primary' : ''}`} data-drag-handle>
      {url ? (
        <img src={url} alt={alt} className="mx-auto max-h-96 rounded-md" />
      ) : (
        <div className="flex items-center gap-2 rounded-md border border-dashed border-border p-6 text-muted">
          <ImageOff aria-hidden="true" className="size-5" /> Image {key} isn’t available.
        </div>
      )}
      {caption && <figcaption className="mt-2 text-center text-[13px] text-muted">{caption}</figcaption>}
      {ctx.edit && <EditButton label={`Edit image “${alt}”`} onClick={() => ctx.edit?.('image', getPos() ?? 0, node.attrs)} />}
    </NodeViewWrapper>
  );
}

export function EquationView({ node, getPos, selected }: NodeViewProps) {
  const ctx = useContext(LessonNodes);
  const latex = String(node.attrs.latex ?? '');
  const html = equationHtml(latex, renderFormula);
  return (
    <NodeViewWrapper className={`relative my-3 rounded-md px-3 py-2 ${selected ? 'outline-2 outline-primary' : ''}`}>
      {html ? (
        // KaTeX output: the LaTeX is escaped by KaTeX itself (trust is off)
        <div role="math" aria-label={latex} dangerouslySetInnerHTML={{ __html: html }} />
      ) : (
        <code className="text-danger-ink">{latex}</code>
      )}
      {ctx.edit && <EditButton label="Edit equation" onClick={() => ctx.edit?.('equation', getPos() ?? 0, node.attrs)} />}
    </NodeViewWrapper>
  );
}

export function QuestionView({ node, getPos, selected }: NodeViewProps) {
  const ctx = useContext(LessonNodes);
  const q = node.attrs as QuestionAttrs;
  return (
    <NodeViewWrapper
      className={`relative my-4 rounded-lg border border-border bg-surface-2 p-4 pr-12 ${selected ? 'outline-2 outline-primary' : ''}`}
    >
      <p className="flex items-center gap-1.5 text-[13px] font-semibold text-muted">
        <CircleHelp aria-hidden="true" className="size-4" />{' '}
        {q.kind === 'MCQ' ? 'Multiple-choice question' : 'Short-answer question'}
      </p>
      <p className="mt-1 font-semibold">{q.prompt}</p>
      {q.kind === 'MCQ' && (
        <ul className="mt-2 flex flex-col gap-1 text-[15px]">
          {q.options.map((o, i) => (
            <li key={i}>
              {String.fromCharCode(65 + i)}. {o.text} {o.correct && <span className="text-success-ink">(correct)</span>}
            </li>
          ))}
        </ul>
      )}
      {q.answer && <p className="mt-2 text-[13px]">Answer: {q.answer}</p>}
      {q.hint && <p className="text-[13px] text-muted">Hint: {q.hint}</p>}
      {q.feedback && <p className="text-[13px] text-muted">Feedback: {q.feedback}</p>}
      {ctx.edit && <EditButton label="Edit question" onClick={() => ctx.edit?.('question', getPos() ?? 0, node.attrs)} />}
    </NodeViewWrapper>
  );
}

export function DownloadView({ node, getPos, selected }: NodeViewProps) {
  const ctx = useContext(LessonNodes);
  const key = String(node.attrs.mediaKey ?? '');
  const media = ctx.media[key];
  return (
    <NodeViewWrapper
      className={`relative my-3 flex items-center gap-3 rounded-lg border border-border p-3 pr-12 ${selected ? 'outline-2 outline-primary' : ''}`}
    >
      <FileDown aria-hidden="true" className="size-5 flex-none text-primary" />
      <span>
        <span className="block font-semibold">{String(node.attrs.label ?? '')}</span>
        <span className="text-[13px] text-muted">{media ? (media.fileName ?? 'PDF') : `PDF ${key} isn’t available`}</span>
      </span>
      {ctx.edit && <EditButton label="Edit download" onClick={() => ctx.edit?.('download', getPos() ?? 0, node.attrs)} />}
    </NodeViewWrapper>
  );
}
