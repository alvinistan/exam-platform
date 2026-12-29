import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Link, Navigate, useSearchParams } from 'react-router';
import { z } from 'zod';
import { Alert, Button, CheckboxField, Skeleton, TextField } from '@/components/ui';
import { useAuth } from '@/lib/auth/AuthContext';
import { register, signInOptionsQuery } from '@/lib/auth/options';
import { safeReturnTo } from '@/lib/auth/returnTo';
import { AuthCard } from './AuthCard';
import { showErrors } from './formErrors';

const schema = z.object({
  displayName: z.string().trim().min(1, 'Enter your name.').max(120, 'Use 120 characters or fewer.'),
  email: z.string().trim().min(1, 'Enter your email address.').max(254, 'This address is too long.'),
  ageConfirmed: z.boolean().refine((v) => v, 'You need to be 16 or over to register by email.'),
});

/** Registration by email: name and address here, the password after opening the link we send (ADR-024). */
export function RegisterPage() {
  const { state } = useAuth();
  const [params] = useSearchParams();
  const returnTo = safeReturnTo(params.get('returnTo'));
  const options = useQuery(signInOptionsQuery);
  const [problem, setProblem] = useState<string | null>(null);
  const form = useForm({ resolver: zodResolver(schema), defaultValues: { displayName: '', email: '', ageConfirmed: false } });
  const send = useMutation({
    mutationFn: (v: z.infer<typeof schema>) => register({ ...v, returnTo }),
    onMutate: () => setProblem(null),
    onError: (e) => setProblem(showErrors(e, ['displayName', 'email', 'ageConfirmed'], form.setError)),
  });
  const signInLink = (
    <p className="text-center">
      Already registered?{' '}
      <Link to={`/signin?returnTo=${encodeURIComponent(returnTo)}`} className="inline-block py-1 font-semibold">
        Sign in
      </Link>
    </p>
  );

  if (state.status === 'signedIn') return <Navigate to={returnTo} replace />;
  if (options.isPending) {
    return (
      <AuthCard title="Register with your email">
        <Skeleton className="h-40" />
      </AuthCard>
    );
  }
  if (!options.data?.password) {
    return (
      <AuthCard title="Register with your email" below={signInLink}>
        <Alert tone="info" title="Registering by email isn’t open right now">
          <p>The sign-in page shows the ways you can use.</p>
        </Alert>
      </AuthCard>
    );
  }
  if (send.isSuccess) {
    return (
      <AuthCard title="Check your email" intro={<p>We sent a message to {send.variables.email}.</p>} below={signInLink}>
        <p>Open the link in it to choose your password and finish. It works once, for 24 hours.</p>
        <p className="text-[14.5px] text-muted">Nothing there after a few minutes? Look in your spam folder, or register again.</p>
        <div>
          <Button variant="secondary" onClick={() => send.reset()}>
            Use another address
          </Button>
        </div>
      </AuthCard>
    );
  }
  const e = form.formState.errors;
  return (
    <AuthCard
      title="Register with your email"
      intro={<p>We’ll send you a link to choose your password. An account is free.</p>}
      below={signInLink}
    >
      <form noValidate className="flex flex-col gap-4" onSubmit={form.handleSubmit((v) => send.mutate(v))}>
        <TextField label="Your name" autoComplete="name" error={e.displayName?.message} {...form.register('displayName')} />
        <TextField label="Email address" type="email" autoComplete="email" error={e.email?.message} {...form.register('email')} />
        <div className="flex flex-col gap-1.5">
          <CheckboxField
            label="I am 16 or over"
            aria-invalid={e.ageConfirmed ? true : undefined}
            aria-errormessage={e.ageConfirmed ? 'age-error' : undefined}
            {...form.register('ageConfirmed')}
          />
          {e.ageConfirmed && (
            <p id="age-error" className="text-[13px] text-danger-ink">
              {e.ageConfirmed.message}
            </p>
          )}
        </div>
        {problem && (
          <Alert tone="error" title="The message wasn’t sent">
            <p>{problem}</p>
          </Alert>
        )}
        <Button type="submit" size="lg" loading={send.isPending}>
          Send me the link
        </Button>
      </form>
    </AuthCard>
  );
}
