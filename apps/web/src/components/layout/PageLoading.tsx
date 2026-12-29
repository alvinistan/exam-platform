/** Shown while a page's code is downloading. */
export function PageLoading() {
  return (
    <p role="status" aria-busy="true" className="px-4 py-16 text-center text-muted">
      Loading…
    </p>
  );
}
