import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { jsonResponse, mockApi, renderRoute } from '@/test/render';
import { examDetail } from '@/test/fixtures';
import { clearSession } from '@/lib/auth/session';
import { forgetGuestVisit } from './visit';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
  forgetGuestVisit();
});

const EXAM_ID = '0190d5e2-0000-7000-8000-000000000001';
const visit = {
  token: 'visit-token-1',
  expiresAt: '2026-11-29T20:00:00Z',
  open: true,
  attemptsLeft: 3,
  maxAttempts: 3,
  maxQuestions: 20,
  maxMinutes: 30,
};

function guestAttempt(extra: Record<string, unknown> = {}) {
  return {
    id: 'g-1',
    examId: EXAM_ID,
    examTitle: 'Nursing Licensure Review',
    examSlug: 'nursing-licensure',
    mode: 'PRACTICE',
    status: 'IN_PROGRESS',
    finishReason: null,
    feedback: 'IMMEDIATE',
    sizeBy: 'COUNT',
    requestedCount: 1,
    requestedMinutes: null,
    estimatedSeconds: 40,
    startedAt: '2026-11-29T18:00:00Z',
    expiresAt: null,
    finishedAt: null,
    serverNow: new Date().toISOString(),
    topics: [{ id: 't1', title: 'Dosage by weight' }],
    questions: [
      {
        position: 1,
        topicId: 't1',
        topicTitle: 'Dosage by weight',
        difficulty: 'SIMPLE',
        answerType: 'SINGLE',
        estSeconds: 40,
        stemHtml: '<p>Guest question</p>',
        stemMediaUrl: null,
        stemMediaAlt: null,
        options: ['A', 'B'].map((l) => ({ label: l, bodyHtml: `<p>${l}</p>`, mediaUrl: null, mediaAlt: null })),
        selected: [],
        flagged: false,
        answered: false,
        review: null,
        level: null,
      },
    ],
    result: null,
    plannedCount: 1,
    ...extra,
  };
}

describe('guest exams', () => {
  it('offers a free try without signing in on exams opened to guests', async () => {
    mockApi({ 'GET /api/exams/by-slug/nursing-licensure': () => jsonResponse(examDetail({ id: EXAM_ID, guestAccess: true })) });
    renderRoute('/exams/nursing-licensure');
    const tries = await screen.findAllByRole('link', { name: 'Try it free, no sign-in' });
    expect(tries[0]).toHaveAttribute('href', '/try/nursing-licensure/practice');
    expect(screen.getAllByRole('button', { name: 'Sign in to save your progress' }).length).toBeGreaterThan(0);
  });

  it('keeps sign-in for exams not opened to guests', async () => {
    mockApi({ 'GET /api/exams/by-slug/nursing-licensure': () => jsonResponse(examDetail({ id: EXAM_ID })) });
    renderRoute('/exams/nursing-licensure');
    expect((await screen.findAllByRole('button', { name: 'Sign in to start' })).length).toBeGreaterThan(0);
    expect(screen.queryByRole('link', { name: 'Try it free, no sign-in' })).not.toBeInTheDocument();
  });

  it('starts a visit, then a guest attempt carrying the visit token', async () => {
    const tokens: (string | null)[] = [];
    let visitsStarted = 0;
    mockApi({
      'GET /api/exams/by-slug/nursing-licensure': () => jsonResponse(examDetail({ id: EXAM_ID, guestAccess: true })),
      'POST /api/guest/sessions': () => {
        visitsStarted++;
        return jsonResponse(visit, 201);
      },
      'GET /api/guest/session': () => jsonResponse({ ...visit, token: null }),
      'POST /api/guest/attempts': ({ init }) => {
        tokens.push(new Headers(init?.headers).get('X-Guest-Token'));
        return jsonResponse(guestAttempt(), 201);
      },
      'GET /api/guest/attempts/g-1': ({ init }) => {
        tokens.push(new Headers(init?.headers).get('X-Guest-Token'));
        return jsonResponse(guestAttempt());
      },
    });
    renderRoute('/try/nursing-licensure/practice');
    expect(await screen.findByRole('heading', { level: 1, name: 'Start topic practice' })).toBeInTheDocument();
    expect(screen.getByText(/No sign-in needed/)).toBeInTheDocument();
    // Guests can't ask for more than the guest maximum (20), even though the exam allows 50.
    expect(screen.queryByRole('radio', { name: '30' })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Start topic practice' }));
    expect(await screen.findByText('Question 1 of 1')).toBeInTheDocument();
    expect(visitsStarted).toBe(1);
    expect(tokens[0]).toBe('visit-token-1');
  });

  it('asks guests to sign in once the visit’s attempts are used', async () => {
    localStorage.setItem('leenex.guestVisit', 'visit-token-1');
    mockApi({
      'GET /api/exams/by-slug/nursing-licensure': () => jsonResponse(examDetail({ id: EXAM_ID, guestAccess: true })),
      'GET /api/guest/session': () => jsonResponse({ ...visit, token: null, attemptsLeft: 0 }),
    });
    renderRoute('/try/nursing-licensure/practice');
    expect(await screen.findByText('You’ve used this visit’s guest attempts')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Start topic practice' })).toBeDisabled();
  });

  it('shows a guest’s result with an invitation to sign in', async () => {
    localStorage.setItem('leenex.guestVisit', 'visit-token-1');
    const done = guestAttempt({
      status: 'SCORED',
      finishReason: 'SUBMITTED',
      finishedAt: '2026-11-29T18:05:00Z',
      result: {
        score: 1,
        maxScore: 1,
        percent: 100,
        correct: 1,
        incorrect: 0,
        unanswered: 0,
        passMarkPct: null,
        passed: null,
        durationSeconds: 60,
        byTopic: [],
      },
    });
    mockApi({ 'GET /api/guest/attempts/g-1': () => jsonResponse(done) });
    renderRoute('/try/attempts/g-1');
    expect(await screen.findByText('You’re trying this as a guest')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Sign in to save your progress' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'My progress' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Start another session/ })).toHaveAttribute('href', '/try/nursing-licensure/practice');
  });

  it('refuses guests on exams not opened to them', async () => {
    mockApi({ 'GET /api/exams/by-slug/nursing-licensure': () => jsonResponse(examDetail({ id: EXAM_ID })) });
    renderRoute('/try/nursing-licensure/practice');
    expect(await screen.findByRole('heading', { name: 'Sign in to take this exam' })).toBeInTheDocument();
  });
});
