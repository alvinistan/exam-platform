import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { useMutation } from '@tanstack/react-query';
import { Link } from 'react-router';
import { z } from 'zod';
import { Alert, Button, TextField } from '@/components/ui';
import { forgotPassword } from '@/lib/auth/options';
import { AuthCard } from './AuthCard';
import { showErrors } from './formErrors';

const schema = z.object({ email: z.string().trim().min(1, 'Enter your email address.') });

/** Asks for a link to choose a new password. The answer is the same whether or not the address has an account. */
export function ForgotPasswordPage() {
  const [problem, setProblem] = useState<string | null>(null);
  const form = useForm({ resolver: zodResolver(schema), defaultValues: { email: '' } });
  const send = useMutation({
    mutationFn: (v: z.infer<typeof schema>) => forgotPassword(v.email),
    onMutate: () => setProblem(null),
    onError: (e) => setProblem(showErrors(e, ['email'], form.setError)),
  });
  const back = (
    <p className="text-center">
      <Link to="/signin" className="inline-block py-1 font-semibold">
        Back to sign in
      </Link>
    </p>
  );
  if (send.isSuccess) {
    return (
      <AuthCard title="Check your email" below={back}>
        <p>
          If {send.variables.email} has an account here, a message is on its way. Open the link in it to choose a new password. It
          works once, for one hour.
        </p>
        <p className="text-[14.5px] text-muted">Nothing there after a few minutes? Look in your spam folder.</p>
      </AuthCard>
    );
  }
  return (
    <AuthCard
      title="Forgot your password?"
      intro={<p>Enter your email address and we’ll send you a link to choose a new one.</p>}
      below={back}
    >
      <form noValidate className="flex flex-col gap-4" onSubmit={form.handleSubmit((v) => send.mutate(v))}>
        <TextField
          label="Email address"
          type="email"
          autoComplete="username"
          error={form.formState.errors.email?.message}
          {...form.register('email')}
        />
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
