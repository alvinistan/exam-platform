import { useCallback, useEffect, useRef, useState } from 'react';
import type { JSONContent } from '@tiptap/react';
import { ApiError } from '@/lib/api/problem';
import { saveDraft, type DocumentVersion } from './studioApi';

export const AUTOSAVE_DELAY = 3000;
const RETRY_DELAY = 10000;

export type SaveState =
  | { kind: 'saved'; at: string | null }
  | { kind: 'dirty' }
  | { kind: 'saving' }
  /** The server refused the body; nothing is retried until the next edit. */
  | { kind: 'invalid'; problems: { path: string; message: string }[]; message: string }
  /** Someone else saved since; the admin decides whose version stays. */
  | { kind: 'conflict'; current: number }
  /** The server couldn't be reached; the change is kept here and retried. */
  | { kind: 'offline' };

/**
 * Autosave for one draft: saves {@link AUTOSAVE_DELAY} after the last change, with If-Match, and keeps the latest
 * body in memory until the server has it. Leaving the page with unsaved changes asks first.
 */
export function useAutosave(documentId: string, startEditVersion: number, onSaved: (v: DocumentVersion) => void) {
  const [state, setState] = useState<SaveState>({ kind: 'saved', at: null });
  const editVersion = useRef(startEditVersion);
  const pending = useRef<JSONContent | null>(null);
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const running = useRef(false);
  const blocked = useRef(false);
  /** AI output inserted in the editor since the last save; the next save records it. */
  const generated = useRef<string[]>([]);
  const savedCallback = useRef(onSaved);
  /** The latest save function, so a scheduled retry runs the current one. */
  const saveRef = useRef<() => Promise<void>>(() => Promise.resolve());
  useEffect(() => {
    savedCallback.current = onSaved;
  }, [onSaved]);

  const schedule = useCallback((delay: number, run: () => void) => {
    if (timer.current) clearTimeout(timer.current);
    timer.current = setTimeout(run, delay);
  }, []);

  const save = useCallback(async (): Promise<void> => {
    if (timer.current) clearTimeout(timer.current);
    const body = pending.current;
    if (!body || running.current || blocked.current) return;
    running.current = true;
    setState({ kind: 'saving' });
    try {
      const sent = [...generated.current];
      const v = await saveDraft(documentId, editVersion.current, body, sent);
      editVersion.current = v.editVersion;
      generated.current = generated.current.filter((id) => !sent.includes(id));
      savedCallback.current(v);
      if (pending.current === body) {
        pending.current = null;
        setState({ kind: 'saved', at: v.updatedAt });
      } else {
        setState({ kind: 'dirty' });
        schedule(AUTOSAVE_DELAY, () => void saveRef.current());
      }
    } catch (e) {
      if (e instanceof ApiError && e.status === 409) {
        blocked.current = true;
        setState({ kind: 'conflict', current: e.problem?.currentEditVersion ?? editVersion.current });
      } else if (e instanceof ApiError && e.status === 400) {
        setState({ kind: 'invalid', problems: e.problem?.bodyProblems ?? [], message: e.message });
      } else {
        setState({ kind: 'offline' });
        schedule(RETRY_DELAY, () => void saveRef.current());
      }
    } finally {
      running.current = false;
    }
  }, [documentId, schedule]);
  useEffect(() => {
    saveRef.current = save;
  }, [save]);

  const change = useCallback(
    (body: JSONContent) => {
      pending.current = body;
      if (blocked.current) return;
      setState({ kind: 'dirty' });
      schedule(AUTOSAVE_DELAY, () => void save());
    },
    [save, schedule],
  );

  /** Keep my version: save it over the other one. */
  const overwrite = useCallback(
    (current: number) => {
      editVersion.current = current;
      blocked.current = false;
      void save();
    },
    [save],
  );

  const unsaved = state.kind !== 'saved';
  useEffect(() => {
    if (!unsaved) return undefined;
    const warn = (e: BeforeUnloadEvent) => {
      e.preventDefault();
    };
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [unsaved]);

  // switching topic or leaving: send what's left
  useEffect(
    () => () => {
      if (timer.current) clearTimeout(timer.current);
      const body = pending.current;
      if (body && !blocked.current && !running.current) {
        void saveDraft(documentId, editVersion.current, body, generated.current).catch(() => undefined);
      }
    },
    [documentId],
  );

  /** Records that AI output was inserted, so the next save carries its provenance. */
  const addGenerated = useCallback((requestId: string) => {
    if (!generated.current.includes(requestId)) generated.current = [...generated.current, requestId];
  }, []);

  /** The draft's edit version as the server last confirmed it. */
  const currentEditVersion = useCallback(() => editVersion.current, []);

  return { state, change, save: () => void save(), overwrite, unsaved, addGenerated, currentEditVersion };
}
