import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';
import { ApiError } from '@/lib/api/problem';

/**
 * Guest visits (Phase 10, contracts/openapi/assessment-service.yaml → Guests). A visit's token is the only thing that
 * lets a guest reach their attempts. It is kept in this browser only (and in memory when storage is blocked).
 */
export interface GuestVisit {
  /** Only returned when the visit starts. */
  token: string | null;
  expiresAt: string;
  open: boolean;
  attemptsLeft: number;
  maxAttempts: number;
  maxQuestions: number;
  maxMinutes: number;
}

const STORAGE_KEY = 'leenex.guestVisit';
let memoryToken: string | null = null;

export function guestToken(): string | null {
  try {
    return window.localStorage.getItem(STORAGE_KEY) ?? memoryToken;
  } catch {
    return memoryToken;
  }
}

function saveToken(token: string) {
  memoryToken = token;
  try {
    window.localStorage.setItem(STORAGE_KEY, token);
  } catch {
    // storage blocked: the visit lasts as long as this page
  }
}

export function forgetGuestVisit() {
  memoryToken = null;
  try {
    window.localStorage.removeItem(STORAGE_KEY);
  } catch {
    // nothing stored
  }
}

export const guestHeaders = (): Record<string, string> => {
  const token = guestToken();
  return token ? { 'X-Guest-Token': token } : {};
};

export const guestKeys = { visit: ['guest', 'visit'] as const };

/** Starts a new visit and keeps its token. */
export async function startGuestVisit(): Promise<GuestVisit> {
  const visit = await apiFetch<GuestVisit>('/guest/sessions', { method: 'POST' });
  if (visit.token) saveToken(visit.token);
  return visit;
}

/** The current visit, or null when there is none (never started, ended long ago, or removed). */
export function useGuestVisit(enabled = true) {
  return useQuery({
    queryKey: guestKeys.visit,
    enabled,
    queryFn: async ({ signal }) => {
      if (!guestToken()) return null;
      try {
        return await apiFetch<GuestVisit>('/guest/session', { signal, headers: guestHeaders() });
      } catch (e) {
        if (e instanceof ApiError && e.code === 'GUEST_SESSION_INVALID') {
          forgetGuestVisit();
          return null;
        }
        throw e;
      }
    },
  });
}
