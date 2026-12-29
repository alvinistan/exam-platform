import type { ReactNode } from 'react';
import { Link, useSearchParams } from 'react-router';
import { Check, CreditCard, Gift, Layers, BookOpen, Sparkles } from 'lucide-react';
import type { LucideIcon } from 'lucide-react';
import { Alert, Badge, Card, EmptyState, ErrorState, Skeleton, buttonClasses } from '@/components/ui';
import { useCategories } from '@/features/exams/api';
import { StudyLinks } from '@/features/availability/StudyLinks';
import { useAvailability } from '@/features/availability/useAvailability';
import { useAuth } from '@/lib/auth/AuthContext';
import { cn } from '@/lib/cn';
import {
  describeLimits,
  formatPrice,
  formatPriceShort,
  monthsLabel,
  perMonth,
  priceIn,
  priceNow,
  useMySubscription,
  useOffers,
  usePlans,
  type Currency,
  type Offer,
  type PublicPlan,
} from './api';

const longDate = new Intl.DateTimeFormat(undefined, { dateStyle: 'long' });
const shortDate = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' });

/**
 * /plans — plans on sale, priced by the administrator: single subjects, bundles by category, and everything. Public;
 * choosing one asks the visitor to sign in. ?exam= narrows to plans that include that exam; ?currency= picks LKR or USD.
 */
export function PlansPage() {
  const [params, setParams] = useSearchParams();
  const examId = params.get('exam') ?? undefined;
  const currency: Currency = params.get('currency') === 'USD' ? 'USD' : 'LKR';
  const plans = usePlans({ examId });
  const categories = useCategories();
  const { state } = useAuth();
  const mine = useMySubscription();
  const available = useAvailability();
  // Prices, currency and payment terms only make sense while something is on sale.
  const nothingOnSale = plans.data?.plans.length === 0;

  const setCurrency = (c: Currency) => {
    const next = new URLSearchParams(params);
    next.set('currency', c);
    setParams(next, { replace: true });
  };
  const examTitle = examId ? plans.data?.plans.flatMap((p) => p.exams).find((e) => e.examId === examId)?.title : undefined;

  return (
    <div className="mx-auto flex max-w-[1100px] flex-col gap-8 px-4 py-8 sm:px-8 sm:py-12">
      <title>Pricing · Edubito</title>
      <header className="flex flex-col gap-3">
        <h1 className="text-3xl font-extrabold tracking-tight sm:text-4xl">
          {examTitle ? `Plans for ${examTitle}` : nothingOnSale ? 'Pricing' : 'Find the right study plan'}
        </h1>
        {plans.data && !nothingOnSale && (
          <p className="max-w-2xl text-lg text-ink-2">Compare available access, learning resources and practice allowances.</p>
        )}
        <div className="flex flex-wrap items-center justify-between gap-3">
          {examId ? (
            <Link to={{ pathname: '/plans', search: currency === 'USD' ? '?currency=USD' : '' }} className="font-semibold">
              See all plans
            </Link>
          ) : (
            <span />
          )}
          {!nothingOnSale && <CurrencySwitch value={currency} onChange={setCurrency} />}
        </div>
      </header>

      {state.status === 'signedIn' && mine.data && mine.data.plans.length > 0 && (
        <Alert tone="success" title={`You have ${mine.data.plans.length === 1 ? 'a plan' : `${mine.data.plans.length} plans`}`}>
          {mine.data.premiumEndsAt && <>The last one ends on {longDate.format(new Date(mine.data.premiumEndsAt))}. </>}A new plan
          starts straight away and adds to what you have.{' '}
          <Link to="/account" className="font-semibold">
            See your plans
          </Link>
        </Alert>
      )}

      <OffersBanner />

      {plans.data?.testPayments && <TestModeNotice />}
      {plans.data?.provider === 'NONE' && !nothingOnSale && (
        <Alert tone="info" title="Paid plans are not yet available">
          You can compare them here. Payments aren’t open yet.
        </Alert>
      )}

      {plans.isPending ? (
        <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
          {[0, 1, 2, 3].map((i) => (
            <Skeleton key={i} className="h-64" />
          ))}
        </div>
      ) : plans.isError ? (
        <ErrorState title="We couldn’t load the plans" onRetry={() => void plans.refetch()} />
      ) : plans.data.plans.length === 0 ? (
        <EmptyState
          icon={CreditCard}
          title={examId ? 'No plans for this exam yet' : 'Paid plans are not yet available'}
          action={(available.courses || available.exams) && <StudyLinks />}
        >
          {(available.courses || available.exams) && <p>Explore available free resources.</p>}
        </EmptyState>
      ) : (
        <PlanSections
          plans={plans.data.plans}
          currency={currency}
          categoryName={(id) => categories.data?.find((c) => c.id === id)?.name}
        />
      )}

      {plans.data && !nothingOnSale && (
        <p className="text-[13.5px] text-muted">
          Payments are processed by PayHere. One payment for the selected access period. No automatic renewal. Unused attempts
          expire when the plan ends.
        </p>
      )}
    </div>
  );
}

