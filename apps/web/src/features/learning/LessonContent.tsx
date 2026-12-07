import { useId, useState, type ReactNode } from 'react';
import { CheckCircle2, CircleHelp, FileDown, Info, Lightbulb, TriangleAlert, XCircle } from 'lucide-react';
import { buttonClasses } from '@/components/ui';
import { cn } from '@/lib/cn';
import { renderFormula } from '@/lib/mathCheck';
import type { LessonFile, LessonNode } from './api';
// KaTeX's stylesheet hides the MathML copy that screen readers use; without it the formula shows twice.
import 'katex/dist/katex.min.css';

type Tone = 'info' | 'tip' | 'warning' | 'misconception';

const CALLOUTS: Record<Tone, { name: string; icon: typeof Info; classes: string }> = {
  info: { name: 'Information', icon: Info, classes: 'border-primary bg-primary-soft' },
  tip: { name: 'Tip', icon: Lightbulb, classes: 'border-success bg-success-soft' },
  warning: { name: 'Warning', icon: TriangleAlert, classes: 'border-warning bg-warning-soft' },
  misconception: { name: 'Common misconception', icon: XCircle, classes: 'border-danger bg-danger-soft' },
};

interface Context {
  media: Record<string, LessonFile>;
  /** Heading levels in the body start at 2; the page around it already uses h2 (sections) and h3 (topics). */
  headingOffset: number;
}

/**
 * A published lesson body (TipTap JSON, Learning Phase 9), drawn without the editor. Only the blocks of
 * contracts/lesson-blocks.json are drawn; anything else is skipped. The server has already checked the body, and no
 * part of it is used as HTML except KaTeX's own output for equations.
 */
export function LessonContent({
  body,
  media,
  headingOffset = 2,
  label,
}: {
  body: LessonNode;
  media: Record<string, LessonFile>;
  headingOffset?: number;
  label?: string;
}) {
  const ctx: Context = { media, headingOffset };
  return (
    <div className="lesson-body text-[16px] leading-relaxed" aria-label={label}>
      {children(body, ctx)}
    </div>
  );
}

function children(node: LessonNode, ctx: Context): ReactNode {
  return (node.content ?? []).map((child, i) => <Block key={i} node={child} ctx={ctx} />);
}

const str = (v: unknown) => (typeof v === 'string' ? v : '');

function Block({ node, ctx }: { node: LessonNode; ctx: Context }): ReactNode {
  const a = node.attrs ?? {};
  switch (node.type) {
    case 'paragraph':
      return <p>{inline(node)}</p>;
    case 'heading': {
      const level = Math.min(6, Math.max(2, Number(a.level) || 2) + ctx.headingOffset) as 2 | 3 | 4 | 5 | 6;
      const Tag = `h${level}` as const;
      return <Tag>{inline(node)}</Tag>;
    }
    case 'bulletList':
      return <ul>{children(node, ctx)}</ul>;
    case 'orderedList':
      return <ol start={typeof a.start === 'number' ? a.start : undefined}>{children(node, ctx)}</ol>;
    case 'listItem':
      return <li>{children(node, ctx)}</li>;
    case 'table':
      return (
        <div className="overflow-x-auto">
          <table>
            <tbody>{children(node, ctx)}</tbody>
          </table>
        </div>
      );
    case 'tableRow':
      return <tr>{children(node, ctx)}</tr>;
    case 'tableHeader':
      return <th scope="col">{children(node, ctx)}</th>;
    case 'tableCell':
      return <td>{children(node, ctx)}</td>;
    case 'horizontalRule':
      return <hr />;
    case 'image':
      return <Figure mediaKey={str(a.mediaKey)} alt={str(a.alt)} caption={str(a.caption)} ctx={ctx} />;
    case 'equation':
      return <Equation latex={str(a.latex)} />;
    case 'callout': {
      const tone = CALLOUTS[str(a.tone) as Tone] ?? CALLOUTS.info;
      const Icon = tone.icon;
      return (
        <aside aria-label={tone.name} className={cn('my-4 rounded-md border-l-4 px-4 py-2', tone.classes)}>
          <p className="flex items-center gap-1.5 text-[13px] font-semibold">
            <Icon aria-hidden="true" className="size-4" /> {tone.name}
          </p>
          {children(node, ctx)}
        </aside>
      );
    }
    case 'summary':
      return (
        <section aria-label="Summary" className="my-4 rounded-md border border-border bg-surface-2 px-4 py-2">
          <p className="text-[13px] font-semibold text-muted">Summary</p>
          {children(node, ctx)}
        </section>
      );
    case 'question':
      return <Question attrs={a} />;
    case 'download':
      return <Download mediaKey={str(a.mediaKey)} label={str(a.label)} ctx={ctx} />;
    default:
      return null;
  }
}

