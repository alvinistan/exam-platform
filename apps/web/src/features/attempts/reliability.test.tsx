import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { routes } from '@/app/routes';
import { AuthProvider } from '@/lib/auth/AuthProvider';
import { clearSession } from '@/lib/auth/session';
import { jsonResponse, mockApi, signedIn } from '@/test/render';

/*
 * Reliability checks from the pre-deployment review (Dec 2026). Each test states the behaviour a student needs;
 * a failing test here means the problem the review suspected is real.
 */

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  clearSession();
});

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

function mockAttempt(now: number, extra: Record<string, unknown> = {}) {
  return {
    id: 'att-1',
    examId: '0190d5e2-0000-7000-8000-000000000001',
    examTitle: 'Nursing Licensure Review',
    examSlug: 'nursing-licensure',
    mode: 'MOCK',
    status: 'IN_PROGRESS',
    finishReason: null,
    feedback: 'AFTER_SUBMIT',
    sizeBy: 'COUNT',
    requestedCount: 3,
    requestedMinutes: null,
    estimatedSeconds: 120,
    startedAt: new Date(now).toISOString(),
    expiresAt: new Date(now + 30 * 60_000).toISOString(),
    finishedAt: null,
    serverNow: new Date(now).toISOString(),
    topics: [{ id: 't1', title: 'Dosage by weight' }],
    questions: [question(1), question(2), question(3)],
    result: null,
    plannedCount: 3,
    ...extra,
  };
}

function renderAt(url: string) {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const router = createMemoryRouter(routes, { initialEntries: [url] });
  render(
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <RouterProvider router={router} />
      </AuthProvider>
    </QueryClientProvider>,
  );
  return router;
}

/** A response the test releases when it wants, to hold a save "in flight". */
function held() {
  let release: (r: Response) => void = () => undefined;
  const promise = new Promise<Response>((resolve) => {
    release = resolve;
  });
  return { promise, release };
}

const timeLeft = () => screen.getByText(/Time left:/).parentElement?.textContent ?? '';

describe('mock exam reliability', () => {
  it('counts down from the real time left after the student leaves the exam and comes back', async () => {
    const realNow = Date.now.bind(Date);
    const started = realNow();
    let shift = 0;
    vi.spyOn(Date, 'now').mockImplementation(() => realNow() + shift);
    mockApi({
      ...signedIn(),
      // The server answers with its own clock each time; the device clock agrees with it.
      'GET /api/attempts/att-1': () => jsonResponse(mockAttempt(started, { serverNow: new Date(Date.now()).toISOString() })),
    });
    const router = renderAt('/attempts/att-1');
    expect(await screen.findByText(/Time left:/)).toBeInTheDocument();
    expect(timeLeft()).toMatch(/(29:5\d|30:00)/);

    // The student opens another page for 10 minutes, then returns to the exam in the same browser tab.
    await act(() => router.navigate('/exams'));
    shift = 10 * 60_000;
    await act(() => router.navigate('/attempts/att-1'));

    expect(await screen.findByText(/Time left:/)).toBeInTheDocument();
    // 30 minutes minus the 10 away: about 20:00 left, not 30:00 again.
    await waitFor(() => expect(timeLeft()).toMatch(/(19:5\d|20:00)/));
  });

  it('saves the last answer before handing the paper in', async () => {
    const now = Date.now();
    const events: string[] = [];
    const save = held();
    mockApi({
      ...signedIn(),
      'GET /api/attempts/att-1': () => jsonResponse(mockAttempt(now)),
      'PUT /api/attempts/att-1/answers/1': () => {
        events.push('save sent');
        return save.promise.then((r) => {
          events.push('save done');
          return r;
        });
      },
      'POST /api/attempts/att-1/submit': () => {
        events.push('submit sent');
        return jsonResponse(mockAttempt(now, { status: 'SCORED', finishReason: 'SUBMITTED' }));
      },
    });
    renderAt('/attempts/att-1');
    await userEvent.click(await screen.findByRole('radio', { name: /Veins/ }));
    await waitFor(() => expect(events).toContain('save sent'));

    // The network is slow: the student submits while the answer is still being saved.
    await userEvent.click(screen.getByRole('button', { name: 'Review and submit' }));
    const dialog = await screen.findByRole('dialog', { name: 'Review and submit' });
    await userEvent.click(within(dialog).getByRole('button', { name: 'Submit answers' }));

    await new Promise((r) => setTimeout(r, 50));
    save.release(jsonResponse(question(1, { selected: ['B'], answered: true })));
    await waitFor(() => expect(events).toContain('submit sent'));
    // The answer must reach the server before the paper is handed in, or it is lost.
    expect(events.indexOf('submit sent')).toBeGreaterThan(events.indexOf('save done'));
  });

  it('keeps the latest choice when the student changes an answer quickly on a slow connection', async () => {
    const now = Date.now();
    const sent: string[][] = [];
    const first = held();
    mockApi({
      ...signedIn(),
      'GET /api/attempts/att-1': () => jsonResponse(mockAttempt(now)),
      'PUT /api/attempts/att-1/answers/1': ({ body }) => {
        const selected = (body as { selected: string[] }).selected;
        sent.push(selected);
        const reply = jsonResponse(question(1, { selected, answered: true }));
        // The first save is slow; the second is fast, so their replies arrive in the wrong order.
        return sent.length === 1 ? first.promise.then(() => reply) : reply;
      },
    });
    renderAt('/attempts/att-1');
    await userEvent.click(await screen.findByRole('radio', { name: /Veins/ }));
    await userEvent.click(screen.getByRole('radio', { name: /Capillaries/ }));
    await new Promise((r) => setTimeout(r, 50));
    // Two saves for one question in flight at once can reach the server in either order, so the older choice
    // could win. The second save should wait for the first.
    const inFlightTogether = sent.length;
    first.release(new Response(null));
    await waitFor(() => expect(sent.at(-1)).toEqual(['C']));
    expect(inFlightTogether).toBe(1);
    // The screen shows the latest choice, not the older reply that arrived last.
    await waitFor(() => expect(screen.getByRole('radio', { name: /Capillaries/ })).toBeChecked());
    expect(screen.getByRole('radio', { name: /Veins/ })).not.toBeChecked();
  });
});
