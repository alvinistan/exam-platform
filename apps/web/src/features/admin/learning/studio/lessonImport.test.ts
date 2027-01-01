import { parseLessonImport, MAX_IMPORT_BYTES } from './lessonImport';
import type { BlockKey } from './studioApi';

const allowed: BlockKey[] = ['paragraph', 'heading', 'question', 'image', 'list', 'table'];
const question = {
  type: 'question',
  attrs: { kind: 'SHORT', prompt: 'What is osmosis?', options: [], answer: 'Movement of water.', hint: 'Think water.' },
};
function article(...content: unknown[]) {
  return JSON.stringify({ type: 'doc', content });
}

describe('native lesson article import', () => {
  it('preserves native questions and registered-media references', () => {
    const key = 'a'.repeat(32) + '.png';
    const source = article(
      { type: 'heading', attrs: { level: 2 }, content: [{ type: 'text', text: 'Water' }] },
      question,
      { type: 'image', attrs: { mediaKey: key, alt: 'Water molecules' } },
    );
    const result = parseLessonImport(source, allowed);
    expect(result.questions).toBe(1);
    expect(result.mediaKeys).toEqual([key]);
    expect(result.body).toEqual(JSON.parse(source));
  });

  it('rejects disabled sections, missing answers and malformed MCQs', () => {
    expect(() => parseLessonImport(article(question), ['paragraph'])).toThrow(/does not allow question/);
    expect(() => parseLessonImport(article({ ...question, attrs: { ...question.attrs, answer: '' } }), allowed)).toThrow(/Required text/);
    expect(() => parseLessonImport(article({
      type: 'question',
      attrs: { kind: 'MCQ', prompt: 'Pick one', options: [{ text: 'A', correct: false }, { text: 'B', correct: false }] },
    }), allowed)).toThrow(/Mark at least one/);
  });

  it('refuses unsupported blocks, unsafe hrefs, arbitrary image URLs and oversized input', () => {
    expect(() => parseLessonImport('<p>Text</p>', allowed)).toThrow(/valid JSON/);
    expect(() => parseLessonImport(article({ type: 'iframe', attrs: { src: 'https://example.com' } }), allowed)).toThrow(/Unsupported node/);
    expect(() => parseLessonImport(article({ type: 'image', attrs: { mediaKey: 'https://example.com/a.png', alt: 'A' } }), allowed)).toThrow();
    expect(() => parseLessonImport(article({
      type: 'paragraph', content: [{ type: 'text', text: 'click', marks: [{ type: 'link', attrs: { href: 'javascript:alert(1)' } }] }],
    }), allowed)).toThrow(/HTTPS or mailto/);
    expect(() => parseLessonImport(' '.repeat(MAX_IMPORT_BYTES + 1), allowed)).toThrow(/512 KB/);
  });

  it('rejects deeply nested content, invalid headings and merged table cells', () => {
    let list: unknown = { type: 'paragraph', content: [{ type: 'text', text: 'Nested' }] };
    for (let i = 0; i < 8; i++) list = { type: 'bulletList', content: [{ type: 'listItem', content: [{ type: 'paragraph' }, list] }] };
    expect(() => parseLessonImport(article(list), allowed)).toThrow(/deeply nested/);
    expect(() => parseLessonImport(article({ type: 'heading', attrs: { level: 1 } }), allowed)).toThrow(/2–6/);
    expect(() => parseLessonImport(article({ type: 'table', content: [
      { type: 'tableRow', content: [{ type: 'tableCell', attrs: { colspan: 2 }, content: [{ type: 'paragraph' }] }] },
    ] }), allowed)).toThrow(/Merged cells/);
  });
});

