import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Link, Navigate, useSearchParams } from 'react-router';
import { z } from 'zod';
import { Alert, Button, Skeleton, TextField } from '@/components/ui';
import { useAvailability } from '@/features/availability/useAvailability';
import { useAuth } from '@/lib/auth/AuthContext';
import { defaultSignInOptions, signInOptionsQuery, signInWithPassword } from '@/lib/auth/options';
import { safeReturnTo } from '@/lib/auth/returnTo';
import { openPage, startSignIn } from '@/lib/auth/session';
import { AuthCard } from './AuthCard';
import { showErrors } from './formErrors';

/** Messages for the error codes identity-service sends back after a failed sign-in. */
const errors: Record<string, { title: string; text: string }> = {
  cancelled: { title: 'Sign-in cancelled', text: 'You stopped before finishing. Try again whenever you are ready.' },
  suspended: {
    title: 'Your account is suspended',
    text: 'You can’t sign in at the moment. Please contact support if you think this is a mistake.',
  },
  email_unverified: {
    title: 'Email not verified',
    text: 'The email address of the account you chose isn’t verified. Verify it with Google or Apple, then sign in again.',
  },
  account_conflict: {
    title: 'Email already in use',
    text: 'Another account here already uses this email address. Sign in the way you did before, or contact support.',
  },
  expired: { title: 'Your sign-in link has expired', text: 'Sign-in links work once and only for 10 minutes. Please try again.' },
  invalid_state: {
    title: 'Sign-in couldn’t be completed',
    text: 'Please start again from this page, in the same browser.',
  },
  not_configured: {
    title: 'This way of signing in isn’t set up',
    text: 'Please choose another way, or try again later.',
  },
  apple_unavailable: { title: 'Apple didn’t answer', text: 'Please try again in a few minutes.' },
};
const fallbackError = { title: 'Sign-in couldn’t be completed', text: 'Please try again.' };

const schema = z.object({
  email: z.string().trim().min(1, 'Enter your email address.'),
  password: z.string().min(1, 'Enter your password.'),
});

export function SignInPage() {
  const { state } = useAuth();
  const available = useAvailability();
  const [params] = useSearchParams();
  const options = useQuery(signInOptionsQuery);
  const ways = options.data ?? defaultSignInOptions;
  const returnTo = safeReturnTo(params.get('returnTo'));
  const errorCode = params.get('error');
  const error = errorCode ? (errors[errorCode] ?? fallbackError) : null;

  if (state.status === 'signedIn') return <Navigate to={returnTo} replace />;

  const providers = [ways.google && 'Google', ways.apple && 'Apple'].filter(Boolean).join(' or ');
  return (
    <AuthCard
      title="Sign in to Edubito"
      intro={<p>Save lessons for revision and keep your practice progress.</p>}
      below={
        available.courses && (
          <p className="text-center">
            <Link to="/learn" className="inline-block py-1 font-semibold">
              Browse courses without signing in
            </Link>
          </p>
        )
      }
    >
      {error && (
        <Alert tone={errorCode === 'cancelled' ? 'info' : 'error'} title={error.title}>
          <p>{error.text}</p>
        </Alert>
      )}
      {options.isPending ? (
        <Skeleton className="h-12" />
      ) : (
        <>
          {(ways.google || ways.apple) && (
            <div className="flex flex-col gap-3">
              {ways.google && (
                <Button size="lg" onClick={() => startSignIn(returnTo)} disabled={state.status === 'loading'}>
                  Continue with Google
                </Button>
              )}
              {ways.apple && (
                <Button size="lg" onClick={() => startSignIn(returnTo, 'apple')} disabled={state.status === 'loading'}>
                  Continue with Apple
                </Button>
              )}
            </div>
          )}
          {ways.password && (
            <>
              {providers && (
                <p className="flex items-center gap-3 text-[13.5px] text-muted before:h-px before:flex-1 before:bg-border after:h-px after:flex-1 after:bg-border">
                  or with your email address
                </p>
              )}
              <PasswordForm returnTo={returnTo} />
              <p className="border-t border-border pt-4 text-[15px]">
                New here?{' '}
                <Link to={`/register?returnTo=${encodeURIComponent(returnTo)}`} className="font-semibold">
                  Register with your email address
                </Link>
              </p>
            </>
          )}
          {!providers && !ways.password && (
            <Alert tone="info" title="Sign-in isn’t available right now">
              <p>Please try again later.</p>
            </Alert>
          )}
          {providers && (
            <p className="text-[13px] text-muted">
              {ways.password ? '' : 'New here? '}Continuing with {providers} creates your free account if you don’t have one. We
              receive your name and email address{ways.google ? ', and your photo from Google' : ''}. You can delete your account at
              any time from your account page.
            </p>
          )}
        </>
      )}
    </AuthCard>
  );
}

function PasswordForm({ returnTo }: { returnTo: string }) {
  const [problem, setProblem] = useState<string | null>(null);
  const form = useForm({ resolver: zodResolver(schema), defaultValues: { email: '', password: '' } });
  const signIn = useMutation({
    mutationFn: signInWithPassword,
    onMutate: () => setProblem(null),
    onSuccess: () => openPage(returnTo),
    onError: (e) => setProblem(showErrors(e, ['email', 'password'], form.setError)),
  });
  const e = form.formState.errors;
  return (
    <form noValidate className="flex flex-col gap-4" onSubmit={form.handleSubmit((v) => signIn.mutate(v))}>
      <TextField label="Email address" type="email" autoComplete="username" error={e.email?.message} {...form.register('email')} />
      <TextField
        label="Password"
        type="password"
        autoComplete="current-password"
        error={e.password?.message}
        {...form.register('password')}
      />
      {problem && (
        <Alert tone="error" title="You’re not signed in">
          <p>{problem}</p>
        </Alert>
      )}
      <Button type="submit" size="lg" variant="secondary" loading={signIn.isPending || signIn.isSuccess}>
        Sign in with email
      </Button>
      <Link to="/forgot-password" className="self-start py-1 text-[14.5px] font-semibold">
        Forgot your password?
      </Link>
    </form>
  );
}
