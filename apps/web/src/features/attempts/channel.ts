import { createContext, useContext } from 'react';
import type { Mode } from '@/features/exams/api';
import { guestHeaders } from '@/features/guest/visit';
import { modeSlugs } from './modes';

/**
 * Where an attempt lives: a signed-in student's (/api/attempts) or a guest visit's (/api/guest/attempts, Phase 10).
 * The players and result pages are the same for both; they take the paths and headers from here.
 */
export interface AttemptChannel {
  guest: boolean;
  /** API path of the attempts collection. */
  api: string;
  headers: () => Record<string, string>;
  /** Page of one attempt. */
  attemptPath: (attemptId: string) => string;
  /** Page that starts an attempt of this exam type. */
  startPath: (examSlug: string, mode: Mode) => string;
}

export const studentChannel: AttemptChannel = {
  guest: false,
  api: '/attempts',
  headers: () => ({}),
  attemptPath: (id) => `/attempts/${id}`,
  startPath: (slug, mode) => `/exams/${slug}/start/${modeSlugs[mode]}`,
};

export const guestChannel: AttemptChannel = {
  guest: true,
  api: '/guest/attempts',
  headers: guestHeaders,
  attemptPath: (id) => `/try/attempts/${id}`,
  startPath: (slug, mode) => `/try/${slug}/${modeSlugs[mode]}`,
};

export const AttemptChannelContext = createContext<AttemptChannel>(studentChannel);

export const useAttemptChannel = () => useContext(AttemptChannelContext);
