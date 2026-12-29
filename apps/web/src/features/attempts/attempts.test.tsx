import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';
import { examDetail } from '@/test/fixtures';
import { clearSession } from '@/lib/auth/session';
import { countChoices, minuteChoices, startHeading } from './modes';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const EXAM_ID = '0190d5e2-0000-7000-8000-000000000001';

const options = ['Arteries', 'Veins', 'Capillaries', 'Lymph vessels'].map((text, i) => ({
  label: String.fromCharCode(65 + i),
  bodyHtml: `<p>${text}</p>`,
  mediaUrl: null,
  mediaAlt: null,
}));

function question(position: number, extra: Record<string, unknown> = {}) {
  return {
    position,
    topicId: 't1',
    topicTitle: 'Dosage by weight',
    difficulty: 'SIMPLE',
    answerType: 'SINGLE',
    estSeconds: 40,
    stemHtml: `<p>Question text ${position}</p>`,
    stemMediaUrl: null,
    stemMediaAlt: null,
    options,
    selected: [],
    flagged: false,
    answered: false,
    review: null,
    level: 2,
    ...extra,
  };
}

const review = (correct: boolean | null, correctLabels = ['A']) => ({
  correct,
  correctLabels,
  explanationHtml: '<p>Arteries carry blood away from the heart.</p>',
  keyPoints: ['Veins have valves'],
  definitions: [],
  awarded: correct ? 1 : 0,
  marks: 1,
});

function attempt(extra: Record<string, unknown> = {}) {
  return {
    id: 'att-1',
    examId: EXAM_ID,
    examTitle: 'Nursing Licensure Review',
    examSlug: 'nursing-licensure',
    mode: 'PRACTICE',
    status: 'IN_PROGRESS',
    finishReason: null,
    feedback: 'IMMEDIATE',
    sizeBy: 'COUNT',
    requestedCount: 3,
    requestedMinutes: null,
    estimatedSeconds: 120,
    startedAt: '2026-10-26T08:00:00Z',
    expiresAt: null,
    finishedAt: null,
    serverNow: new Date().toISOString(),
    topics: [{ id: 't1', title: 'Dosage by weight' }],
    questions: [question(1), question(2), question(3)],
    result: null,
    plannedCount: 3,
    ...extra,
  };
}

const result = {
  score: 1,
  maxScore: 3,
  percent: 33,
  correct: 1,
  incorrect: 1,
  unanswered: 1,
  passMarkPct: null,
  passed: null,
  durationSeconds: 95,
  byTopic: [
    {
      topicId: 't1',
      title: 'Dosage by weight',
      total: 2,
      correct: 1,
      incorrect: 1,
      unanswered: 0,
      percent: 50,
      level: 2,
      levelLabel: 'Medium',
    },
    {
      topicId: 't2',
      title: 'IV flow rates',
      total: 1,
      correct: 0,
      incorrect: 0,
      unanswered: 1,
      percent: 0,
      level: 1,
      levelLabel: 'Easy',
    },
  ],
};

const freeAccess = {
  [EXAM_ID]: {
    available: true,
    premium: false,
    modes: [
      { mode: 'PRACTICE', access: 'FREE', freeAttempts: 3, used: 0, left: 3 },
      { mode: 'MOCK', access: 'FREE', freeAttempts: 1, used: 0, left: 1 },
    ],
  },
};