/** Free access open to every student right now (campaigns), with what it includes. Shows nothing when there is none. */
export function OffersBanner() {
  const offers = useOffers();
  const { state } = useAuth();
  if (!offers.data || offers.data.length === 0) return null;
  return (
    <div className="flex flex-col gap-3">
      {offers.data.map((o) => (
        <Alert key={o.id} tone="success" title={o.name}>
          <span className="inline-flex items-start gap-1.5">
            <Gift aria-hidden="true" className="mt-0.5 size-4 flex-none" />
            <span>
              Free for every student until {longDate.format(new Date(o.endsAt))}: {offerScope(o)}.{' '}
              {describeLimits(o.limits).join(' · ')}.{' '}
              {state.status === 'signedIn' ? (
                'It’s already on your account.'
              ) : (
                <Link to="/signin" className="font-semibold">
                  Sign in to use it
                </Link>
              )}
            </span>
          </span>
        </Alert>
      ))}
    </div>
  );
}

function offerScope(o: Offer): string {
  if (o.scopeType === 'ALL') return 'every exam';
  return o.exams.map((e) => e.title).join(', ');
}

export function TestModeNotice() {
  return (
    <Alert tone="warning" title="Test payments">
      Real payments aren’t switched on yet. Choosing a plan opens a test page where no money moves.
    </Alert>
  );
}

function CurrencySwitch({ value, onChange }: { value: Currency; onChange: (c: Currency) => void }) {
  return (
    <div role="radiogroup" aria-label="Currency" className="inline-flex rounded-md border border-border bg-surface p-1">
      {(['LKR', 'USD'] as const).map((c) => (
        <button
          key={c}
          type="button"
          role="radio"
          aria-checked={value === c}
          onClick={() => onChange(c)}
          className={cn(
            'rounded px-3.5 py-1.5 text-[14px] font-semibold',
            value === c ? 'bg-primary text-white' : 'text-ink-2 hover:bg-surface-2',
          )}
        >
          {c === 'LKR' ? 'LKR (Rs)' : 'USD ($)'}
        </button>
      ))}
    </div>
  );
}

interface Group {
  key: string;
  title: string;
  plans: PublicPlan[];
}

/** Bundles by category, then single subjects by exam, then everything; each group sorted by length. */
function PlanSections({
  plans,
  currency,
  categoryName,
}: {
  plans: PublicPlan[];
  currency: Currency;
  categoryName: (id: string) => string | undefined;
}) {
  const groups = (scope: PublicPlan['scopeType'], keyOf: (p: PublicPlan) => string, titleOf: (p: PublicPlan) => string) => {
    const map = new Map<string, Group>();
    for (const p of plans.filter((x) => x.scopeType === scope)) {
      const key = keyOf(p);
      const g = map.get(key) ?? { key, title: titleOf(p), plans: [] };
      g.plans.push(p);
      map.set(key, g);
    }
    return [...map.values()].map((g) => ({ ...g, plans: g.plans.sort((a, b) => a.durationMonths - b.durationMonths) }));
  };
  const bundles = groups(
    'BUNDLE',
    (p) =>
      p.exams
        .map((e) => e.examId)
        .sort()
        .join(','),
    (p) => (p.categoryId && categoryName(p.categoryId)) || 'Bundle',
  );
  const singles = groups(
    'EXAM',
    (p) => p.exams[0]?.examId ?? p.id,
    (p) => p.exams[0]?.title ?? 'One exam',
  );
  const everything = groups(
    'ALL',
    () => 'all',
    () => 'Every exam',
  );

  return (
    <div className="flex flex-col gap-10">
      {bundles.length > 0 && (
        <Section icon={Layers} title="Subject bundles" intro="One price for a group of subjects.">
          {bundles.map((g) => (
            <GroupRow key={g.key} group={g} currency={currency} showSubjects />
          ))}
        </Section>
      )}
      {singles.length > 0 && (
        <Section icon={BookOpen} title="Single subjects" intro="Just the subject you need.">
          {singles.map((g) => (
            <GroupRow key={g.key} group={g} currency={currency} />
          ))}
        </Section>
      )}
      {everything.length > 0 && (
        <Section icon={Sparkles} title="Everything" intro="Every exam on the site, including new ones.">
          {everything.map((g) => (
            <GroupRow key={g.key} group={g} currency={currency} />
          ))}
        </Section>
      )}
    </div>
  );
}

