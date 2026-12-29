import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Link, useLocation } from 'react-router';
import { z } from 'zod';
import { Alert, Button, CheckboxField, ErrorState, Skeleton, TextField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { checkPasswordLink, setPassword } from '@/lib/auth/options';
import { safeReturnTo } from '@/lib/auth/returnTo';
import { openPage } from '@/lib/auth/session';
import { AuthCard } from './AuthCard';
import { showErrors } from './formErrors';

const schema = z.object({ password: z.string().min(10, 'Use at least 10 characters.') });

/** Where the links in our emails lead: finish registering, or choose a new password. The code is after "#". */
export function SetPasswordPage() {
  const code = useLocation().hash.slice(1);
  const link = useQuery({
    queryKey: ['password-link', code],
    queryFn: () => checkPasswordLink(code),
    enabled: code !== '',
    retry: false,
    staleTime: Infinity,
  });
  const [problem, setProblem] = useState<string | null>(null);
  const [visible, setVisible] = useState(false);
  const form = useForm({ resolver: zodResolver(schema), defaultValues: { password: '' } });
  const save = useMutation({
    mutationFn: (v: z.infer<typeof schema>) => setPassword(code, v.password),
    onMutate: () => setProblem(null),
    onSuccess: (done) => openPage(safeReturnTo(done.returnTo)),
    onError: (e) => setProblem(showErrors(e, ['password'], form.setError)),
  });

  if (code === '' || (link.error instanceof ApiError && link.error.status === 404)) {
    return (
      <AuthCard title="This link doesn’t work any more" intro={<p>Links work once and for a limited time.</p>}>
        <div className="flex flex-col items-start gap-2">
          <Link to="/register" className="py-1 font-semibold">
            Register again
          </Link>
          <Link to="/forgot-password" className="py-1 font-semibold">
            Get a new link for your password
          </Link>
        </div>
      </AuthCard>
    );
  }
  if (link.isPending) {
    return (
      <AuthCard title="Choose your password">
        <Skeleton className="h-28" />
      </AuthCard>
    );
  }
  if (link.isError) {
    return (
      <AuthCard title="Choose your password">
        <ErrorState title="We couldn’t check your link" onRetry={() => void link.refetch()} />
      </AuthCard>
    );
  }
  const registering = link.data.purpose === 'REGISTER';
  return (
    <AuthCard
      title={registering ? 'Finish registering' : 'Choose a new password'}
      intro={
        <p>
          For <strong className="break-words text-ink">{link.data.email}</strong>.
          {!registering && ' You will be signed out on your other devices.'}
        </p>
      }
    >
      <form noValidate className="flex flex-col gap-4" onSubmit={form.handleSubmit((v) => save.mutate(v))}>
        {/* lets password managers save the password under the right address */}
        <input type="email" autoComplete="username" value={link.data.email} readOnly hidden />
        <TextField
          label="Password"
          type={visible ? 'text' : 'password'}
          autoComplete="new-password"
          help="At least 10 characters. A few unrelated words are easy to remember and hard to guess."
          error={form.formState.errors.password?.message}
          {...form.register('password')}
        />
        <CheckboxField label="Show the password" checked={visible} onChange={(e) => setVisible(e.target.checked)} />
        {problem && (
          <Alert tone="error" title="Your password wasn’t saved">
            <p>{problem}</p>
          </Alert>
        )}
        <Button type="submit" size="lg" loading={save.isPending || save.isSuccess}>
          {registering ? 'Create my account' : 'Save and sign in'}
        </Button>
      </form>
    </AuthCard>
  );
}