describe('starting an exam', () => {
  it('chooses topics and a question count, then starts with one idempotency key', async () => {
    const started: { body: unknown; key: string | null }[] = [];
    mockApi({
      ...signedIn(),
      'GET /api/exams/by-slug/nursing-licensure': () => jsonResponse(examDetail({ id: EXAM_ID })),
      'GET /api/access/exams': () => jsonResponse(freeAccess),
      'POST /api/attempts': ({ body, init }) => {
        started.push({ body, key: new Headers(init?.headers).get('Idempotency-Key') });
        return jsonResponse(attempt(), 201);
      },
      'GET /api/attempts/att-1': () => jsonResponse(attempt()),
    });
    renderRoute('/exams/nursing-licensure/start/practice');
    expect(await screen.findByRole('heading', { level: 1, name: 'Start topic practice' })).toBeInTheDocument();
    expect(await screen.findByText('3 of 3 free attempts left')).toBeInTheDocument();

    // Both topics start chosen; untick one.
    await userEvent.click(screen.getByRole('checkbox', { name: 'IV flow rates' }));
    expect(screen.getByText('1 of 2 topics chosen.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('radio', { name: '20' }));
    await userEvent.click(screen.getByRole('button', { name: 'Start topic practice' }));

    expect(await screen.findByText('Question 1 of 3')).toBeInTheDocument();
    expect(started).toHaveLength(1);
    expect(started[0]?.body).toEqual({ examId: EXAM_ID, mode: 'PRACTICE', topicIds: ['t1'], sizeBy: 'COUNT', questionCount: 20 });
    expect(started[0]?.key).toMatch(/^[0-9a-f-]{36}$/);
  });

  it('can be sized by time, and needs at least one topic', async () => {
    const bodies: unknown[] = [];
    mockApi({
      ...signedIn(),
      'GET /api/exams/by-slug/nursing-licensure': () => jsonResponse(examDetail({ id: EXAM_ID })),
      'GET /api/access/exams': () => jsonResponse(freeAccess),
      'POST /api/attempts': ({ body }) => {
        bodies.push(body);
        return jsonResponse(
          {
            type: 'about:blank',
            title: 'x',
            status: 403,
            code: 'FREE_ALLOWANCE_USED',
            detail: 'You’ve used your free Practice attempts for this exam.',
          },
          403,
        );
      },
    });
    renderRoute('/exams/nursing-licensure/start/practice');
    await userEvent.click(await screen.findByRole('button', { name: 'Clear selection' }));
    expect(screen.getByText('Choose at least one topic.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Start topic practice' })).toBeDisabled();
    await userEvent.click(screen.getByRole('button', { name: 'Select all' }));

    await userEvent.click(screen.getByRole('radio', { name: 'Available time' }));
    await userEvent.click(screen.getByRole('radio', { name: '20 min' }));
    await userEvent.click(screen.getByRole('button', { name: 'Start topic practice' }));
    expect(await screen.findByText('Premium needed')).toBeInTheDocument();
    expect(bodies[0]).toEqual({ examId: EXAM_ID, mode: 'PRACTICE', topicIds: [], sizeBy: 'TIME', minutes: 20 });
  });

  it('groups topics by the exam’s own structure, and sums the session up before starting', async () => {
    const detail = examDetail({ id: EXAM_ID });
    const modules = Array.from({ length: 4 }, (_, i) => ({
      id: `m${i}`,
      title: `Chapter ${i + 1}`,
      topics: [0, 1].map((n) => ({ id: `m${i}t${n}`, title: `Topic ${i + 1}.${n + 1}`, displayOrder: n })),
    }));
    mockApi({
      ...signedIn(),
      'GET /api/exams/by-slug/nursing-licensure': () =>
        jsonResponse({ ...detail, subjects: [{ id: 's1', title: 'Biology', modules }] }),
      'GET /api/access/exams': () => jsonResponse(freeAccess),
    });
    renderRoute('/exams/nursing-licensure/start/practice?topics=m1t0');
    const summary = await screen.findByRole('region', { name: 'Your session' });
    expect(summary).toHaveTextContent('TopicsTopic 2.1');
    expect(summary).toHaveTextContent('After you check each answer.');
    // the group a link chose from is open; the others wait closed
    const groups = [...document.querySelectorAll('details')];
    expect(groups.map((g) => g.open)).toEqual([false, true, false, false]);
    expect(groups[1]).toHaveTextContent('1 of 2 chosen');
    await userEvent.click(screen.getByRole('button', { name: 'Select all: Chapter 2' }));
    expect(screen.getByText('2 of 8 topics chosen.')).toBeInTheDocument();
    expect(summary).toHaveTextContent('2 of 8 topics');
    // still open after the page has drawn itself again
    expect([...document.querySelectorAll('details')].map((g) => g.open)).toEqual([false, true, false, false]);
    await userEvent.click(screen.getByRole('button', { name: 'Clear: Chapter 2' }));
    expect(screen.getByText('Choose at least one topic.')).toBeInTheDocument();
  });

  it('offers to continue a mock exam already in progress', async () => {
    mockApi({
      ...signedIn(),
      'GET /api/exams/by-slug/nursing-licensure': () => jsonResponse(examDetail({ id: EXAM_ID })),
      'GET /api/access/exams': () => jsonResponse(freeAccess),
      'POST /api/attempts': () =>
        jsonResponse(
          { type: 'about:blank', title: 'Conflict', status: 409, code: 'CONFLICT', detail: 'In progress', attemptId: 'mock-9' },
          409,
        ),
    });
    renderRoute('/exams/nursing-licensure/start/mock');
    // The mock exam in the fixture lets nobody choose topics.
    expect(await screen.findByText('Every topic of the exam is included (2).')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Start timed mock exam' }));
    expect(await screen.findByRole('link', { name: 'Continue your mock exam' })).toHaveAttribute('href', '/attempts/mock-9');
  });

  it('offers only counts and minutes the exam type allows', () => {
    expect(countChoices(30)).toEqual([5, 10, 20, 30]);
    expect(countChoices(12)).toEqual([5, 10, 12]);
    expect(countChoices(3)).toEqual([3]);
    expect(countChoices(40)).toEqual([5, 10, 20, 30, 40]);
    expect(minuteChoices(null)).toEqual([10, 20, 30]);
    expect(minuteChoices(25 * 60)).toEqual([10, 20]);
    expect(minuteChoices(5 * 60)).toEqual([5]);
  });

  it('uses the right article in the start heading', () => {
    expect(startHeading('Topic Practice')).toBe('Start topic practice');
    expect(startHeading('Timed Mock Exam')).toBe('Start a timed mock exam');
    expect(startHeading('Adaptive Practice')).toBe('Start adaptive practice');
  });
});

describe('practice: one question at a time with instant answers', () => {
  it('checks an answer only when asked, once, and keeps the explanation until Next', async () => {
    const saved: unknown[] = [];
    mockApi({
      ...signedIn(),
      'GET /api/attempts/att-1': () => jsonResponse(attempt()),
      'PUT /api/attempts/att-1/answers/1': ({ body }) => {
        saved.push(body);
        return jsonResponse(question(1, { selected: ['B'], answered: true, review: review(false) }));
      },
    });
    renderRoute('/attempts/att-1');
    expect(await screen.findByText('Question text 1')).toBeInTheDocument();
    const check = screen.getByRole('button', { name: 'Check answer' });
    expect(check).toBeDisabled();
    // a tap is not an answer yet: the student can change their mind
    await userEvent.click(screen.getByRole('radio', { name: /Capillaries/ }));
    await userEvent.click(screen.getByRole('radio', { name: /Veins/ }));
    expect(saved).toHaveLength(0);
    await userEvent.dblClick(check);

    expect(await screen.findByText('Incorrect. The answer is A.', { ignore: '[role=status]' })).toBeInTheDocument();
    expect(saved).toHaveLength(1);
    expect(screen.getByText('Why this answer is correct')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Next question/ })).toHaveFocus();
    expect(screen.getByText('Arteries carry blood away from the heart.')).toBeInTheDocument();
    expect(screen.getByText('Correct answer')).toBeInTheDocument();
    expect(screen.getByText('Your answer · Incorrect')).toBeInTheDocument();
    expect(saved[0]).toMatchObject({ selected: ['B'] });
    expect(screen.getByText('0 correct of 1 answered')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: /Next question/ }));
    expect(screen.getByText('Question text 2')).toBeInTheDocument();
  });

  it('waits for “Check answer” when several answers can be right', async () => {
    const saved: unknown[] = [];
    mockApi({
      ...signedIn(),
      'GET /api/attempts/att-1': () => jsonResponse(attempt({ questions: [question(1, { answerType: 'MULTI' })] })),
      'PUT /api/attempts/att-1/answers/1': ({ body }) => {
        saved.push(body);
        return jsonResponse(
          question(1, { answerType: 'MULTI', selected: ['A', 'C'], answered: true, review: review(true, ['A', 'C']) }),
        );
      },
    });
    renderRoute('/attempts/att-1');
    await userEvent.click(await screen.findByRole('checkbox', { name: /Arteries/ }));
    await userEvent.click(screen.getByRole('checkbox', { name: /Capillaries/ }));
    expect(saved).toHaveLength(0);
    await userEvent.click(screen.getByRole('button', { name: 'Check answer' }));
    expect(await screen.findByText('Correct')).toBeInTheDocument();
    expect(saved[0]).toMatchObject({ selected: ['A', 'C'] });
  });

  it('finishes early with a warning about unanswered questions, then shows the result', async () => {
    mockApi({
      ...signedIn(),
      'GET /api/attempts/att-1': () => jsonResponse(attempt()),
      'POST /api/attempts/att-1/submit': () =>
        jsonResponse(
          attempt({
            status: 'SCORED',
            finishReason: 'SUBMITTED',
            result,
            questions: [
              question(1, { selected: ['A'], answered: true, review: review(true) }),
              question(2, { selected: ['B'], answered: true, review: review(false) }),
              question(3, { topicId: 't2', topicTitle: 'IV flow rates', review: review(null) }),
            ],
          }),
        ),
    });
    renderRoute('/attempts/att-1');
    await userEvent.click(await screen.findByRole('button', { name: 'Finish' }));
    const dialog = await screen.findByRole('dialog', { name: 'Finish this session?' });
    expect(within(dialog).getByText(/3 questions are not answered yet/)).toBeInTheDocument();
    await userEvent.click(within(dialog).getByRole('button', { name: 'See results' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Session results' })).toBeInTheDocument();
    expect(screen.getByText('33%')).toBeInTheDocument();
    expect(screen.getByText('1 of 3 correct')).toBeInTheDocument();
    // one or two answers are too few to call a topic weak
    expect(screen.queryByText(/Topics to revisit/)).toBeNull();
    expect(screen.getAllByText('More practice is needed to assess this topic.')).toHaveLength(2);
    expect(screen.getByRole('meter', { name: 'Dosage by weight: 1 of 2 correct' })).toHaveAttribute('aria-valuenow', '50');
    expect(screen.getAllByText(/Current practice difficulty:/)).toHaveLength(2);

    await userEvent.click(screen.getByRole('tab', { name: 'Incorrect (1)' }));
    expect(screen.queryByText('Question text 1')).not.toBeInTheDocument();
    expect(screen.getByText('Question text 2')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Start another session/ })).toHaveAttribute(
      'href',
      '/exams/nursing-licensure/start/practice',
    );
  });
});

