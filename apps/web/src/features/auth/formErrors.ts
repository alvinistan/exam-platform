import type { FieldValues, Path, UseFormSetError } from 'react-hook-form';
import { ApiError } from '@/lib/api/problem';

/**
 * Puts the server's messages next to the boxes they are about. Returns the message to show above the form when
 * there is none for a box.
 */
export function showErrors<T extends FieldValues>(error: unknown, fields: Path<T>[], setError: UseFormSetError<T>): string | null {
  if (!(error instanceof ApiError)) return 'Something went wrong. Please try again.';
  const own = (error.problem?.errors ?? []).filter((e) => (fields as string[]).includes(e.field ?? ''));
  own.forEach((e, i) => setError(e.field as Path<T>, { message: e.message }, { shouldFocus: i === 0 }));
  return own.length > 0 ? null : (error.problem?.errors?.[0]?.message ?? error.message);
}
