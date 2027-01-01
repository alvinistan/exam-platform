import type { LessonNode } from '@/features/learning/api';
import type { BlockKey } from './studioApi';

/** Native lesson JSON only. The server's LessonBody is still the authority when the draft is saved. */
export const MAX_IMPORT_BYTES = 512 * 1024;
const MAX_NODES = 20_000;
const MAX_DEPTH = 12;
const BLOCKS: Record<string, BlockKey> = {
  paragraph: 'paragraph', heading: 'heading', bulletList: 'list', orderedList: 'list',
  table: 'table', image: 'image', equation: 'equation', callout: 'callout', summary: 'summary',
  horizontalRule: 'divider', question: 'question', download: 'download',
};
const INLINE = ['text', 'hardBreak'];
const TEXT_BLOCKS = ['paragraph', 'bulletList', 'orderedList'];
const MARKS = ['bold', 'italic', 'underline', 'subscript', 'superscript', 'code', 'link'];
const ATTRS: Record<string, string[]> = {
  heading: ['level'], orderedList: ['start'], tableCell: ['colspan', 'rowspan', 'colwidth'],
  tableHeader: ['colspan', 'rowspan', 'colwidth'], image: ['mediaKey', 'alt', 'caption'],
  equation: ['latex'], callout: ['tone'], question: ['kind', 'prompt', 'options', 'answer', 'hint', 'feedback'],
  download: ['mediaKey', 'label'],
};

type Obj = Record<string, unknown>;
const object = (value: unknown): value is Obj => typeof value === 'object' && value !== null && !Array.isArray(value);
const has = (record: Obj, key: string) => Object.prototype.hasOwnProperty.call(record, key);
const fail = (path: string, message: string): never => { throw new Error(`${path}: ${message}`); };
const keys = (record: Obj, permitted: string[], path: string) => {
  for (const key of Object.keys(record)) {
    if (!permitted.includes(key)) fail(path, `Unexpected field "${key}".`);
  }
};
function field(value: unknown, max: number, path: string, required = false): string | null {
  if (value === undefined || value === null || value === '') {
    if (required) fail(path, 'Required text is missing.');
    return null;
  }
  if (typeof value !== 'string') return fail(path, 'Expected text.');
  if (value.length > max || (required && !value.trim())) fail(path, `Use ${required ? '1 to ' : 'at most '}${max} characters.`);
  return value;
}
const integer = (value: unknown, min: number, max: number) =>
  typeof value === 'number' && Number.isInteger(value) && value >= min && value <= max;
export function lessonImportSize(value: string) {
  return new TextEncoder().encode(value).length;
}

export interface LessonImport {
  body: LessonNode;
  mediaKeys: string[];
  questions: number;
}

