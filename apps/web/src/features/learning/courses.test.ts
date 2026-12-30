import { categoryNursing } from '@/test/fixtures';
import type { LearningTree, PublicNode } from './api';
import { bySubject, coursesOf, exploreLabel, onlySubject, plainTitle } from './courses';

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

  it('keeps the parts of a subject together, numbered as one', () => {
    const base = tree(2, [
      node('b', null, 0, 'Biology (9700)'),
      node('as', 'b', 1, 'AS Level'),
      node('c1', 'as', 2, '1. Cells'),
      node('c2', 'as', 2, '2. Enzymes'),
      node('a', 'b', 1, 'A Level'),
      node('c3', 'a', 2, '3. Energy'),
    ]);
    const parts = coursesOf(board, { ...base, levels: base.levels.map((l) => ({ ...l, part: l.depth === 1 })) });
    expect(parts).toMatchObject([
      { title: 'Cambridge Biology (9700): AS Level', part: 'AS Level', firstNumber: 1, to: '/learn/cambridge?course=as' },
      { title: 'Cambridge Biology (9700): A Level', part: 'A Level', firstNumber: 3, to: '/learn/cambridge?course=a' },
    ]);
    expect(bySubject(parts)).toHaveLength(1);
    expect(onlySubject(parts)).toEqual({ id: 'b', title: 'Cambridge Biology (9700)', shortTitle: 'Biology (9700)', to: '/learn/cambridge' });
    expect(exploreLabel(parts)).toBe('Explore Biology (9700)');
  });
});
