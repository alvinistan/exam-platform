import { Link, Navigate, useSearchParams } from 'react-router';
import { Alert, Button, Card } from '@/components/ui';
import { useAvailability } from '@/features/availability/useAvailability';
import { useAuth } from '@/lib/auth/AuthContext';
import { safeReturnTo } from '@/lib/auth/returnTo';

/** Messages for the error codes identity-service sends back after a failed sign-in. */
const errors: Record<string, { title: string; text: string }> = {
  cancelled: { title: 'Sign-in cancelled', text: 'You closed the Google window before finishing. Try again whenever you are ready.' },
  suspended: {
    title: 'Your account is suspended',
    text: 'You can’t sign in at the moment. Please contact support if you think this is a mistake.',
  },
  email_unverified: {
    title: 'Email not verified',
    text: 'Your Google account’s email address isn’t verified. Verify it with Google, then sign in again.',
  },
  account_conflict: {
    title: 'Email already in use',
    text: 'Another account here already uses this email address. Please contact support.',
  },
  expired: { title: 'Your sign-in link has expired', text: 'Sign-in links work once and only for 10 minutes. Please try again.' },
  invalid_state: {
    title: 'Sign-in couldn’t be completed',
    text: 'Please start again from this page, in the same browser.',
  },
  not_configured: {
    title: 'Sign-in isn’t set up yet',
    text: 'Google sign-in hasn’t been configured on this server.',
  },
};
const fallbackError = { title: 'Google sign-in couldn’t be completed', text: 'Please try again.' };

export function SignInPage() {
  const { state, signIn } = useAuth();
  const available = useAvailability();
  const [params] = useSearchParams();
  const returnTo = safeReturnTo(params.get('returnTo'));
  const errorCode = params.get('error');
  const error = errorCode ? (errors[errorCode] ?? fallbackError) : null;

  if (state.status === 'signedIn') return <Navigate to={returnTo} replace />;

  return (
    <div className="mx-auto flex max-w-md flex-col gap-5 px-4 py-8 sm:py-16">
      <title>Sign in · Edubito</title>
      <Card className="flex flex-col gap-5 p-6 sm:p-8">
        <div className="flex flex-col gap-2">
          <h1 className="text-2xl font-extrabold tracking-tight">Sign in to Edubito</h1>
          <p className="text-muted">Save lessons for revision and keep your practice progress.</p>
        </div>
        {error && (
          <Alert tone={errorCode === 'cancelled' ? 'info' : 'error'} title={error.title}>
            <p>{error.text}</p>
          </Alert>
        )}
        <Button size="lg" onClick={() => signIn(returnTo)} disabled={state.status === 'loading'}>
          Continue with Google
        </Button>
        <p className="text-[13px] text-muted">
          New here? Signing in creates your free account. We only receive your name, email address and photo from Google. You can
          delete your account at any time from your account page.
        </p>
      </Card>
      {available.courses && (
        <p className="text-center">
          <Link to="/learn" className="inline-block py-1 font-semibold">
            Browse courses without signing in
          </Link>
        </p>
      )}
    </div>
  );
}