function Section({
  icon: Icon,
  title,
  intro,
  children,
}: {
  icon: LucideIcon;
  title: string;
  intro: string;
  children: ReactNode;
}) {
  return (
    <section className="flex flex-col gap-5" aria-label={title}>
      <div className="flex items-center gap-3">
        <span className="flex size-9 items-center justify-center rounded-md bg-primary-soft text-primary">
          <Icon aria-hidden="true" className="size-5" />
        </span>
        <div>
          <h2 className="text-xl font-bold">{title}</h2>
          <p className="text-[14.5px] text-muted">{intro}</p>
        </div>
      </div>
      {children}
    </section>
  );
}

function GroupRow({ group, currency, showSubjects }: { group: Group; currency: Currency; showSubjects?: boolean }) {
  // "Best value": the lowest price per month in this group, when there's a real difference.
  const monthly = group.plans.map((p) => {
    const price = priceNow(p, currency);
    return price === null ? null : perMonth(price, p.durationMonths);
  });
  const known = monthly.filter((m): m is number => m !== null);
  const cheapest = known.length > 1 ? Math.min(...known) : null;
  const priciest = known.length > 1 ? Math.max(...known) : null;
  const subjects = group.plans[0]?.exams ?? [];
  return (
    <div className="flex flex-col gap-3">
      <div className="flex flex-col gap-1">
        <h3 className="text-lg font-bold">{group.title}</h3>
        {showSubjects && subjects.length > 0 && (
          <p className="text-[14px] text-ink-2">
            {subjects.length} subjects: {subjects.map((e) => e.title).join(', ')}
          </p>
        )}
      </div>
      <ul className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        {group.plans.map((p, i) => {
          const m = monthly[i];
          const best = cheapest !== null && m === cheapest && cheapest < (priciest ?? 0);
          const saving = best && priciest ? Math.round((1 - cheapest / priciest) * 100) : 0;
          return (
            <li key={p.id}>
              <PlanCard plan={p} currency={currency} best={best} saving={saving} />
            </li>
          );
        })}
      </ul>
    </div>
  );
}

function PlanCard({ plan, currency, best, saving }: { plan: PublicPlan; currency: Currency; best: boolean; saving: number }) {
  const price = priceNow(plan, currency);
  const regular = priceIn(plan, currency);
  const onSale = price !== null && regular !== null && price < regular;
  return (
    <Card className={cn('flex h-full flex-col gap-4 p-5', best && 'border-primary ring-2 ring-primary/20')}>
      <div className="flex items-start justify-between gap-2">
        <h4 className="text-[16.5px] font-bold">{plan.name}</h4>
        <span className="flex flex-wrap justify-end gap-1">
          {onSale && <Badge tone="warning">Sale</Badge>}
          {best && <Badge tone="primary">Best value</Badge>}
        </span>
      </div>
      {price === null ? (
        <p className="text-[14.5px] text-muted">Not sold in {currency}. Switch currency above.</p>
      ) : (
        <div>
          {onSale && (
            <p className="text-[14px] text-muted">
              <span className="sr-only">Regular price </span>
              <span className="tabular-nums line-through">{formatPriceShort(regular, currency)}</span>
              {plan.saleEndsAt && <> · sale ends {shortDate.format(new Date(plan.saleEndsAt))}</>}
            </p>
          )}
          <p className="text-3xl font-extrabold tracking-tight tabular-nums">
            {onSale && <span className="sr-only">Sale price </span>}
            {formatPriceShort(price, currency)}
          </p>
          <p className="text-[14px] text-muted">
            for {monthsLabel(plan.durationMonths)}
            {plan.durationMonths > 1 && <> · {formatPrice(perMonth(price, plan.durationMonths), currency)} a month</>}
          </p>
          {saving > 0 && <p className="mt-1 text-[13.5px] font-semibold text-success-ink">Save {saving}% a month</p>}
        </div>
      )}
      <ul className="flex flex-col gap-1.5 text-[14px] text-ink-2">
        {describeLimits(plan.limits).map((line) => (
          <li key={line} className="flex items-start gap-2">
            <Check aria-hidden="true" className="mt-0.5 size-4 flex-none text-success" />
            {plan.scopeType === 'BUNDLE' ? `${line} per subject` : line}
          </li>
        ))}
        {plan.learning && plan.learning.scope !== 'NONE' && (
          <li className="flex items-start gap-2">
            <Check aria-hidden="true" className="mt-0.5 size-4 flex-none text-success" />
            {plan.learning.scope === 'ALL'
              ? 'Every lesson in every course'
              : `Lessons in ${plan.learning.categoryIds.length} ${plan.learning.categoryIds.length === 1 ? 'category' : 'categories'}`}
          </li>
        )}
      </ul>
      {plan.description && <p className="text-[13.5px] text-muted">{plan.description}</p>}
      {price !== null && (
        <Link
          to={`/checkout/${plan.id}?currency=${currency}`}
          className={cn(buttonClasses(best ? 'primary' : 'secondary'), 'mt-auto w-full')}
          aria-label={`Choose ${plan.name}, ${formatPrice(price, currency)}`}
        >
          Choose
        </Link>
      )}
    </Card>
  );
}
