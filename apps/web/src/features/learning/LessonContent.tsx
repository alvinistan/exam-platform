import { useEffect, useId, useState, type ReactNode } from 'react';
import { flushSync } from 'react-dom';
import { CheckCircle2, ChevronDown, ChevronRight, CircleHelp, FileDown, ImageOff, Info, Lightbulb, TriangleAlert, XCircle, ZoomIn } from 'lucide-react';
import { Dialog, buttonClasses } from '@/components/ui';
import { cn } from '@/lib/cn';
import type { LessonFile, LessonNode } from './api';
// KaTeX's stylesheet hides the MathML copy that screen readers use; without it the formula shows twice.

type Tone = 'info' | 'tip' | 'warning' | 'misconception';

const CALLOUTS: Record<Tone, { name: string; icon: typeof Info; classes: string }> = {
  info: { name: 'Information', icon: Info, classes: 'border-info bg-info-soft' },
  tip: { name: 'Tip', icon: Lightbulb, classes: 'border-success bg-success-soft' },
  warning: { name: 'Warning', icon: TriangleAlert, classes: 'border-warning bg-warning-soft' },
  misconception: { name: 'Common misconception', icon: XCircle, classes: 'border-danger bg-danger-soft' },
};

interface Context {
  media: Record<string, LessonFile>;
  /** Heading levels in the body start at 2; the page around it already uses h2 (sections) and h3 (topics). */
  headingOffset: number;
  /** Ids for the headings the contents list links to. */
  ids: Map<LessonNode, string>;
}

/** A body's headings in reading order, wherever they sit. */
function headingsOf(node: LessonNode): LessonNode[] {
  return (node.content ?? []).flatMap((n) => (n.type === 'heading' ? [n] : headingsOf(n)));
}

const textOf = (node: LessonNode): string => (node.text ?? '') + (node.content ?? []).map(textOf).join('');

/** From this many headings on, a lesson is long enough for a contents list. */
const CONTENTS_FROM = 3;

type OutlineEntry =
  | { kind: 'block'; node: LessonNode }
  | { kind: 'section'; node: LessonNode; level: number; items: OutlineEntry[] };

/** Associate each top-level heading with the blocks until the next heading of equal or higher rank. */
function lessonOutline(nodes: LessonNode[]): OutlineEntry[] {
  const root: OutlineEntry[] = [];
  const stack: Extract<OutlineEntry, { kind: 'section' }>[] = [];
  for (const node of nodes) {
    if (node.type === 'heading' && textOf(node).trim()) {
      const level = Number(node.attrs?.level) || 2;
      while (stack.length && (stack[stack.length - 1]?.level ?? 0) >= level) stack.pop();
      const entry: Extract<OutlineEntry, { kind: 'section' }> = { kind: 'section', node, level, items: [] };
      (stack[stack.length - 1]?.items ?? root).push(entry);
      stack.push(entry);
    } else {
      (stack[stack.length - 1]?.items ?? root).push({ kind: 'block', node });
    }
  }
  return root;
}

/** Find all section headings that must be opened to reveal a table-of-contents target. */
function sectionPath(entries: OutlineEntry[], heading: LessonNode): LessonNode[] | null {
  for (const entry of entries) {
    if (entry.kind === 'section') {
      if (entry.node === heading) return [entry.node];
      const child = sectionPath(entry.items, heading);
      if (child) return [entry.node, ...child];
    } else if (headingsOf(entry.node).includes(heading)) {
      return [];
    }
  }
  return null;
}

type SectionState = {
  collapsed: ReadonlySet<string>;
  toggle: (id: string) => void;
};

function Outline({ items, ctx, state }: { items: OutlineEntry[]; ctx: Context; state: SectionState }): ReactNode {
  return items.map((entry, index) =>
    entry.kind === 'block' ? (
      <Block key={index} node={entry.node} ctx={ctx} />
    ) : (
      <HeadingSection key={ctx.ids.get(entry.node) ?? index} entry={entry} ctx={ctx} state={state} />
    ),
  );
}

