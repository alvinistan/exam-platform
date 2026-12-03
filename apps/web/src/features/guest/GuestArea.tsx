import type { ReactNode } from 'react';
import { Navigate, useParams } from 'react-router';
import { AttemptChannelContext, guestChannel } from '@/features/attempts/channel';
import { useAuth } from '@/lib/auth/AuthContext';

/**
 * Guest pages (/try/…, Phase 10): the same start page, players and results as for students, using a guest visit
 * instead of an account. Someone signed in starting a new attempt goes to the normal start page instead.
 */
export function GuestArea({ children, start = false }: { children: ReactNode; start?: boolean }) {
  const { state } = useAuth();
  const { slug = '', mode = '' } = useParams();
  if (start && state.status === 'signedIn') return <Navigate to={`/exams/${slug}/start/${mode}`} replace />;
  return <AttemptChannelContext value={guestChannel}>{children}</AttemptChannelContext>;
}