describe('checking answers', () => {
  it('keeps a choice when the check fails, and sends it again only when asked', async () => {
    let calls = 0;
    mockApi({
      ...signedIn(),
      'GET /api/attempts/att-1': () => jsonResponse(attempt()),
      'PUT /api/attempts/att-1/answers/1': () =>
        ++calls === 1
          ? jsonResponse({ type: 'about:blank', title: 'x', status: 503, code: 'UNAVAILABLE', detail: 'Please try again.' }, 503)
          : jsonResponse(question(1, { selected: ['A'], answered: true, review: review(true) })),
    });
    renderRoute('/attempts/att-1');
    await userEvent.click(await screen.findByRole('radio', { name: /Arteries/ }));
    await userEvent.click(screen.getByRole('button', { name: 'Check answer' }));
    expect(await screen.findByText('Your answer wasn’t checked')).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: /Arteries/ })).toBeChecked();
    await userEvent.click(screen.getByRole('button', { name: 'Check answer' }));
    expect(await screen.findByText('Correct')).toBeInTheDocument();
    expect(calls).toBe(2);
  });

  it('keeps unchecked choices while moving about, and warns before finishing without them', async () => {
    mockApi({ ...signedIn(), 'GET /api/attempts/att-1': () => jsonResponse(attempt()) });
    renderRoute('/attempts/att-1');
    await userEvent.click(await screen.findByRole('radio', { name: /Veins/ }));
    await userEvent.click(screen.getByRole('button', { name: /Skip/ }));
    expect(screen.getByRole('radio', { name: /Veins/ })).not.toBeChecked();
    await userEvent.click(screen.getByRole('button', { name: /Previous/ }));
    expect(screen.getByRole('radio', { name: /Veins/ })).toBeChecked();
    await userEvent.click(screen.getByRole('button', { name: 'Finish' }));
    expect(screen.getByText(/Question 1 will count as unanswered/)).toBeInTheDocument();
  });

  it('sends an unchecked choice first when time runs out', async () => {
    const events: string[] = [];
    const now = Date.now();
    mockApi({
      ...signedIn(),
      'GET /api/attempts/att-1': () =>
        jsonResponse(attempt({ mode: 'MOCK', serverNow: new Date(now).toISOString(), expiresAt: new Date(now + 2500).toISOString() })),
      'PUT /api/attempts/att-1/answers/1': ({ body }) => {
        events.push(`answer ${(body as { selected: string[] }).selected.join()}`);
        return jsonResponse(question(1, { selected: ['B'], answered: true, review: review(false) }));
      },
      'POST /api/attempts/att-1/submit': () => {
        events.push('submit');
        return jsonResponse(attempt({ mode: 'MOCK', status: 'SCORED', finishReason: 'EXPIRED', result }));
      },
    });
    renderRoute('/attempts/att-1');
    await userEvent.click(await screen.findByRole('radio', { name: /Veins/ }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Session results' }, { timeout: 6000 })).toBeInTheDocument();
    expect(events).toEqual(['answer B', 'submit']);
  });
});

