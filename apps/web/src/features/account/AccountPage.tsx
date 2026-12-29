import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { useMutation, useQuery } from '@tanstack/react-query';
import { z } from 'zod';
import { Alert, Avatar, Badge, Button, Card, Dialog, ErrorState, Skeleton, TextField } from '@/components/ui';
import { Link } from 'react-router';
import { usePlansOnSale } from '@/features/availability/useAvailability';
import { describeLimits, formatPrice, useMySubscription, type ActivePlan, type SubscriptionPeriod } from '@/features/billing/api';
import { modeLabels } from '@/features/exams/api';
import { ApiError } from '@/lib/api/problem';
import { useAuth } from '@/lib/auth/AuthContext';
import { forgotPassword, signInOptionsQuery } from '@/lib/auth/options';
import type { Me } from '@/lib/auth/types';
import { deleteAccount, updateProfile } from './api';

const methodLabel = { GOOGLE: 'Google', APPLE: 'Apple', PASSWORD: 'Email and password' } as const;

const profileSchema = z.object({
  displayName: z.string().trim().min(1, 'Enter the name to show on your results.').max(120, 'Use 120 characters or fewer.'),
});
type ProfileForm = z.infer<typeof profileSchema>;

function errorMessage(error: unknown): string {
  if (error instanceof ApiError && error.code === 'CONFLICT') {
    return 'Your profile was changed in another window. Reload the page and try again.';
  }
  return error instanceof ApiError ? error.message : 'Something went wrong. Please try again.';
}

export function AccountPage() {
  const { state } = useAuth();
  if (state.status !== 'signedIn') return null; // RequireAuth wraps this page
  return <Account user={state.user} />;
}

