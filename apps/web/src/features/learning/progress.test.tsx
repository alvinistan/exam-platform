import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { clearSession } from '@/lib/auth/session';
import type { Bookmark, SubtopicPage } from './api';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const cambridge = { id: 'c-cam', name: 'Cambridge', slug: 'cambridge', description: '', displayOrder: 2, examCount: 3 };
const levels = [
  { depth: 0, key: 'subject', name: 'Subject', pluralName: 'Subjects', chapter: false, sections: false },
  { depth: 1, key: 'chapter', name: 'Chapter', pluralName: 'Chapters', chapter: true, sections: false },
  { depth: 2, key: 'subtopic', name: 'Subtopic', pluralName: 'Subtopics', chapter: false, sections: true },
];
const node = (id: string, parentId: string | null, depth: number, title: string, free: boolean | null = null) => ({
  id,
  parentId,
  depth,
  title,
  slug: title.toLowerCase().replace(/\s+/g, '-'),
  description: null,
  position: 0,
  externalId: null,
  free,
});
const body = (text: string) => ({ type: 'doc', content: [{ type: 'paragraph', content: [{ type: 'text', text }] }] });

function page(progress = { completed: 0, total: 2 }): SubtopicPage {
  return {
    categoryId: 'c-cam',
    levels,
    path: [node('n-bio', null, 0, 'Biology'), node('n-c01', 'n-bio', 1, 'Cell structure', true)],
    chapter: node('n-c01', 'n-bio', 1, 'Cell structure', true),
    subtopic: node('n-s01', 'n-c01', 2, 'Microscopes'),
    display: { mode: 'SCROLL', accordionSingleOpen: false, defaultExpandedSectionId: null },
    access: 'OPEN',
    reason: null,
    preview: false,
    sections: [
      {
        id: 's-learn',
        key: 'learn',
        name: 'Learn',
        iconKey: 'book-open',
        topics: [
          { id: 't1', title: 'Core Explanation', description: null },
          { id: 't2', title: 'Key Concepts', description: null },
        ],
      },
    ],
    previous: null,
    next: null,
    progress,
    bookmarked: false,
  };
}

const lesson = (versionNumber: number, text: string) => ({
  versionNumber,
  status: 'PUBLISHED' as const,
  body: body(text),
  publishedAt: '2026-12-01T10:00:00Z',
});

const url = '/learn/cambridge/chapters/n-c01/subtopics/n-s01';

