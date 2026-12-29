import { Suspense } from 'react';
import { NavLink, Outlet } from 'react-router';
import {
  Bot,
  ChartColumn,
  ClipboardCheck,
  CreditCard,
  FileQuestion,
  FileSearch,
  FileText,
  FolderTree,
  Gauge,
  Gift,
  GraduationCap,
  KeyRound,
  Library,
  MessageSquareQuote,
  Network,
  Palette,
  PenLine,
  Receipt,
  Search,
  Settings2,
  Users,
  Target,
} from 'lucide-react';
import { cn } from '@/lib/cn';
import { PageLoading } from './PageLoading';

/**
 * Administration shell: side navigation plus content. Sections are added as their phases deliver them, so every
 * link here leads somewhere that works.
 */
export function AdminLayout() {
  const linkClass = ({ isActive }: { isActive: boolean }) =>
    cn(
      'flex min-h-10 items-center gap-2.5 rounded-sm px-3 py-2 text-[14.5px] font-medium no-underline',
      isActive ? 'bg-primary-soft font-semibold text-primary-ink' : 'text-ink-2 hover:bg-surface-2 hover:text-ink',
    );
  return (
    <div className="mx-auto flex w-full max-w-page flex-col gap-6 px-4 py-8 sm:px-8 md:flex-row">
      <aside className="md:w-56 md:flex-none">
        <p className="px-3 pb-2 text-xs font-bold tracking-wider text-muted uppercase">Administration</p>
        <nav aria-label="Administration" className="flex flex-row flex-wrap gap-1 md:flex-col">
          <NavLink to="/admin/exams" className={linkClass}>
            <FileText aria-hidden="true" className="size-4" /> Exams
          </NavLink>
          <NavLink to="/admin/questions" className={linkClass}>
            <FileQuestion aria-hidden="true" className="size-4" /> Question bank
          </NavLink>
          <NavLink to="/admin/learning" className={linkClass}>
            <GraduationCap aria-hidden="true" className="size-4" /> Learning
          </NavLink>
          <NavLink to="/admin/ai/overview" className={linkClass}>
            <Gauge aria-hidden="true" className="size-4" /> AI overview
          </NavLink>
          <NavLink to="/admin/library" className={linkClass}>
            <Library aria-hidden="true" className="size-4" /> Material library
          </NavLink>
          <NavLink to="/admin/ai/search" className={linkClass}>
            <Search aria-hidden="true" className="size-4" /> Material search
          </NavLink>
          <NavLink to="/admin/ai/map" className={linkClass}>
            <Network aria-hidden="true" className="size-4" /> Knowledge map
          </NavLink>
          <NavLink to="/admin/ai/papers" className={linkClass}>
            <FileSearch aria-hidden="true" className="size-4" /> Past papers
          </NavLink>
          <NavLink to="/admin/ai/needs" className={linkClass}>
            <Target aria-hidden="true" className="size-4" /> Topic needs
          </NavLink>
          <NavLink to="/admin/ai/writing" className={linkClass}>
            <PenLine aria-hidden="true" className="size-4" /> AI question writing
          </NavLink>
          <NavLink to="/review" className={linkClass}>
            <ClipboardCheck aria-hidden="true" className="size-4" /> Review AI questions
          </NavLink>
          <NavLink to="/admin/ai" end className={linkClass}>
            <Bot aria-hidden="true" className="size-4" /> AI settings
          </NavLink>
          <NavLink to="/admin/categories" className={linkClass}>
            <FolderTree aria-hidden="true" className="size-4" /> Categories
          </NavLink>
          <NavLink to="/admin/access" className={linkClass}>
            <KeyRound aria-hidden="true" className="size-4" /> Access
          </NavLink>
          <NavLink to="/admin/plans" className={linkClass}>
            <CreditCard aria-hidden="true" className="size-4" /> Plans
          </NavLink>
          <NavLink to="/admin/finance" className={linkClass}>
            <ChartColumn aria-hidden="true" className="size-4" /> Finance
          </NavLink>
          <NavLink to="/admin/payments" className={linkClass}>
            <Receipt aria-hidden="true" className="size-4" /> Payments &amp; refunds
          </NavLink>
          <NavLink to="/admin/promotions" className={linkClass}>
            <Gift aria-hidden="true" className="size-4" /> Promotions
          </NavLink>
          <NavLink to="/admin/appearance" className={linkClass}>
            <Palette aria-hidden="true" className="size-4" /> Appearance
          </NavLink>
          <NavLink to="/admin/reviews" className={linkClass}>
            <MessageSquareQuote aria-hidden="true" className="size-4" /> Student reviews
          </NavLink>
          <NavLink to="/admin/keys" className={linkClass}>
            <Settings2 aria-hidden="true" className="size-4" /> Sign-in &amp; payment keys
          </NavLink>
          <NavLink to="/admin/users" className={linkClass}>
            <Users aria-hidden="true" className="size-4" /> Users
          </NavLink>
        </nav>
      </aside>
      <div className="min-w-0 flex-1">
        <Suspense fallback={<PageLoading />}>
          <Outlet />
        </Suspense>
      </div>
    </div>
  );
}
