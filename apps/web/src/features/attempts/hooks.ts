import { useEffect, useRef, useState } from 'react';
import type { ViewQuestion } from '@/features/questions/QuestionView';
import { clockOffsetMs, type Attempt, type AttemptQuestion } from './api';

/** An attempt question in the shape the shared question component draws; correctness only once reviewed. */
export function toViewQuestion(q: AttemptQuestion): ViewQuestion {
  const review = q.review;
  return {
    answerType: q.answerType,
    stemHtml: q.stemHtml,
    stemMediaUrl: q.stemMediaUrl,
    stemMediaAlt: q.stemMediaAlt,
    options: q.options.map((o) => ({
      label: o.label,
      bodyHtml: o.bodyHtml,
      mediaUrl: o.mediaUrl,
      mediaAlt: o.mediaAlt,
      ...(review ? { isCorrect: review.correctLabels.includes(o.label) } : {}),
    })),
    ...(review?.explanationHtml ? { explanationHtml: review.explanationHtml } : {}),
    ...(review ? { keyPoints: review.keyPoints, definitions: review.definitions } : {}),
  };
}

/**
 * Seconds left on a timed attempt, following the server's clock: the offset between the server's time and this
 * device's is measured when the attempt arrives from the server, so a wrong device clock can't add or remove time,
 * and a copy kept in the cache still counts down from the real time left (ADR-010).
 */
export function useSecondsLeft(attempt: Attempt): number | null {
  const { expiresAt } = attempt;
  // Compared with the moment this copy arrived, not with now: a copy kept in the cache (the student left the exam
  // and came back) would otherwise restart the countdown from the time left when it was first loaded.
  const [firstSeen] = useState(() => Date.now());
  const offset = clockOffsetMs(attempt, attempt.receivedAt ?? firstSeen);
  // Redraw twice a second; the time left is worked out on each draw from the server's end time.
  const [, setTick] = useState(0);
  useEffect(() => {
    if (!expiresAt) return;
    const id = window.setInterval(() => setTick((t) => t + 1), 500);
    return () => window.clearInterval(id);
  }, [expiresAt]);
  return expiresAt ? remaining(expiresAt, offset) : null;
}

function remaining(expiresAt: string, offsetMs: number): number {
  return Math.max(0, (new Date(expiresAt).getTime() - (Date.now() + offsetMs)) / 1000);
}

/** Milliseconds spent on the current question since it was shown (or since the last save). */
export function useQuestionTimer(key: string | number) {
  const since = useRef(0);
  useEffect(() => {
    since.current = Date.now();
  }, [key]);
  return () => {
    const spent = Date.now() - since.current;
    since.current = Date.now();
    return Math.min(spent, 3_600_000);
  };
}

/**
 * Sends an attempt's saves one after another, so they reach the server in the order the student made them, and
 * lets a submit wait until the last one has arrived. Without it a quick change of answer could leave the older
 * choice on the server, and a submit sent during a save could hand the paper in without that answer.
 */
export function useSaveQueue() {
  const tail = useRef<Promise<unknown>>(Promise.resolve());
  const latest = useRef(new Map<number, number>());
  const counter = useRef(0);
  return {
    /** Queues a save for a question; resolves with its reply, and tells whether a newer save for it followed. */
    run<T>(position: number, job: () => Promise<T>): Promise<{ reply: T; superseded: boolean }> {
      const ticket = ++counter.current;
      latest.current.set(position, ticket);
      const done = tail.current.then(job, job).then((reply) => ({ reply, superseded: latest.current.get(position) !== ticket }));
      tail.current = done.catch(() => undefined);
      return done;
    },
    /** Resolves once every queued save has finished (or failed), or after `maxMs` at most. */
    idle(maxMs = 10_000): Promise<void> {
      return Promise.race([
        tail.current.then(() => undefined),
        new Promise<void>((resolve) => window.setTimeout(resolve, maxMs)),
      ]);
    },
  };
}