function inline(node: LessonNode): ReactNode {
  return (node.content ?? []).map((child, i) => {
    if (child.type === 'hardBreak') return <br key={i} />;
    if (child.type !== 'text' || !child.text) return null;
    let out: ReactNode = child.text;
    for (const mark of child.marks ?? []) {
      switch (mark.type) {
        case 'bold':
          out = <strong>{out}</strong>;
          break;
        case 'italic':
          out = <em>{out}</em>;
          break;
        case 'underline':
          out = <u>{out}</u>;
          break;
        case 'subscript':
          out = <sub>{out}</sub>;
          break;
        case 'superscript':
          out = <sup>{out}</sup>;
          break;
        case 'code':
          out = <code>{out}</code>;
          break;
        case 'link': {
          const href = str(mark.attrs?.href);
          // the server allows https and mailto only; anything else stays plain text
          if (/^(https:\/\/|mailto:)/.test(href)) {
            out = (
              <a href={href} target={href.startsWith('https:') ? '_blank' : undefined} rel="noopener noreferrer">
                {out}
              </a>
            );
          }
          break;
        }
      }
    }
    return <span key={i}>{out}</span>;
  });
}

function Figure({ mediaKey, alt, caption, ctx }: { mediaKey: string; alt: string; caption: string; ctx: Context }) {
  const file = ctx.media[mediaKey];
  if (!file) return null;
  return (
    <figure className="my-4">
      <img
        src={file.url}
        alt={alt}
        width={file.width ?? undefined}
        height={file.height ?? undefined}
        loading="lazy"
        className="mx-auto h-auto max-h-[28rem] max-w-full rounded-md"
      />
      {(caption || file.attribution) && (
        <figcaption className="mt-2 text-center text-[13px] text-muted">
          {caption}
          {caption && file.attribution && ' · '}
          {file.attribution}
        </figcaption>
      )}
    </figure>
  );
}

function Equation({ latex }: { latex: string }) {
  const html = typesetOrEmpty(latex);
  return html ? (
    // KaTeX output (trust off): KaTeX escapes the LaTeX itself
    <div role="math" aria-label={latex} className="my-3 overflow-x-auto" dangerouslySetInnerHTML={{ __html: html }} />
  ) : (
    <p>
      <code>{latex}</code>
    </p>
  );
}

function typesetOrEmpty(latex: string): string {
  try {
    return renderFormula(latex, true);
  } catch {
    return '';
  }
}

function Download({ mediaKey, label, ctx }: { mediaKey: string; label: string; ctx: Context }) {
  const file = ctx.media[mediaKey];
  if (!file) return null;
  const size =
    file.sizeBytes >= 1_048_576 ? `${(file.sizeBytes / 1_048_576).toFixed(1)} MB` : `${Math.ceil(file.sizeBytes / 1024)} KB`;
  return (
    <p className="my-3">
      <a
        href={file.url}
        download={file.fileName ?? undefined}
        className="flex items-center gap-3 rounded-lg border border-border p-3 no-underline hover:bg-surface-2"
      >
        <FileDown aria-hidden="true" className="size-5 flex-none text-primary" />
        <span>
          <span className="block font-semibold text-ink">{label || file.fileName || 'Download'}</span>
          <span className="text-[13px] text-muted">PDF, {size}</span>
        </span>
      </a>
    </p>
  );
}

interface QuestionAttrs {
  kind: 'MCQ' | 'SHORT';
  prompt: string;
  options: { text: string; correct: boolean }[];
  answer: string | null;
  hint: string | null;
  feedback: string | null;
}

/**
 * A practice question inside a lesson: learning material, not exam bank content, so its answer comes with the lesson
 * and opens when the student asks. Nothing is recorded.
 */