describe('Learn → progress, saving and practice', () => {
  it('marks a topic done, says when it was updated since, and saves the page', async () => {
    let done: Record<string, number | null> = { t1: null, t2: 1 };
    let saved: Bookmark[] = [];
    const calls: string[] = [];
    mockApi({
      ...signedIn(),
      'GET /api/categories': () => jsonResponse([cambridge]),
      'GET /api/lessons/categories': () => jsonResponse([{ categoryId: 'c-cam' }]),
      'GET /api/lessons/subtopics/n-s01': () =>
        jsonResponse(page({ completed: Object.values(done).filter((v) => v !== null).length, total: 2 })),
      'GET /api/lessons/subtopics/n-s01/sections/s-learn': () =>
        jsonResponse({
          nodeId: 'n-s01',
          sectionId: 's-learn',
          preview: false,
          media: {},
          topics: [
            {
              id: 't1',
              title: 'Core Explanation',
              description: null,
              lesson: lesson(1, 'Lenses.'),
              completedVersion: done.t1,
              bookmarked: false,
            },
            // marked done for version 1; version 2 is published now
            {
              id: 't2',
              title: 'Key Concepts',
              description: null,
              lesson: lesson(2, 'Light.'),
              completedVersion: done.t2,
              bookmarked: false,
            },
          ],
        }),
      'PUT /api/lessons/topics/t1/progress': () => {
        calls.push('done t1');
        done = { ...done, t1: 1 };
        return jsonResponse({ topicId: 't1', versionNumber: 1, completedAt: '2026-12-06T10:00:00Z' });
      },
      'GET /api/lessons/bookmarks': () => jsonResponse(saved),
      'POST /api/lessons/bookmarks': ({ body: b }) => {
        calls.push(`save ${JSON.stringify(b)}`);
        saved = [
          {
            id: 'b1',
            categoryId: 'c-cam',
            chapterId: 'n-c01',
            chapterTitle: 'Cell structure',
            nodeId: 'n-s01',
            nodeTitle: 'Microscopes',
            nodeExternalId: null,
            topicId: null,
            topicTitle: null,
            createdAt: '2026-12-06T10:00:00Z',
          },
        ];
        return jsonResponse(saved[0], 201);
      },
      'GET /api/lessons/subtopics/n-s01/practice': () =>
        jsonResponse([
          {
            examId: 'e1',
            title: 'Biology 9700 practice',
            slug: 'biology-9700',
            practice: true,
            topics: [
              { topicId: 'x1', title: 'Lenses' },
              { topicId: 'x2', title: 'Staining' },
            ],
          },
        ]),
    });
    renderRoute(url);
    const progress = await screen.findByRole('progressbar', { name: 'Published lessons completed' });
    expect(progress).toHaveAttribute('aria-valuetext', '1 of 2 published lessons completed');

    const updated = await screen.findByRole('article', { name: /Key Concepts/ });
    expect(within(updated).getByText('Updated since you read it')).toBeInTheDocument();
    expect(within(updated).getByRole('button', { name: /Mark updated lesson complete/ })).toBeInTheDocument();

    const core = screen.getByRole('article', { name: /Core Explanation/ });
    await userEvent.click(within(core).getByRole('button', { name: /Mark as complete/ }));
    expect(await within(core).findByRole('button', { name: /Completed/, pressed: true })).toBeInTheDocument();
    await waitFor(() => expect(progress).toHaveAttribute('aria-valuetext', '2 of 2 published lessons completed'));

    await userEvent.click(screen.getByRole('button', { name: 'Save for revision: Microscopes' }));
    expect(await screen.findByRole('button', { name: 'Saved for revision: Microscopes', pressed: true })).toBeInTheDocument();
    expect(calls).toEqual(['done t1', 'save {"nodeId":"n-s01"}']);

    // practice the linked exam topics in Practice mode, with them chosen
    const practice = screen.getByRole('region', { name: 'Apply what you’ve learnt' });
    expect(within(practice).getByRole('link', { name: 'Practise these topics' })).toHaveAttribute(
      'href',
      '/exams/biology-9700/start/practice?topics=x1,x2',
    );
  });

  it('shows progress on the chapter page', async () => {
    mockApi({
      ...signedIn(),
      'GET /api/lessons/categories': () => jsonResponse([{ categoryId: 'c-cam' }]),
      'GET /api/categories': () => jsonResponse([cambridge]),
      'GET /api/lessons/chapters/n-c01': () =>
        jsonResponse({
          categoryId: 'c-cam',
          levels,
          path: [node('n-bio', null, 0, 'Biology')],
          chapter: node('n-c01', 'n-bio', 1, 'Cell structure', true),
          nodes: [node('s1', 'n-c01', 2, 'Microscopes'), node('s2', 'n-c01', 2, 'Magnification')],
          display: { mode: 'SCROLL', accordionSingleOpen: false, defaultExpandedSectionId: null },
        }),
      'GET /api/lessons/chapters/n-c01/progress': () =>
        jsonResponse([
          { nodeId: 's1', completed: 3, total: 3 },
          { nodeId: 's2', completed: 1, total: 4 },
        ]),
    });
    renderRoute('/learn/cambridge/chapters/n-c01');
    expect(await screen.findAllByText('4 of 7 published lessons completed')).not.toHaveLength(0);
    expect(await screen.findByText('3 of 3 completed')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Microscopes' }).closest('li')).toHaveTextContent('3 of 3 completed');
    expect((screen.getByRole('link', { name: 'Magnification' }).closest('li') as HTMLElement).textContent).toContain(
      '1 of 4 completed',
    );
  });

  it('lists saved lessons and removes one', async () => {
    let saved: Bookmark[] = [
      {
        id: 'b2',
        categoryId: 'c-cam',
        chapterId: 'n-c01',
        chapterTitle: 'Cell structure',
        nodeId: 'n-s01',
        nodeTitle: 'Microscopes',
        nodeExternalId: 'C01-S01',
        topicId: 't1',
        topicTitle: 'Core Explanation',
        createdAt: '2026-12-06T10:00:00Z',
      },
    ];
    mockApi({
      ...signedIn(),
      'GET /api/categories': () => jsonResponse([cambridge]),
      'GET /api/lessons/bookmarks': () => jsonResponse(saved),
      'DELETE /api/lessons/bookmarks/b2': () => {
        saved = [];
        return new Response(null, { status: 204 });
      },
    });
    renderRoute('/learn/saved');
    expect(await screen.findByRole('link', { name: 'Core Explanation' })).toHaveAttribute(
      'href',
      '/learn/cambridge/chapters/n-c01/subtopics/n-s01#topic-t1',
    );
    expect(screen.getByText('Cell structure › Microscopes')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Remove Core Explanation' }));
    expect(await screen.findByText('No saved lessons yet')).toBeInTheDocument();
  });
});
