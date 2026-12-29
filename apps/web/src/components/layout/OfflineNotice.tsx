import { useSyncExternalStore } from 'react';
import { WifiOff } from 'lucide-react';

function subscribe(changed: () => void) {
  window.addEventListener('online', changed);
  window.addEventListener('offline', changed);
  return () => {
    window.removeEventListener('online', changed);
    window.removeEventListener('offline', changed);
  };
}

/** Requests wait while the browser is offline and go on by themselves afterwards; this says so. */
export function OfflineNotice() {
  const online = useSyncExternalStore(subscribe, () => navigator.onLine);
  if (online) return null;
  return (
    <p
      role="alert"
      className="sticky top-0 z-40 flex items-center justify-center gap-2 bg-ink px-4 py-2.5 text-center text-[15px] font-semibold text-white print:hidden"
    >
      <WifiOff aria-hidden="true" className="size-4 flex-none" /> You’re offline. This page carries on when your connection is back.
    </p>
  );
}