function HeadingSection({
  entry, ctx, state,
}: {
  entry: Extract<OutlineEntry, { kind: 'section' }>;
  ctx: Context;
  state: SectionState;
}) {
  const id = ctx.ids.get(entry.node) ?? '';
  const name = textOf(entry.node);
  const level = Math.min(6, Math.max(2, entry.level) + ctx.headingOffset) as 2 | 3 | 4 | 5 | 6;
  const Tag = `h${level}` as const;
  if (!entry.items.length || !id) return <Block node={entry.node} ctx={ctx} />;
  const open = !state.collapsed.has(id);
  const hasLink = (entry.node.content ?? []).some((child) => child.marks?.some((mark) => mark.type === 'link'));
  const arrow = <ChevronRight aria-hidden="true" className={cn('size-4 flex-none text-muted motion-safe:transition-transform', open && 'rotate-90')} />;
  const buttonClass = 'flex min-h-11 items-center gap-2 rounded-md text-left hover:text-primary focus-visible:outline-2 focus-visible:outline-primary';
  return (
    <section>
      <Tag id={id} aria-label={name} className="scroll-mt-24">
        {hasLink ? (
          <span className="flex items-center gap-2">
            <button type="button" className={buttonClass} aria-label={`Toggle section: ${name}`} aria-expanded={open} aria-controls={`${id}-panel`} onClick={() => state.toggle(id)}>{arrow}</button>
            <span>{inline(entry.node)}</span>
          </span>
        ) : (
          <button type="button" className={cn(buttonClass, 'w-full')} aria-label={`Toggle section: ${name}`} aria-expanded={open} aria-controls={`${id}-panel`} onClick={() => state.toggle(id)}>
            {arrow}<span>{inline(entry.node)}</span>
          </button>
        )}
      </Tag>
      <div id={`${id}-panel`} hidden={!open} className="space-y-3">
        <Outline items={entry.items} ctx={ctx} state={state} />
      </div>
    </section>
  );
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
  const prefix = useId();
  const [collapsed, setCollapsed] = useState<Set<string>>(() => new Set());
  const outline = lessonOutline(body.content ?? []);
  const headings = headingsOf(body).filter((h) => textOf(h).trim() !== '');
  const ctx: Context = { media, headingOffset, ids: new Map(headings.map((h, i) => [h, `${prefix}h${i}`])) };
  const top = Math.min(...headings.map((h) => Number(h.attrs?.level) || 2));
  const state: SectionState = {
    collapsed,
    toggle: (id) => setCollapsed((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    }),
  };
  const reveal = (heading: LessonNode) => {
    const path = sectionPath(outline, heading) ?? [];
    // Open the target and its ancestors before the native anchor scroll runs.
    flushSync(() => setCollapsed((prev) => {
      const next = new Set(prev);
      for (const node of path) {
        const id = ctx.ids.get(node);
        if (id) next.delete(id);
      }
      return next;
    }));
  };
  return (
    <>
      {headings.length >= CONTENTS_FROM && (
        <details className="group rounded-md border border-border bg-surface">
          <summary className="flex min-h-11 cursor-pointer list-none items-center justify-between gap-3 px-4 py-2 text-[15px] font-semibold [&::-webkit-details-marker]:hidden">
            In this lesson
            <ChevronDown aria-hidden="true" className="size-4 text-muted group-open:rotate-180 motion-safe:transition-transform" />
          </summary>
          <ol className="flex flex-col px-4 pb-3">
            {headings.map((h) => (
              <li key={ctx.ids.get(h)} className={(Number(h.attrs?.level) || 2) > top ? 'pl-4' : undefined}>
                <a href={`#${ctx.ids.get(h) ?? ''}`} onClick={() => reveal(h)} className="block py-1.5 text-[15px]">
                  {textOf(h)}
                </a>
              </li>
            ))}
          </ol>
        </details>
      )}
      <div className="lesson-body text-[17px] leading-[1.7]" role="group" aria-label={label}>
        <Outline items={outline} ctx={ctx} state={state} />
      </div>
    </>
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
      return (
        <Tag id={ctx.ids.get(node)} className="scroll-mt-6">
          {inline(node)}
        </Tag>
      );
    }
    case 'bulletList':
      return <ul>{children(node, ctx)}</ul>;
    case 'orderedList':
      return <ol start={typeof a.start === 'number' ? a.start : undefined}>{children(node, ctx)}</ol>;
    case 'listItem':
      return <li>{children(node, ctx)}</li>;
    case 'table': {
      const columns = Math.max(0, ...(node.content ?? []).map((row) => row.content?.length ?? 0));
      return (
        // scrolls inside itself on a narrow screen, by touch or with the arrow keys
        <div role="region" aria-label="Table" tabIndex={0} className="overflow-x-auto">
          <table style={columns > 2 ? { minWidth: `${columns * 8.5}rem` } : undefined}>
            <tbody>{children(node, ctx)}</tbody>
          </table>
        </div>
      );
    }
    case 'tableRow': {
      // a header cell beside ordinary cells names its row; in a row of headers it names its column
      const scope = (node.content ?? []).some((c) => c.type === 'tableCell') ? 'row' : 'col';
      return (
        <tr>
          {(node.content ?? []).map((cell, i) =>
            cell.type === 'tableHeader' ? (
              <th key={i} scope={scope}>
                {children(cell, ctx)}
              </th>
            ) : (
              <Block key={i} node={cell} ctx={ctx} />
            ),
          )}
        </tr>
      );
    }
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

/** A picture with its caption. It opens larger on request; one that can't be shown says what it would have shown. */
function Figure({ mediaKey, alt, caption, ctx }: { mediaKey: string; alt: string; caption: string; ctx: Context }) {
  const file = ctx.media[mediaKey];
  const [failed, setFailed] = useState<string | null>(null);
  const [large, setLarge] = useState(false);
  const credit = file?.attribution ?? '';
  return (
    <figure className="my-6">
      {!file || failed === file.url ? (
        <div className="flex items-start gap-3 rounded-md border border-border bg-surface-2 p-4 text-[15px]">
          <ImageOff aria-hidden="true" className="mt-0.5 size-5 flex-none text-muted" />
          <p>
            <span className="font-semibold">This picture didn’t load.</span>
            {alt && ` It shows: ${alt}`}
          </p>
        </div>
      ) : (
        <>
          <img
            src={file.url}
            alt={alt}
            width={file.width ?? undefined}
            height={file.height ?? undefined}
            loading="lazy"
            onError={() => setFailed(file.url)}
            className="mx-auto h-auto max-h-[32rem] w-auto max-w-full rounded-md bg-white"
          />
          <button
            type="button"
            onClick={() => setLarge(true)}
            aria-label={`View larger: ${alt || caption || 'picture'}`}
            className={buttonClasses('ghost', 'sm', 'mx-auto mt-1 flex')}
          >
            <ZoomIn aria-hidden="true" className="size-4" /> View larger
          </button>
          <Dialog open={large} onClose={() => setLarge(false)} title={caption || alt || 'Picture'} className="w-[min(1000px,calc(100vw-32px))]">
            <div role="region" aria-label="Enlarged picture" tabIndex={0} className="max-h-[70dvh] overflow-auto">
              <img src={file.url} alt={alt} className="h-auto w-full min-w-[640px] bg-white" />
            </div>
          </Dialog>
        </>
      )}
      {(caption || credit) && (
        <figcaption className="mt-1 text-center text-[14px] text-muted">
          {caption}
          {caption && credit && ' · '}
          {credit}
        </figcaption>
      )}
    </figure>
  );
}

/** The formula engine is large, so it downloads only with a lesson's first formula. If it can't, the source shows. */
async function typeset(latex: string): Promise<string> {
  try {
    const [{ renderFormula }] = await Promise.all([import('@/lib/mathCheck'), import('katex/dist/katex.min.css')]);
    return renderFormula(latex, true);
  } catch {
    return '';
  }
}

function Equation({ latex }: { latex: string }) {
  const [done, setDone] = useState<{ latex: string; html: string } | null>(null);
  useEffect(() => {
    let current = true;
    void typeset(latex).then((html) => {
      if (current) setDone({ latex, html });
    });
    return () => {
      current = false;
    };
  }, [latex]);
  if (done?.latex !== latex) return <div role="math" aria-label={latex} className="my-3 min-h-14" />;
  return done.html ? (
    // KaTeX output (trust off): KaTeX escapes the LaTeX itself
    <div role="math" aria-label={latex} className="my-3 overflow-x-auto" dangerouslySetInnerHTML={{ __html: done.html }} />
  ) : (
    <p>
      <code>{latex}</code>
    </p>
  );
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
  const [expanded, setExpanded] = useState(true);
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
      <button
        type="button"
        id={`${id}-title`}
        aria-label={`Question: ${q.prompt}`}
        aria-expanded={expanded}
        aria-controls={`${id}-body`}
        onClick={() => setExpanded(!expanded)}
        className="flex min-h-11 w-full items-start gap-2 rounded-md text-left font-semibold focus-visible:outline-2 focus-visible:outline-primary"
      >
        <CircleHelp aria-hidden="true" className="mt-1 size-4 flex-none text-primary" />
        <span className="flex-1"><span className="sr-only">Question: </span>{q.prompt}</span>
        <ChevronRight aria-hidden="true" className={cn('mt-1 size-4 flex-none text-muted', expanded && 'rotate-90')} />
      </button>
      <div id={`${id}-body`} hidden={!expanded}>
        <fieldset aria-labelledby={`${id}-title`}>
          {q.kind === 'SHORT' && !shown && (
            <p className="mt-1 text-[14px] text-muted">Try to answer from memory before you look.</p>
          )}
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
            <button type="button" className={buttonClasses('primary', 'sm')} aria-expanded={shown} aria-controls={`${id}-answer`} onClick={() => setShown(!shown)}>
              {shown ? 'Hide answer' : 'Show answer'}
              <ChevronDown aria-hidden="true" className={cn('size-4', shown && 'rotate-180')} />
            </button>
          )}
          {q.hint && (
            <button type="button" className={buttonClasses('secondary', 'sm')} aria-expanded={hint} aria-controls={`${id}-hint`} onClick={() => setHint(!hint)}>
              {hint ? 'Hide hint' : 'Hint'}
              <ChevronDown aria-hidden="true" className={cn('size-4', hint && 'rotate-180')} />
            </button>
          )}
        </div>
        <div id={`${id}-hint`}>{hint && q.hint && <p className="mt-2 text-[14px] text-ink-2">Hint: {q.hint}</p>}</div>
        <div id={`${id}-answer`} aria-live="polite">
          {checked && (
            <p className={cn('mt-3 flex items-center gap-1.5 font-semibold', right ? 'text-success-ink' : 'text-danger-ink')}>
              {right ? <CheckCircle2 aria-hidden="true" className="size-4" /> : <XCircle aria-hidden="true" className="size-4" />}
              {right ? 'Correct.' : 'Not quite; the correct answer is marked.'}
            </p>
          )}
          {(checked || shown) && q.answer && (
            <p className="mt-3 rounded-md border-l-4 border-primary bg-surface px-3 py-2">
              <span className="font-semibold">Answer:</span> {q.answer}
            </p>
          )}
          {(checked || shown) && q.feedback && q.feedback !== q.answer && <p className="mt-1 text-[14px] text-ink-2">{q.feedback}</p>}
        </div>
      </div>
    </div>
  );
}