export function parseLessonImport(source: string, allowed: readonly BlockKey[]): LessonImport {
  if (lessonImportSize(source) > MAX_IMPORT_BYTES) throw new Error('The JSON may be at most 512 KB.');
  let input: unknown;
  try { input = JSON.parse(source); } catch { throw new Error('Use valid JSON, not HTML or a Markdown code fence.'); }
  if (!object(input) || input.type !== 'doc') throw new Error('The JSON must be a TipTap document with type "doc" and a content array.');
  let count = 0;
  let questions = 0;
  const mediaKeys = new Set<string>();

  function visit(value: unknown, path: string, depth: number, parents: string[]): void {
    if (++count > MAX_NODES || depth > MAX_DEPTH) fail(path, 'The article is too large or deeply nested; split it into topics.');
    if (!object(value)) return fail(path, 'Expected a node object.');
    const type = value.type;
    if (typeof type !== 'string' || !parents.includes(type)) return fail(path, `Unsupported node "${String(type)}" in this position.`);
    keys(value, ['type', 'attrs', 'content', ...(type === 'text' ? ['text', 'marks'] : [])], path);
    const attrs = value.attrs === undefined ? {} : value.attrs;
    if (!object(attrs)) return fail(path, 'Attributes must be an object.');
    keys(attrs, has(ATTRS, type) ? ATTRS[type] ?? [] : [], `${path}.attrs`);
    const content = value.content === undefined ? [] : value.content;
    if (!Array.isArray(content)) return fail(path, 'Content must be an array.');
    const block = has(BLOCKS, type) ? BLOCKS[type] : undefined;
    if (block && !allowed.includes(block) &&
      !(type === 'paragraph' && (depth > 1 || content.length === 0))) {
      fail(path, `This section does not allow ${block} blocks. Enable the block in section settings first.`);
    }
    let children: string[] = [];
    let minimum = 0;
    let maximum = MAX_NODES;
    switch (type) {
      case 'doc': children = Object.keys(BLOCKS); minimum = 1; break;
      case 'heading':
        if (!integer(attrs.level, 2, 6)) fail(path, 'Headings use levels 2–6.');
        children = INLINE; break;
      case 'paragraph': children = INLINE; break;
      case 'orderedList':
        if (attrs.start !== undefined && !integer(attrs.start, 1, 10_000)) fail(path, 'Invalid list start.');
        // numbered and bulleted lists have the same child structure
        children = ['listItem']; minimum = 1; break;
      case 'bulletList': children = ['listItem']; minimum = 1; break;
      case 'listItem':
        if (!object(content[0]) || content[0].type !== 'paragraph') fail(path, 'A list item starts with a paragraph.');
        children = TEXT_BLOCKS; minimum = 1; break;
      case 'table': children = ['tableRow']; minimum = 1; maximum = 20; break;
      case 'tableRow': children = ['tableCell', 'tableHeader']; minimum = 1; maximum = 20; break;
      case 'tableCell':
      case 'tableHeader':
        if ((attrs.colspan ?? 1) !== 1 || (attrs.rowspan ?? 1) !== 1) fail(path, 'Merged cells are not supported.');
        if (attrs.colwidth != null) fail(path, 'Fixed table column widths are not supported in article imports.');
        children = ['paragraph']; minimum = 1; break;
      case 'callout':
        if (typeof attrs.tone !== 'string' || !['info', 'tip', 'warning', 'misconception'].includes(attrs.tone)) fail(path, 'Invalid callout tone.');
        children = TEXT_BLOCKS; minimum = 1; break;
      case 'summary': children = TEXT_BLOCKS; minimum = 1; break;
      case 'image': {
        const key = field(attrs.mediaKey, 36, path, true);
        if (!key || !/^[a-f0-9]{32}\.(png|jpg)$/.test(key)) return fail(path, 'Use an uploaded Edubito image media key, not a filename or URL.');
        field(attrs.alt, 500, `${path}.alt`, true);
        field(attrs.caption, 1000, `${path}.caption`);
        mediaKeys.add(key);
        break;
      }
      case 'download': {
        const key = field(attrs.mediaKey, 36, path, true);
        if (!key || !/^[a-f0-9]{32}\.pdf$/.test(key)) return fail(path, 'Use an uploaded Edubito PDF media key.');
        field(attrs.label, 200, `${path}.label`, true);
        mediaKeys.add(key);
        break;
      }
      case 'equation': field(attrs.latex, 2000, path, true); break;
      case 'question': {
        questions++;
        field(attrs.prompt, 2000, `${path}.prompt`, true);
        field(attrs.hint, 2000, `${path}.hint`);
        field(attrs.feedback, 2000, `${path}.feedback`);
        if (attrs.kind === 'SHORT') {
          field(attrs.answer, 2000, `${path}.answer`, true);
          if (attrs.options !== undefined && (!Array.isArray(attrs.options) || attrs.options.length !== 0)) fail(path, 'Short-answer questions have no options.');
        } else if (attrs.kind === 'MCQ') {
          field(attrs.answer, 2000, `${path}.answer`);
          const options = attrs.options;
          if (!Array.isArray(options) || options.length < 2 || options.length > 6) return fail(path, 'Use 2–6 MCQ options.');
          let correct = 0;
          for (const opt of options) {
            if (!object(opt)) return fail(path, 'Each option must be an object.');
            keys(opt, ['text', 'correct'], path);
            field(opt.text, 500, `${path}.option`, true);
            if (typeof opt.correct !== 'boolean') fail(path, 'Each option needs a Boolean correct flag.');
            if (opt.correct === true) correct++;
          }
          if (correct === 0) fail(path, 'Mark at least one option correct.');
        } else fail(path, 'Question kind must be SHORT or MCQ.');
        break;
      }
      case 'text': {
        if (typeof value.text !== 'string' || !value.text.length || value.text.length > 20_000) fail(path, 'Text runs need 1–20,000 characters.');
        const marks = value.marks === undefined ? [] : value.marks;
        if (!Array.isArray(marks)) return fail(path, 'Marks must be an array.');
        const seen = new Set<string>();
        for (const mark of marks) {
          if (!object(mark) || typeof mark.type !== 'string' || !MARKS.includes(mark.type) || seen.has(mark.type)) return fail(path, 'Unknown or duplicate text formatting.');
          seen.add(mark.type);
          keys(mark, ['type', 'attrs'], path);
          if (mark.type === 'link') {
            if (!object(mark.attrs)) return fail(path, 'A link needs attributes.');
            keys(mark.attrs, ['href'], path);
            const href = mark.attrs.href;
            if (typeof href !== 'string' || !/^(https:\/\/[^\s<>"]{1,2000}|mailto:[^\s<>"]{1,320})$/.test(href)) fail(path, 'Links must use HTTPS or mailto.');
          } else if (mark.attrs !== undefined && (!object(mark.attrs) || Object.keys(mark.attrs).length)) fail(path, 'Unexpected mark attributes.');
        }
        break;
      }
    }
    if (!children.length && content.length) fail(path, 'This node cannot contain nested content.');
    if (content.length < minimum || content.length > maximum) fail(path, 'Invalid number of child nodes.');
    content.forEach((child, i) => visit(child, `${path}.content[${i}]`, depth + 1, children));
  }

  visit(input, 'doc', 0, ['doc']);
  if (mediaKeys.size > 100) throw new Error('Import at most 100 media references per article.');
  return { body: input as unknown as LessonNode, mediaKeys: [...mediaKeys], questions };
}

