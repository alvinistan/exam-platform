import { ErrorState } from '@/components/ui';

/**
 * Shown when a page breaks or part of it can't be downloaded: a dropped connection, or a new version of the site
 * published while this one was open. Reloading fetches what is missing; answers and progress are kept on the server.
 */
export function PageError() {
  return (
    <>
      <title>This page didn’t load · Edubito</title>
      <ErrorState title="This page didn’t load" onRetry={() => window.location.reload()}>
        <p>Check your connection, then try again. Answers already saved are safe.</p>
      </ErrorState>
    </>
  );
}