describe('results', () => {
  const topic = (id: string, title: string, correct: number, incorrect: number, unanswered = 0) => {
    const total = correct + incorrect + unanswered;
    return { topicId: id, title, total, correct, incorrect, unanswered, percent: Math.round((correct / total) * 100), level: 2, levelLabel: 'Medium' };
  };
  const scored = (byTopic: ReturnType<typeof topic>[], extra: Record<string, unknown> = {}) => {
    const sum = (k: 'correct' | 'incorrect' | 'unanswered') => byTopic.reduce((n, t) => n + t[k], 0);
    const total = byTopic.reduce((n, t) => n + t.total, 0);
    return attempt({
      status: 'SCORED',
      finishReason: 'SUBMITTED',
      topics: byTopic.map((t) => ({ id: t.topicId, title: t.title })),
      questions: Array.from({ length: total }, (_, i) => question(i + 1, { review: review(true) })),
      result: {
        ...result,
        score: sum('correct'),
        maxScore: total,
        percent: Math.round((sum('correct') / total) * 100),
        correct: sum('correct'),
        incorrect: sum('incorrect'),
        unanswered: sum('unanswered'),
        byTopic,
        ...extra,
      },
    });
  };
  const show = async (data: unknown) => {
    mockApi({ ...signedIn(), 'GET /api/attempts/att-1': () => jsonResponse(data) });
    renderRoute('/attempts/att-1');
    await screen.findByRole('heading', { level: 1, name: 'Session results' });
  };

  it('names the topics to revisit with their counts and offers practice on just those', async () => {
    await show(scored([topic('t1', 'Enzymes', 1, 3), topic('t2', 'Cells', 4, 0)]));
    expect(screen.getByText(/Topics to revisit:/).parentElement).toHaveTextContent('Topics to revisit: Enzymes (1 of 4 correct).');
    expect(screen.getByRole('link', { name: 'Practise this topic again' })).toHaveAttribute(
      'href',
      '/exams/nursing-licensure/start/practice?topics=t1',
    );
  });

  it('suggests moving on after a perfect session, and shows marks only when they differ from the count', async () => {
    await show(scored([topic('t1', 'Enzymes', 3, 0)], { score: 6, maxScore: 6, passMarkPct: 50, passed: true }));
    expect(screen.getByText('Every answer was correct. Try more questions, or choose another topic.')).toBeInTheDocument();
    expect(screen.getByText('Marks: 6 out of 6')).toBeInTheDocument();
    expect(screen.getByText('Reached this session’s pass mark (50%)')).toBeInTheDocument();
  });

  it('says below the pass mark without calling it a failed exam', async () => {
    await show(scored([topic('t1', 'Enzymes', 0, 0, 3)], { passMarkPct: 50, passed: false }));
    expect(screen.getByText('Below this session’s pass mark (50%)')).toBeInTheDocument();
    expect(screen.queryByText(/^Marks:/)).toBeNull();
    expect(screen.queryByText(/Topics to revisit/)).toBeNull();
  });
});

