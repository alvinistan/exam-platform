import type { JSONContent } from '@tiptap/react';

/** One line of a comparison: unchanged, only in the newer version, or only in the older one. */
export interface DiffLine {
  kind: 'same' | 'added' | 'removed';
  text: string;
}

function text(node: JSONContent): string {
  if (node.type === 'text') return node.text ?? '';
  if (node.type === 'hardBreak') return ' ';
  return (node.content ?? []).map(text).join(node.type === 'tableRow' ? ' | ' : '');
}

const a = (n: JSONContent, key: string) => {
  const v = (n.attrs as Record<string, unknown> | undefined)?.[key];
  return typeof v === 'string' ? v : '';
};

/** A lesson body as lines a person can compare: one per block, list item and table row. */
export function lessonLines(body: JSONContent | null | undefined): string[] {
  const out: string[] = [];
  const walk = (n: JSONContent, prefix: string) => {
    switch (n.type) {
      case 'heading':
        out.push(`${prefix}Heading: ${text(n)}`);
        return;
      case 'paragraph':
        if (text(n).trim()) out.push(prefix + text(n));
        return;
      case 'bulletList':
      case 'orderedList':
        (n.content ?? []).forEach((item) => (item.content ?? []).forEach((c) => walk(c, `${prefix}• `)));
        return;
      case 'table':
        (n.content ?? []).forEach((row) => out.push(`${prefix}Table row: ${text(row)}`));
        return;
      case 'image':
        out.push(`${prefix}Image: ${a(n, 'alt')}${a(n, 'caption') ? ` (${a(n, 'caption')})` : ''} [${a(n, 'mediaKey')}]`);
        return;
      case 'equation':
        out.push(`${prefix}Equation: ${a(n, 'latex')}`);
        return;
      case 'download':
        out.push(`${prefix}Download: ${a(n, 'label')} [${a(n, 'mediaKey')}]`);
        return;
      case 'horizontalRule':
        out.push(`${prefix}Divider`);
        return;
      case 'question': {
        const attrs = (n.attrs ?? {}) as { prompt?: string; options?: { text: string; correct: boolean }[]; answer?: string };
        out.push(`${prefix}Question: ${attrs.prompt ?? ''}`);
        (attrs.options ?? []).forEach((o) => out.push(`${prefix}  Option: ${o.text}${o.correct ? ' (correct)' : ''}`));
        if (attrs.answer) out.push(`${prefix}  Answer: ${attrs.answer}`);
        return;
      }
      case 'callout':
        (n.content ?? []).forEach((c) => walk(c, `${prefix}${a(n, 'tone') || 'info'} callout: `));
        return;
      case 'summary':
        (n.content ?? []).forEach((c) => walk(c, `${prefix}Summary: `));
        return;
      default:
        (n.content ?? []).forEach((c) => walk(c, prefix));
    }
  };
  if (body) walk(body, '');
  return out;
}

/** The lines of `before` and `after` matched by longest common subsequence. */
export function diffLines(before: string[], after: string[]): DiffLine[] {
  const n = before.length;
  const m = after.length;
  // lcs[i * (m + 1) + j]: the longest common run of before[i..] and after[j..]
  const lcs = new Uint32Array((n + 1) * (m + 1));
  const at = (i: number, j: number) => lcs[i * (m + 1) + j] ?? 0;
  for (let i = n - 1; i >= 0; i--) {
    for (let j = m - 1; j >= 0; j--) {
      lcs[i * (m + 1) + j] = before[i] === after[j] ? at(i + 1, j + 1) + 1 : Math.max(at(i + 1, j), at(i, j + 1));
    }
  }
  const out: DiffLine[] = [];
  let i = 0;
  let j = 0;
  while (i < n || j < m) {
    const b = before[i];
    const a = after[j];
    if (i < n && j < m && b === a) {
      out.push({ kind: 'same', text: b ?? '' });
      i++;
      j++;
    } else if (j >= m || (i < n && at(i + 1, j) >= at(i, j + 1))) {
      out.push({ kind: 'removed', text: b ?? '' });
      i++;
    } else {
      out.push({ kind: 'added', text: a ?? '' });
      j++;
    }
  }
  return out;
}
