/**
 * Temporary Edubito mark: a lower-case "e" on the brand teal. The owner's own symbol replaces it here, in
 * public/favicon.svg, and nowhere else.
 */
export function BrandMark({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 32 32" aria-hidden="true" className={className}>
      <rect width="32" height="32" rx="8" fill="var(--color-primary)" />
      <path d="M8.5 16.5h15a7.5 7.5 0 1 0-2.6 5.2" fill="none" stroke="#fff" strokeWidth="3.4" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}