function Account({ user }: { user: Me }) {
  const { setUser, signOut } = useAuth();
  const [confirmDelete, setConfirmDelete] = useState(false);

  const form = useForm<ProfileForm>({
    resolver: zodResolver(profileSchema),
    defaultValues: { displayName: user.displayName },
  });

  const save = useMutation({
    mutationFn: (values: ProfileForm) => updateProfile(user.version, values),
    onSuccess: (updated) => {
      setUser(updated);
      form.reset({ displayName: updated.displayName });
    },
  });

  const options = useQuery(signInOptionsQuery);
  const methods = user.signInMethods ?? ['GOOGLE'];
  const link = useMutation({ mutationFn: () => forgotPassword(user.email) });

  const remove = useMutation({
    mutationFn: deleteAccount,
    // Signing out sends the browser home (see RequireAuth).
    onSuccess: () => signOut(),
  });

  return (
    <div className="mx-auto flex max-w-2xl flex-col gap-6 px-4 py-10 sm:px-8">
      <title>Account settings · Edubito</title>
      <div className="flex items-center gap-4">
        <Avatar name={user.displayName} photoUrl={user.photoUrl} className="size-14 text-lg" />
        <div className="min-w-0">
          <h1 className="truncate text-2xl font-extrabold tracking-tight">Account settings</h1>
          <p className="truncate text-muted">{user.email}</p>
        </div>
      </div>

      <Card className="p-6">
        <form noValidate className="flex flex-col gap-4" onSubmit={form.handleSubmit((values) => save.mutate(values))}>
          <h2 className="text-lg font-bold">Profile</h2>
          <TextField
            label="Display name"
            help="Shown on your dashboard and results."
            autoComplete="name"
            error={form.formState.errors.displayName?.message}
            {...form.register('displayName')}
          />
          {save.isSuccess && !form.formState.isDirty && <Alert tone="success" title="Profile saved" />}
          {save.isError && (
            <Alert tone="error" title="Couldn’t save your profile">
              {errorMessage(save.error)}
            </Alert>
          )}
          <div>
            <Button type="submit" loading={save.isPending} disabled={!form.formState.isDirty}>
              Save changes
            </Button>
          </div>
        </form>
      </Card>

      <Card className="flex flex-col gap-3 p-6">
        <h2 className="text-lg font-bold">Sign-in and access</h2>
        <dl className="grid grid-cols-[max-content_minmax(0,1fr)] gap-x-6 gap-y-2 text-[15px]">
          <dt className="text-muted">Signed in with</dt>
          <dd className="break-words">
            {methods.map((m) => methodLabel[m]).join(', ')} ({user.email})
          </dd>
          <dt className="text-muted">Access</dt>
          <dd className="flex flex-wrap gap-2">
            {user.roles.map((role) => (
              <Badge key={role} tone={role === 'ADMIN' ? 'primary' : 'neutral'}>
                {role === 'ADMIN' ? 'Administrator' : role === 'REVIEWER' ? 'Reviewer' : 'Student'}
              </Badge>
            ))}
          </dd>
        </dl>
        {options.data?.password && !user.roles.some((r) => r !== 'STUDENT') && (
          <div className="flex flex-col items-start gap-3 border-t border-border pt-4">
            <p className="text-[14.5px] text-muted">
              {methods.includes('PASSWORD')
                ? 'To change your password, open the link we send to your email address.'
                : 'You can also sign in with your email address and a password. We send you a link to choose one.'}
            </p>
            <Button variant="secondary" loading={link.isPending} disabled={link.isSuccess} onClick={() => link.mutate()}>
              {methods.includes('PASSWORD') ? 'Change my password' : 'Add a password'}
            </Button>
            {link.isSuccess && <Alert tone="success" title={`We sent a link to ${user.email}. It works for one hour.`} />}
            {link.isError && (
              <Alert tone="error" title="The message wasn’t sent">
                {errorMessage(link.error)}
              </Alert>
            )}
          </div>
        )}
      </Card>

      <PlanCard />
      <BillingCard />

      <Card className="flex flex-col gap-3 border-danger-soft p-6">
        <h2 className="text-lg font-bold">Privacy</h2>
        <p className="text-muted">
          We keep your name and email address, and your photo if you use Google. Deleting your account removes them and signs you out everywhere.
          Anonymous statistics are kept. This can’t be undone.
        </p>
        <div>
          <Button variant="danger" onClick={() => setConfirmDelete(true)}>
            Delete my account
          </Button>
        </div>
      </Card>

      <Dialog
        open={confirmDelete}
        onClose={() => setConfirmDelete(false)}
        title="Delete your account?"
        description="Your personal details are removed and you are signed out on every device. You lose access to your results, saved lessons and any plan you have. Signing in again starts a new account. This can’t be undone."
        footer={
          <>
            <Button variant="secondary" onClick={() => setConfirmDelete(false)}>
              Keep my account
            </Button>
            <Button variant="danger" loading={remove.isPending} onClick={() => remove.mutate()}>
              Delete account
            </Button>
          </>
        }
      >
        {remove.isError && (
          <Alert tone="error" title="Couldn’t delete your account">
            {errorMessage(remove.error)}
          </Alert>
        )}
      </Dialog>
    </div>
  );
}

const longDate = new Intl.DateTimeFormat(undefined, { dateStyle: 'long' });

const paymentLabel = {
  SUCCEEDED: 'Paid',
  PENDING: 'Waiting for confirmation',
  FAILED: 'Failed',
  CANCELLED: 'Cancelled',
} as const;
const paymentTone = { SUCCEEDED: 'free', PENDING: 'warning', FAILED: 'danger', CANCELLED: 'neutral' } as const;

/** One active plan: what it covers, until when, and attempts left per exam type on each exam. */
function ActivePlanRow({ plan }: { plan: ActivePlan }) {
  return (
    <li className="flex flex-col gap-2 rounded-md border border-border p-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="flex items-center gap-2">
          <Badge tone={plan.source === 'CAMPAIGN' ? 'free' : 'premium'}>
            {plan.source === 'MANUAL' ? 'Given' : plan.source === 'CAMPAIGN' ? 'Free offer' : 'Plan'}
          </Badge>
          <span className="font-semibold">{plan.name}</span>
        </span>
        <span className="text-[13.5px] text-muted">Until {longDate.format(new Date(plan.endsAt))}</span>
      </div>
      {plan.scopeType === 'ALL' && (
        <p className="text-[14px] text-ink-2">
          Every exam · {describeLimits(plan.limits).join(' · ') || 'No exam types included'}
        </p>
      )}
      {plan.exams.length > 0 && (
        <ul className="flex flex-col divide-y divide-border text-[14px]">
          {plan.exams.map((exam) => (
            <li key={exam.examId} className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1 py-2">
              <Link to={`/exams/${exam.slug}`} className="font-semibold">
                {exam.title || 'Exam'}
              </Link>
              <span className="text-ink-2">
                {exam.modes
                  .map((m) =>
                    m.limit === null ? `${modeLabels[m.mode]}: unlimited` : `${modeLabels[m.mode]}: ${m.left} of ${m.limit} left`,
                  )
                  .join(' · ')}
              </span>
            </li>
          ))}
        </ul>
      )}
    </li>
  );
}

