import { categoryNursing } from '@/test/fixtures';
import type { LearningTree, PublicNode } from './api';
import { coursesOf, plainTitle } from './courses';

const board = { ...categoryNursing, id: 'cam', name: 'Cambridge', slug: 'cambridge' };
const node = (id: string, parentId: string | null, depth: number, title: string): PublicNode => ({
  id,
  parentId,
  depth,
  title,
  slug: id,
  description: null,
  position: 0,
  externalId: null,
  free: null,
});
const tree = (chapterDepth: number, nodes: PublicNode[]): LearningTree => ({
  categoryId: 'cam',
  levels: [0, 1, 2].map((depth) => ({
    depth,
    key: `l${depth}`,
    name: `Level ${depth}`,
    pluralName: `Levels ${depth}`,
    chapter: depth === chapterDepth,
    sections: depth === chapterDepth + 1,
  })),
  nodes,
});
const titles = (t: LearningTree) => coursesOf(board, t).map((c) => c.title);

describe('plainTitle', () => {
  it.each([
    ['C01 - Cell structure', 'Cell structure'],
    ['C01-S01 - Microscope images', 'Microscope images'],
    ['C01–S02: Organelles', 'C01–S02: Organelles'],
    ['Cell structure', 'Cell structure'],
    ['C3 and C4 plants', 'C3 and C4 plants'],
    ['C14 dating', 'C14 dating'],
  ])('%s → %s', (stored, shown) => {
    expect(plainTitle(stored)).toBe(shown);
  });
});

describe('coursesOf', () => {
  it('joins the board and the subject', () => {
    expect(titles(tree(1, [node('b', null, 0, 'Biology'), node('c', 'b', 1, 'Cells')]))).toEqual(['Cambridge Biology']);
  });
  it('uses the subject’s own name when it already says the board', () => {
    const full = 'Cambridge International AS & A Level Biology (9700)';
    expect(titles(tree(1, [node('b', null, 0, full), node('c', 'b', 1, 'Cells')]))).toEqual([full]);
  });
  it('names every level above the chapters', () => {
    const nodes = [node('a', null, 0, 'A Level'), node('b', 'a', 1, 'Biology'), node('c', 'b', 2, 'Cells')];
    expect(titles(tree(2, nodes))).toEqual(['Cambridge A Level Biology']);
  });
  it('treats the category as the course when chapters sit directly in it', () => {
    expect(coursesOf(board, tree(0, [node('c', null, 0, 'Cells')]))).toMatchObject([{ id: 'cam', title: 'Cambridge', to: '/learn/cambridge' }]);
  });
  it('leaves out a subject with no published chapters', () => {
    expect(titles(tree(1, [node('b', null, 0, 'Biology')]))).toEqual([]);
  });
});