function Question({ attrs }: { attrs: Record<string, unknown> }) {
  const q = attrs as unknown as QuestionAttrs;
  const id = useId();
  const options = Array.isArray(q.options) ? q.options : [];
  const multiple = options.filter((o) => o.correct).length > 1;
  const [chosen, setChosen] = useState<number[]>([]);
  const [checked, setChecked] = useState(false);
  const [hint, setHint] = useState(false);
  const [shown, setShown] = useState(false);
  const right = checked && options.every((o, i) => o.correct === chosen.includes(i));
  const pick = (i: number) => {
    setChecked(false);
    setChosen((c) => (multiple ? (c.includes(i) ? c.filter((x) => x !== i) : [...c, i]) : [i]));
  };

  return (
    <div className="my-4 rounded-lg border border-border bg-surface-2 p-4">
      <fieldset>
        <legend className="flex items-start gap-1.5 font-semibold">
          <CircleHelp aria-hidden="true" className="mt-0.5 size-4 flex-none text-primary" />
          <span>
            <span className="sr-only">Question: </span>
            {q.prompt}
          </span>
        </legend>
        {q.kind === 'MCQ' && (
          <>
            {multiple && <p className="mt-1 text-[13px] text-muted">Choose all that apply.</p>}
            <ul className="mt-2 flex list-none flex-col gap-1.5 !pl-0">
              {options.map((o, i) => {
                const selected = chosen.includes(i);
                const mark = checked && (o.correct ? 'right' : selected ? 'wrong' : null);
                return (
                  <li key={i}>
                    <label
                      className={cn(
                        'flex cursor-pointer items-start gap-2 rounded-md border px-3 py-2 text-[15px]',
                        mark === 'right'
                          ? 'border-success bg-success-soft'
                          : mark === 'wrong'
                            ? 'border-danger bg-danger-soft'
                            : selected
                              ? 'border-primary bg-surface'
                              : 'border-border bg-surface',
                      )}
                    >
                      <input
                        type={multiple ? 'checkbox' : 'radio'}
                        name={id}
                        checked={selected}
                        onChange={() => pick(i)}
                        className="mt-1"
                      />
                      <span className="mr-auto">{o.text}</span>
                      {mark === 'right' && (
                        <span className="flex items-center gap-1 text-[13px] font-semibold text-success-ink">
                          <CheckCircle2 aria-hidden="true" className="size-4" /> Correct answer
                        </span>
                      )}
                      {mark === 'wrong' && (
                        <span className="flex items-center gap-1 text-[13px] font-semibold text-danger-ink">
                          <XCircle aria-hidden="true" className="size-4" /> Not this one
                        </span>
                      )}
                    </label>
                  </li>
                );
              })}
            </ul>
          </>
        )}
      </fieldset>
      <div className="mt-3 flex flex-wrap gap-2">
        {q.kind === 'MCQ' ? (
          <button
            type="button"
            className={buttonClasses('primary', 'sm')}
            disabled={chosen.length === 0}
            onClick={() => setChecked(true)}
          >
            Check answer
          </button>
        ) : (
          <button type="button" className={buttonClasses('primary', 'sm')} aria-expanded={shown} onClick={() => setShown(!shown)}>
            {shown ? 'Hide answer' : 'Show answer'}
          </button>
        )}
        {q.hint && (
          <button type="button" className={buttonClasses('secondary', 'sm')} aria-expanded={hint} onClick={() => setHint(!hint)}>
            {hint ? 'Hide hint' : 'Hint'}
          </button>
        )}
      </div>
      {hint && q.hint && <p className="mt-2 text-[14px] text-ink-2">Hint: {q.hint}</p>}
      <div aria-live="polite">
        {checked && (
          <p className={cn('mt-3 flex items-center gap-1.5 font-semibold', right ? 'text-success-ink' : 'text-danger-ink')}>
            {right ? <CheckCircle2 aria-hidden="true" className="size-4" /> : <XCircle aria-hidden="true" className="size-4" />}
            {right ? 'Correct.' : 'Not quite; the correct answer is marked.'}
          </p>
        )}
        {shown && q.answer && <p className="mt-3">Answer: {q.answer}</p>}
        {(checked || shown) && q.feedback && <p className="mt-1 text-[14px] text-ink-2">{q.feedback}</p>}
      </div>
    </div>
  );
}
