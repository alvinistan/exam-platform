import { Suspense } from 'react';
import { NavLink, Outlet } from 'react-router';
import { useAuth } from '@/lib/auth/AuthContext';
import { useLearningCategories } from '@/features/learning/api';
import { AccountMenu } from './AccountMenu';
import { Brand } from './Brand';
import { PageLoading } from './PageLoading';

const navClass = ({ isActive }: { isActive: boolean }) =>
  `shrink-0 whitespace-nowrap rounded-sm px-2 py-2 text-[15px] font-semibold no-underline ${isActive ? 'text-primary' : 'text-ink-2 hover:text-ink'}`;

export function PublicLayout() {
  const { state } = useAuth();
  // Learn appears once a category has published lessons (Learning area, ADR-021).
  const learning = useLearningCategories();
  const hasLessons = (learning.data?.length ?? 0) > 0;
  return (
    <div className="flex min-h-dvh flex-col">
      <a
        href="#main"
        className="sr-only z-50 rounded-md bg-surface px-4 py-2 font-semibold focus:not-sr-only focus:fixed focus:left-4 focus:top-4"
      >
        Skip to content
      </a>
      <header className="border-b border-border bg-surface print:hidden">
        {/* Phones: the menu links take a row of their own under the logo, so the account button never covers them. */}
        <div className="mx-auto flex max-w-[1200px] flex-wrap items-center gap-x-4 px-4 pt-2 sm:min-h-[68px] sm:flex-nowrap sm:gap-6 sm:px-8 sm:pt-0">
          <Brand />
          <nav
            aria-label="Main"
            className="order-last -mx-2 flex w-[calc(100%+1rem)] items-center gap-1 overflow-x-auto pb-1 sm:order-none sm:mx-0 sm:w-auto sm:gap-3 sm:pb-0"
          >
            {state.status === 'signedIn' && (
              <NavLink to="/dashboard" className={navClass}>
                Dashboard
              </NavLink>
            )}
            <NavLink to="/exams" className={navClass}>
              Exams
            </NavLink>
            {hasLessons && (
              <NavLink to="/learn" className={navClass}>
                Learn
              </NavLink>
            )}
            <NavLink to="/plans" className={navClass}>
              Pricing
            </NavLink>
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
        <div className="mx-auto max-w-[1200px] px-4 py-6 text-sm text-muted sm:px-8">
          © {new Date().getFullYear()} Leenex Labs · From potential to power
        </div>
      </footer>
    </div>
  );
}