/** The student's active plans, or what free access means and when the last plan ended (FR-SUB-06). */
function PlanCard() {
  const me = useMySubscription();
  const onSale = usePlansOnSale();
  const ended = me.data?.periods
    .filter((p) => p.status === 'EXPIRED')
    .reduce<SubscriptionPeriod | null>((last, p) => (last === null || p.endsAt > last.endsAt ? p : last), null);
  return (
    <Card className="flex flex-col gap-4 p-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-lg font-bold">My plan</h2>
        {onSale && (
          <Link to="/plans" className="font-semibold">
            {me.data?.premium ? 'Get another plan' : 'See plans'}
          </Link>
        )}
      </div>
      {me.isPending ? (
        <Skeleton className="h-6 w-1/2" />
      ) : me.isError ? (
        <ErrorState title="We couldn’t load your plan" onRetry={() => void me.refetch()} />
      ) : me.data.plans.length > 0 ? (
        <>
          <ul className="flex flex-col gap-3">
            {me.data.plans.map((plan) => (
              <ActivePlanRow key={plan.id} plan={plan} />
            ))}
          </ul>
          <p className="text-[13.5px] text-muted">Plans don’t renew automatically. Unused attempts expire when the plan ends.</p>
        </>
      ) : (
        <div className="flex flex-col gap-2">
          <p className="flex flex-wrap items-center gap-2">
            <Badge tone="free">Free</Badge>
            <span>Free lessons, and the free attempts an exam offers.</span>
          </p>
          {ended && (
            <p className="text-[14.5px] text-ink-2">
              {ended.planName} ended on {longDate.format(new Date(ended.endsAt))}. Your results and saved lessons are still here.
            </p>
          )}
        </div>
      )}
    </Card>
  );
}

/** The latest payments, with a way to every payment and receipt (FR-SUB-08). */
function BillingCard() {
  const me = useMySubscription();
  if (!me.data) return null;
  const { payments } = me.data;
  return (
    <Card className="flex flex-col gap-4 p-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-lg font-bold">Billing</h2>
        {payments.length > 0 && (
          <Link to="/account/payments" className="font-semibold">
            All payments and receipts
          </Link>
        )}
      </div>
      {payments.length === 0 ? (
        <p className="text-muted">No payments yet.</p>
      ) : (
        <ul className="flex flex-col divide-y divide-border rounded-md border border-border">
          {payments.slice(0, 5).map((p) => (
            <li key={p.id} className="flex flex-wrap items-center justify-between gap-2 px-4 py-3 text-[14.5px]">
              <span>
                <span className="font-semibold">{p.planName}</span>
                <span className="block text-[13px] text-muted">
                  {longDate.format(new Date(p.createdAt))}
                  {p.provider === 'TEST' && ' · test payment'}
                  {p.status === 'SUCCEEDED' &&
                    p.premiumEndsAt &&
                    ` · Premium until ${longDate.format(new Date(p.premiumEndsAt))}`}
                  {p.failureReason === 'CHARGEDBACK' && ' · reversed'}
                  {p.refundedMinor > 0 && ` · ${formatPrice(p.refundedMinor, p.currency)} refunded`}
                </span>
              </span>
              <span className="flex items-center gap-3">
                <span className="tabular-nums">{formatPrice(p.amountMinor, p.currency)}</span>
                <Badge tone={paymentTone[p.status]}>{paymentLabel[p.status]}</Badge>
              </span>
            </li>
          ))}
        </ul>
      )}
    </Card>
  );
}