describe('adaptive exam', () => {
  it('fetches each next question after an answer, chosen for the student’s level', async () => {
    let given = 1;
    const adaptive = () =>
      attempt({
        mode: 'USER_FRIENDLY',
        plannedCount: 3,
        questions: Array.from({ length: given }, (_, i) =>
          i < given - 1
            ? question(i + 1, { selected: ['A'], answered: true, review: review(true) })
            : question(i + 1, { level: i === 1 ? 3 : 2 }),
        ),
      });
    mockApi({
      ...signedIn(),
      'GET /api/attempts/att-1': () => jsonResponse(adaptive()),
      'PUT /api/attempts/att-1/answers/1': () => {
        given = 2;
        return jsonResponse(question(1, { selected: ['A'], answered: true, review: review(true) }));
      },
    });
    renderRoute('/attempts/att-1');
    expect(await screen.findByText('Question 1 of 3')).toBeInTheDocument();
    expect(screen.getByText('Current practice difficulty: Medium')).toBeInTheDocument();
    // No skipping ahead: the next question doesn't exist until this one is answered.
    expect(screen.queryByRole('button', { name: /Skip/ })).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole('radio', { name: /Arteries/ }));
    await userEvent.click(screen.getByRole('button', { name: 'Check answer' }));
    expect(await screen.findByText('Correct')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('button', { name: /Next question/ })).toBeEnabled());
    await userEvent.click(screen.getByRole('button', { name: /Next question/ }));
    expect(await screen.findByText('Question 2 of 3')).toBeInTheDocument();
    expect(screen.getByText('Current practice difficulty: Hard')).toBeInTheDocument();
  });
});

