import { Alert, Button, Dialog } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { mediaProblems } from './studioApi';

const message = (e: unknown) => (e instanceof ApiError ? e.message : 'Please try again.');

/** Confirms publishing; a refusal lists the files that aren't ready. */
export function PublishDialog({
  version,
  replaces,
  pending,
  error,
  onCancel,
  onPublish,
}: {
  version: number;
  replaces?: number | null;
  pending: boolean;
  error: unknown;
  onCancel: () => void;
  onPublish: () => void;
}) {
  const files = mediaProblems(error);
  return (
    <Dialog
      open
      onClose={onCancel}
      title={`Publish version ${version}?`}
      description={
        replaces
          ? `Students see it straight away instead of version ${replaces}, which you can put back later.`
          : 'Students see it straight away.'
      }
      footer={
        <>
          <Button variant="secondary" onClick={onCancel}>
            Cancel
          </Button>
          <Button loading={pending} onClick={onPublish}>
            Publish
          </Button>
        </>
      }
    >
      {error !== null && error !== undefined && (
        <Alert tone="error" title="It wasn’t published">
          <p>{message(error)}</p>
          {files.length > 1 && (
            <ul className="mt-1 list-disc pl-5 text-[13px]">
              {files.map((f) => (
                <li key={f.key}>
                  “{f.name}” {f.reason}
                </li>
              ))}
            </ul>
          )}
        </Alert>
      )}
    </Dialog>
  );
}
