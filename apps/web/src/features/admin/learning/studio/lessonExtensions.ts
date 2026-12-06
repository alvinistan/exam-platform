import { mergeAttributes, Node, ReactNodeViewRenderer, type AnyExtension } from '@tiptap/react';
import StarterKit from '@tiptap/starter-kit';
import { BulletList, ListItem, OrderedList } from '@tiptap/extension-list';
import { Table, TableCell, TableHeader, TableRow } from '@tiptap/extension-table';
import Subscript from '@tiptap/extension-subscript';
import Superscript from '@tiptap/extension-superscript';
import { CALLOUT_NAMES, type CalloutTone } from './lessonContext';
import { DownloadView, EquationView, ImageView, QuestionView } from './LessonNodeViews';
import type { BlockKey } from './studioApi';

const atom = (name: string) => ({ name, group: 'block', atom: true, draggable: true, selectable: true });

export const LessonImage = Node.create({
  ...atom('image'),
  addAttributes: () => ({ mediaKey: { default: null }, alt: { default: '' }, caption: { default: null } }),
  parseHTML: () => [{ tag: 'figure[data-lesson-image]' }],
  renderHTML: ({ HTMLAttributes }) => ['figure', mergeAttributes({ 'data-lesson-image': '' }, HTMLAttributes)],
  addNodeView: () => ReactNodeViewRenderer(ImageView),
});

export const Equation = Node.create({
  ...atom('equation'),
  addAttributes: () => ({ latex: { default: '' } }),
  parseHTML: () => [{ tag: 'div[data-equation]' }],
  renderHTML: ({ HTMLAttributes }) => ['div', mergeAttributes({ 'data-equation': '' }, HTMLAttributes)],
  addNodeView: () => ReactNodeViewRenderer(EquationView),
});

export const Question = Node.create({
  ...atom('question'),
  addAttributes: () => ({
    kind: { default: 'MCQ' },
    prompt: { default: '' },
    options: { default: [] },
    answer: { default: null },
    hint: { default: null },
    feedback: { default: null },
  }),
  parseHTML: () => [{ tag: 'div[data-question]' }],
  renderHTML: ({ HTMLAttributes }) => ['div', mergeAttributes({ 'data-question': '' }, HTMLAttributes)],
  addNodeView: () => ReactNodeViewRenderer(QuestionView),
});

export const Download = Node.create({
  ...atom('download'),
  addAttributes: () => ({ mediaKey: { default: null }, label: { default: '' } }),
  parseHTML: () => [{ tag: 'div[data-download]' }],
  renderHTML: ({ HTMLAttributes }) => ['div', mergeAttributes({ 'data-download': '' }, HTMLAttributes)],
  addNodeView: () => ReactNodeViewRenderer(DownloadView),
});

const TONE_CLASSES: Record<CalloutTone, string> = {
  info: 'border-primary bg-primary-soft',
  tip: 'border-success bg-success-soft',
  warning: 'border-warning bg-warning-soft',
  misconception: 'border-danger bg-danger-soft',
};

function makeCallout(content: string) {
  return Node.create({
    name: 'callout',
    group: 'block',
    content,
    defining: true,
    addAttributes: () => ({
      tone: {
        default: 'info',
        parseHTML: (el) => el.getAttribute('data-callout') ?? 'info',
        renderHTML: (attrs) => ({ 'data-callout': attrs.tone as string }),
      },
    }),
    parseHTML: () => [{ tag: 'aside[data-callout]' }],
    renderHTML: ({ node, HTMLAttributes }) => [
      'aside',
      mergeAttributes(HTMLAttributes, {
        class: `my-4 rounded-md border-l-4 px-4 py-2 ${TONE_CLASSES[node.attrs.tone as CalloutTone] ?? TONE_CLASSES.info}`,
        'aria-label': CALLOUT_NAMES[node.attrs.tone as CalloutTone] ?? 'Callout',
      }),
      0,
    ],
  });
}

function makeSummary(content: string) {
  return Node.create({
    name: 'summary',
    group: 'block',
    content,
    defining: true,
    parseHTML: () => [{ tag: 'section[data-summary]' }],
    renderHTML: ({ HTMLAttributes }) => [
      'section',
      mergeAttributes(HTMLAttributes, {
        'data-summary': '',
        class: 'my-4 rounded-md border border-border bg-surface-2 px-4 py-2',
        'aria-label': 'Summary',
      }),
      0,
    ],
  });
}

/**
 * The editor's schema for a section: only the blocks it allows exist, so pasted content can't bring in anything else.
 * The server checks the same rules again (content-service LessonBody).
 */
export function lessonExtensions(allowed: readonly BlockKey[]): AnyExtension[] {
  const has = (k: BlockKey) => allowed.includes(k);
  const lists = has('list');
  const inner = lists ? '(paragraph | bulletList | orderedList)+' : 'paragraph+';
  const extensions: AnyExtension[] = [
    StarterKit.configure({
      heading: has('heading') ? { levels: [2, 3, 4, 5, 6] } : false,
      bulletList: false,
      orderedList: false,
      listItem: false,
      listKeymap: lists ? {} : false,
      blockquote: false,
      codeBlock: false,
      strike: false,
      horizontalRule: has('divider') ? {} : false,
      link: {
        openOnClick: false,
        autolink: false,
        protocols: ['mailto'],
        isAllowedUri: (url) => /^(https:\/\/|mailto:)/.test(url),
      },
    }),
    Subscript,
    Superscript,
  ];
  if (lists) {
    extensions.push(BulletList, OrderedList, ListItem.extend({ content: 'paragraph (paragraph | bulletList | orderedList)*' }));
  }
  if (has('table')) {
    extensions.push(
      Table.configure({ resizable: false }),
      TableRow,
      TableHeader.extend({ content: 'paragraph+' }),
      TableCell.extend({ content: 'paragraph+' }),
    );
  }
  if (has('image')) extensions.push(LessonImage);
  if (has('equation')) extensions.push(Equation);
  if (has('callout')) extensions.push(makeCallout(inner));
  if (has('summary')) extensions.push(makeSummary(inner));
  if (has('question')) extensions.push(Question);
  if (has('download')) extensions.push(Download);
  return extensions;
}

export const ALL_BLOCKS: BlockKey[] = [
  'heading',
  'paragraph',
  'list',
  'table',
  'image',
  'equation',
  'callout',
  'summary',
  'divider',
  'question',
  'download',
];
