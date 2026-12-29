import { cn } from '@/lib/cn';

/** Loading placeholder. Decorative; pair it with a visually hidden "Loading…" status for screen readers. */
export function Skeleton({ className }: { className?: string }) {
  return (
    <div
      aria-hidden="true"
      className={cn(
        'animate-shimmer rounded-sm bg-[linear-gradient(90deg,var(--color-surface-2)_0%,var(--color-bg)_50%,var(--color-surface-2)_100%)] bg-[length:200%_100%]',
        className,
      )}
    />
  );
}
