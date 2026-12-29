import { Suspense } from 'react';
import { Link, NavLink, Outlet, useLocation } from 'react-router';
import { BookOpen, ChartNoAxesColumn, LayoutDashboard, ListChecks } from 'lucide-react';
import { useAvailability, usePlansOnSale } from '@/features/availability/useAvailability';
import { useApplyAppearance } from '@/features/appearance/api';
import { useAuth } from '@/lib/auth/AuthContext';
import { cn } from '@/lib/cn';
import { AccountMenu } from './AccountMenu';
import { Brand } from './Brand';
import { OfflineNotice } from './OfflineNotice';
import { PageLoading } from './PageLoading';

const navClass = ({ isActive }: { isActive: boolean }) =>
  `shrink-0 whitespace-nowrap rounded-sm px-2 py-2 text-[15px] font-semibold no-underline ${isActive ? 'text-primary' : 'text-ink-2 hover:text-ink'}`;

const studentLinks = [
  { to: '/dashboard', label: 'Dashboard', icon: LayoutDashboard },
  { to: '/learn', label: 'Courses', icon: BookOpen },
  { to: '/exams', label: 'Practice', icon: ListChecks },
  { to: '/progress', label: 'Progress', icon: ChartNoAxesColumn },
] as const;

/**
 * The site's frame. Signed-in students get Dashboard, Courses, Practice and Progress: along the top, or in a bottom
 * bar on phones. Visitors see Courses, plus Practice and Pricing once there is something to practise or buy.
 */
export function PublicLayout() {
  const { state } = useAuth();
  const { pathname } = useLocation();
  useApplyAppearance();
  const { courses, exams } = useAvailability();
  const plansOnSale = usePlansOnSale();
  const signedIn = state.status === 'signedIn';
  // A question in progress gets the whole screen: no bar over the answers or the submit button.
  const bottomBar = signedIn && !/^\/(try\/)?attempts\//.test(pathname);
  const links = signedIn
    ? studentLinks
    : [
        { to: '/learn', label: 'Courses' },
        ...(exams ? [{ to: '/exams', label: 'Practice' }] : []),
        ...(plansOnSale ? [{ to: '/plans', label: 'Pricing' }] : []),
      ];
  return (
    <div className="flex min-h-dvh flex-col">
      <a
        href="#main"
        className="sr-only z-50 rounded-md bg-surface px-4 py-2 font-semibold focus:not-sr-only focus:fixed focus:left-4 focus:top-4"
      >
        Skip to content
      </a>
      <OfflineNotice />
      <header className="border-b border-border bg-surface print:hidden">
        {/* Phones: the menu links take a row of their own under the logo, or move to the bottom bar when signed in. */}
        <div className="mx-auto flex max-w-page flex-wrap items-center gap-x-4 px-4 pt-2 min-h-14 sm:min-h-[68px] sm:flex-nowrap sm:gap-6 sm:px-8 sm:pt-0">
          <Brand />
          <nav
            aria-label="Main"
            className={cn(
              'order-last -mx-2 w-[calc(100%+1rem)] items-center gap-1 overflow-x-auto pb-1 sm:order-none sm:mx-0 sm:flex sm:w-auto sm:gap-3 sm:pb-0',
              bottomBar ? 'hidden' : 'flex',
            )}
          >
            {links.map(({ to, label }) => (
              <NavLink key={to} to={to} className={navClass}>
                {label}
              </NavLink>
            ))}
            {state.status === 'signedOut' && (courses || exams) && (
              <Link to="/#how-it-works" className={navClass({ isActive: false })}>
                How it works
              </Link>
            )}
          </nav>
          <div className="ml-auto">
            <AccountMenu />
          </div>
        </div>
      </header>
      <main id="main" tabIndex={-1} className="flex-1 focus:shadow-none">
        <Suspense fallback={<PageLoading />}>
          <Outlet />
        </Suspense>
      </main>
      <footer className="border-t border-border bg-surface print:hidden">
        <div className="mx-auto flex max-w-page flex-wrap items-center justify-between gap-x-6 gap-y-1 px-4 py-6 text-sm text-muted sm:px-8">
          <p>
            <span className="font-bold text-ink">Edubito</span> · Understand more. Remember better.
          </p>
          {/* Leenex Labs is the operating company: owner decision, 29 Dec 2026. */}
          <p>© {new Date().getFullYear()} Leenex Labs</p>
        </div>
      </footer>
      {bottomBar && (
        <nav
          aria-label="Shortcuts"
          data-bottom-nav
          className="sticky bottom-0 z-30 border-t border-border bg-surface pb-[env(safe-area-inset-bottom)] sm:hidden print:hidden"
        >
          <ul className="grid grid-cols-4">
            {studentLinks.map(({ to, label, icon: Icon }) => (
              <li key={to}>
                <NavLink
                  to={to}
                  className={({ isActive }) =>
                    cn(
                      'flex min-h-14 flex-col items-center justify-center gap-0.5 text-[12.5px] font-semibold no-underline',
                      isActive ? 'text-primary shadow-[inset_0_2px_0_var(--color-primary)]' : 'text-muted hover:text-ink',
                    )
                  }
                >
                  <Icon aria-hidden="true" className="size-5" />
                  {label}
                </NavLink>
              </li>
            ))}
          </ul>
        </nav>
      )}
    </div>
  );
}