describe('mock exam', () => {
  const mockAttempt = (extra: Record<string, unknown> = {}) =>
    attempt({
      mode: 'MOCK',
      feedback: 'AFTER_SUBMIT',
      expiresAt: new Date(Date.now() + 30 * 60_000).toISOString(),
      serverNow: new Date().toISOString(),
      ...extra,
    });

  it('saves answers without revealing them, flags questions and reviews before submitting', async () => {
    const saved: unknown[] = [];
    mockApi({
      ...signedIn(),
      'GET /api/attempts/att-1': () => jsonResponse(mockAttempt()),
      'PUT /api/attempts/att-1/answers/1': ({ body }) => {
        saved.push(body);
        const b = body as { selected?: string[]; flagged?: boolean };
        return jsonResponse(
          question(1, { selected: b.selected ?? [], answered: (b.selected ?? []).length > 0, flagged: b.flagged ?? false }),
        );
      },
      'PUT /api/attempts/att-1/answers/2': ({ body }) => {
        saved.push(body);
        return jsonResponse(question(2, { flagged: true }));
      },
    });
    renderRoute('/attempts/att-1');
    expect(await screen.findByText(/Time left:/)).toBeInTheDocument();
    expect(screen.getByText(/Time left:/).parentElement).toHaveTextContent(/(29:5\d|30:00)/);

    await userEvent.click(screen.getByRole('radio', { name: /Veins/ }));
    await waitFor(() => expect(saved).toHaveLength(1));
    expect(saved[0]).toMatchObject({ selected: ['B'] });
    // Nothing about right or wrong while the paper is running.
    expect(screen.queryByText(/Correct/)).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Next →' }));
    await userEvent.click(screen.getByRole('button', { name: 'Flag for review' }));
    await waitFor(() => expect(saved[1]).toMatchObject({ flagged: true }));

    const map = screen.getByRole('complementary', { name: 'Question map' });
    expect(within(map).getByRole('button', { name: 'Question 1, answered' })).toBeInTheDocument();
    expect(within(map).getByRole('button', { name: 'Question 2, unanswered, flagged' })).toHaveAttribute(
      'aria-current',
      'step',
    );

    await userEvent.click(screen.getByRole('button', { name: 'Review and submit' }));
    const dialog = await screen.findByRole('dialog', { name: 'Review and submit' });
    expect(within(dialog).getByText('Unanswered (2)')).toBeInTheDocument();
    expect(within(dialog).getByText('Flagged (1)')).toBeInTheDocument();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Go to question 3' }));
    expect(screen.getByText('Question 3 of 3')).toBeInTheDocument();
  });

  it('hands the paper in when the server’s time is up', async () => {
    let submitted = 0;
    const now = Date.now();
    mockApi({
      ...signedIn(),
      // The device clock is an hour fast: the server says there is one second left.
      'GET /api/attempts/att-1': () =>
        jsonResponse(
          mockAttempt({
            serverNow: new Date(now - 3_600_000).toISOString(),
            expiresAt: new Date(now - 3_600_000 + 1000).toISOString(),
          }),
        ),
      'POST /api/attempts/att-1/submit': () => {
        submitted++;
        return jsonResponse(
          mockAttempt({ status: 'SCORED', finishReason: 'EXPIRED', result, questions: [question(1, { review: review(null) })] }),
        );
      },
    });
    renderRoute('/attempts/att-1');
    expect(await screen.findByText('Question 1 of 3')).toBeInTheDocument();
    expect(await screen.findByRole('heading', { level: 1, name: 'Session results' }, { timeout: 4000 })).toBeInTheDocument();
    expect(screen.getByText('Time ran out')).toBeInTheDocument();
    expect(submitted).toBe(1);
  });
});
