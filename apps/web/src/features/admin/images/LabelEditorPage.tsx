import { useEffect, useRef, useState, type KeyboardEvent, type PointerEvent } from 'react';
import { Link, useParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Check, Send, Trash2 } from 'lucide-react';
import {
  Alert,
  Badge,
  Button,
  Card,
  CheckboxField,
  EmptyState,
  ErrorState,
  SelectField,
  Skeleton,
  TextField,
} from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { useLibrary } from '@/features/admin/catalog/api';
import { fetchVersionFile } from '@/features/admin/library/api';
import { BANK_LABEL, useBankStatus } from '@/features/admin/writing/api';
import {
  KIND_LABEL,
  approveLabels,
  fetchLabelPicture,
  labelKeys,
  saveLabels,
  sendLabelQuestions,
  useLabelQuestions,
  useLabels,
  type LabelKind,
  type LabelSendResult,
  type Labels,
  type Marker,
} from './api';

const LETTERS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ'.split('');
const clamp = (n: number) => Math.min(1, Math.max(0, Math.round(n * 1000) / 1000));
const message = (e: unknown) =>
  e instanceof ApiError ? (e.problem?.errors?.[0]?.message ?? e.problem?.detail ?? e.message) : 'That didn’t work. Try again.';
const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

/** A picture fetched with the access token, shown from a temporary object URL. */
function useBlobUrl(load: (() => Promise<Blob>) | null, key: string) {
  const [url, setUrl] = useState<string>();
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    if (!load) return;
    let alive = true;
    let made: string | undefined;
    load()
      .then((b) => {
        made = URL.createObjectURL(b);
        if (alive) setUrl(made);
      })
      .catch(() => {
        if (alive) setFailed(true);
      });
    return () => {
      alive = false;
      if (made) URL.revokeObjectURL(made);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reload only when the key changes
  }, [key]);
  return { url, failed };
}

/**
 * Labelling a diagram (AI extension Phase 12): letters on its parts, a name for each, saved as revisions. An approved
 * revision makes questions (no AI: the answers are these labels), sent to the question bank for review.
 */
export function LabelEditorPage() {
  const { materialId = '' } = useParams();
  const labels = useLabels(materialId);
  if (labels.isPending) return <Skeleton className="h-96" />;
  if (labels.isError) {
    return (
      <ErrorState title="Couldn’t open the labels" onRetry={() => void labels.refetch()}>
        <p>{message(labels.error)}</p>
      </ErrorState>
    );
  }
  // Remount the editor after each save, so it starts from what was saved.
  return <Editor key={`${labels.data.version}`} labels={labels.data} />;
}

function Editor({ labels: l }: { labels: Labels }) {
  const queryClient = useQueryClient();
  const [markers, setMarkers] = useState<Marker[]>(l.markers);
  const [altText, setAltText] = useState(l.altText);
  const [note, setNote] = useState('');
  const [selected, setSelected] = useState<string>();
  const [error, setError] = useState<string>();
  const dirty = JSON.stringify(markers) !== JSON.stringify(l.markers) || altText !== l.altText;
  const picture = useBlobUrl(() => fetchVersionFile(l.materialId, l.versionNo), `${l.materialId}-${l.versionNo}`);
  const area = useRef<HTMLDivElement>(null);
  const dragging = useRef<string>(undefined);

  const saved = (next: Labels) => {
    setError(undefined);
    queryClient.setQueryData(labelKeys.one(l.materialId), next);
  };
  const save = useMutation({
    mutationFn: () =>
      saveLabels(l.materialId, l.version, {
        markers: markers.map((m) => ({ ...m, text: m.text?.trim() ? m.text.trim() : null })),
        altText: altText.trim() || null,
        note: note.trim() || null,
      }),
    onSuccess: saved,
    onError: (e) => setError(message(e)),
  });
  const approve = useMutation({
    mutationFn: () => approveLabels(l.materialId, l.version, l.revision),
    onSuccess: saved,
    onError: (e) => setError(message(e)),
  });

  const at = (clientX: number, clientY: number) => {
    const r = area.current?.getBoundingClientRect();
    if (!r || r.width === 0 || r.height === 0) return null;
    return { x: clamp((clientX - r.left) / r.width), y: clamp((clientY - r.top) / r.height) };
  };
  const update = (letter: string, change: Partial<Marker>) =>
    setMarkers((ms) => ms.map((m) => (m.letter === letter ? { ...m, ...change } : m)));
  const remove = (letter: string) => {
    setMarkers((ms) => ms.filter((m) => m.letter !== letter));
    setSelected(undefined);
  };
  const add = (e: PointerEvent<HTMLDivElement>) => {
    if (e.target !== e.currentTarget && !(e.target instanceof HTMLImageElement)) return;
    const free = LETTERS.find((x) => !markers.some((m) => m.letter === x));
    const p = at(e.clientX, e.clientY);
    if (!free || !p) return;
    setMarkers((ms) => [...ms, { letter: free, ...p, text: null }].sort((a, b) => a.letter.localeCompare(b.letter)));
    setSelected(free);
  };
  const onKey = (letter: string, e: KeyboardEvent<HTMLButtonElement>) => {
    const step = e.shiftKey ? 0.05 : 0.01;
    const m = markers.find((x) => x.letter === letter);
    if (!m) return;
    const moves: Record<string, Partial<Marker>> = {
      ArrowLeft: { x: clamp(m.x - step) },
      ArrowRight: { x: clamp(m.x + step) },
      ArrowUp: { y: clamp(m.y - step) },
      ArrowDown: { y: clamp(m.y + step) },
    };
    const move = moves[e.key];
    if (move) {
      e.preventDefault();
      update(letter, move);
    } else if (e.key === 'Delete' || e.key === 'Backspace') {
      e.preventDefault();
      remove(letter);
    }
  };
  const named = markers.filter((m) => m.text?.trim()).length;

  return (
    <div className="flex flex-col gap-6">
      <div>
        <p className="text-[14px]">
          <Link to={`/admin/library/${l.materialId}`}>{l.title}</Link>
        </p>
        <h1 className="text-2xl font-extrabold tracking-tight">Label the diagram</h1>
        <p className="mt-1 flex flex-wrap items-center gap-2 text-[14px] text-muted">
          {l.revision === 0 ? <Badge tone="neutral">Not saved yet</Badge> : <Badge tone="neutral">Revision {l.revision}</Badge>}
          {l.approvedRevision !== null && <Badge tone="free">Revision {l.approvedRevision} approved</Badge>}
          {dirty && <Badge tone="warning">Unsaved changes</Badge>}
        </p>
      </div>
      {error && <Alert tone="error" title={error} />}

      <div className="grid items-start gap-5 lg:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
        <Card className="flex min-w-0 flex-col gap-3 p-4">
          <p id="label-help" className="text-[14px] text-muted">
            Click the picture to add a letter. Drag a letter to move it, or select it and use the arrow keys (Shift for bigger
            steps). Delete removes it.
          </p>
          {picture.failed ? (
            <Alert tone="error" title="The picture couldn’t be loaded." />
          ) : !picture.url ? (
            <Skeleton className="aspect-[4/3] w-full" />
          ) : (
            <div
              ref={area}
              className="relative cursor-crosshair touch-none select-none overflow-hidden rounded-md border border-border"
              onPointerDown={add}
            >
              <img src={picture.url} alt={altText} className="block w-full" draggable={false} />
              {markers.map((m) => (
                <button
                  key={m.letter}
                  type="button"
                  aria-describedby="label-help"
                  aria-label={`Label ${m.letter}${m.text?.trim() ? `: ${m.text.trim()}` : ', not named yet'}`}
                  aria-pressed={selected === m.letter}
                  className={`absolute grid size-8 -translate-x-1/2 -translate-y-1/2 cursor-grab place-items-center rounded-full border-[3px] bg-white text-[15px] font-extrabold text-ink shadow-md ${
                    selected === m.letter ? 'border-primary ring-4 ring-primary/30' : 'border-ink'
                  }`}
                  style={{ left: `${m.x * 100}%`, top: `${m.y * 100}%` }}
                  onPointerDown={(e) => {
                    e.stopPropagation();
                    e.currentTarget.setPointerCapture(e.pointerId);
                    dragging.current = m.letter;
                    setSelected(m.letter);
                  }}
                  onPointerMove={(e) => {
                    if (dragging.current !== m.letter) return;
                    const p = at(e.clientX, e.clientY);
                    if (p) update(m.letter, p);
                  }}
                  onPointerUp={() => {
                    dragging.current = undefined;
                  }}
                  onFocus={() => setSelected(m.letter)}
                  onKeyDown={(e) => onKey(m.letter, e)}
                >
                  {m.letter}
                </button>
              ))}
            </div>
          )}
        </Card>

        <Card className="flex min-w-0 flex-col gap-4 p-5">
          <div>
            <h2 className="font-bold">Labels</h2>
            <p className="text-[14px] text-muted">
              Name each part. Questions need at least 4 named parts, each with its own name ({named} named).
            </p>
          </div>
          {markers.length === 0 ? (
            <p className="text-[14.5px] text-ink-2">No letters yet. Click the picture to add one.</p>
          ) : (
            <ul className="flex flex-col gap-2">
              {markers.map((m) => (
                <li key={m.letter} className="flex items-end gap-2">
                  <span
                    className={`mb-1.5 grid size-8 flex-none place-items-center rounded-full border-[3px] bg-white font-extrabold ${
                      selected === m.letter ? 'border-primary' : 'border-ink'
                    }`}
                    aria-hidden="true"
                  >
                    {m.letter}
                  </span>
                  <div className="min-w-0 flex-1">
                    <TextField
                      label={`Name of ${m.letter}`}
                      value={m.text ?? ''}
                      maxLength={80}
                      onFocus={() => setSelected(m.letter)}
                      onChange={(e) => update(m.letter, { text: e.target.value })}
                    />
                  </div>
                  <Button variant="ghost" size="sm" aria-label={`Remove ${m.letter}`} onClick={() => remove(m.letter)}>
                    <Trash2 aria-hidden="true" className="size-4" />
                  </Button>
                </li>
              ))}
            </ul>
          )}
          <TextField
            label="Description for screen readers"
            value={altText}
            maxLength={300}
            help="Read out with the picture in questions. Don’t name the labelled parts: that would give the answers away."
            onChange={(e) => setAltText(e.target.value)}
          />
          <TextField
            label="Note about this revision (optional)"
            value={note}
            maxLength={1000}
            onChange={(e) => setNote(e.target.value)}
          />
          <Button loading={save.isPending} disabled={!dirty && l.revision > 0} onClick={() => save.mutate()}>
            Save as revision {l.revision + 1}
          </Button>
        </Card>
      </div>

      {l.revision > 0 && (
        <Card className="flex flex-col gap-3 p-5">
          <h2 className="font-bold">Approve</h2>
          {l.approvedRevision === l.revision ? (
            <p className="flex items-center gap-2 text-[14.5px]">
              <Check aria-hidden="true" className="size-4 text-success" /> Revision {l.revision} is approved
              {l.approvedAt && ` (${dateTime.format(new Date(l.approvedAt))})`}.
            </p>
          ) : l.questionBlocker ? (
            <Alert tone="warning" title="Not ready to approve">
              <p>{l.questionBlocker}</p>
            </Alert>
          ) : (
            <div className="flex flex-wrap items-center gap-3">
              <p className="min-w-56 flex-1 text-[14.5px] text-ink-2">
                Check every letter points to the right part. Questions are made from the approved revision only.
              </p>
              <Button
                variant="secondary"
                loading={approve.isPending}
                disabled={dirty}
                title={dirty ? 'Save your changes first' : undefined}
                onClick={() => approve.mutate()}
              >
                Approve revision {l.revision}
              </Button>
            </div>
          )}
        </Card>
      )}

      {l.approvedRevision !== null && <Questions labels={l} revision={l.approvedRevision} />}

      {l.revisions.length > 0 && (
        <details className="rounded-md border border-border bg-surface p-4 text-[14.5px]">
          <summary className="cursor-pointer font-semibold">History ({l.revisions.length})</summary>
          <ul className="mt-2 flex flex-col gap-1 text-ink-2">
            {l.revisions.map((r) => (
              <li key={r.revisionNo}>
                Revision {r.revisionNo} · {r.markerCount} letters, {r.namedCount} named · {dateTime.format(new Date(r.createdAt))}
                {r.note && ` · ${r.note}`}
                {r.revisionNo === l.approvedRevision && ' · approved'}
              </li>
            ))}
          </ul>
        </details>
      )}
    </div>
  );
}

/** The approved revision's questions, the picture students see, and sending them to the question bank. */
function Questions({ labels: l, revision }: { labels: Labels; revision: number }) {
  const questions = useLabelQuestions(l.materialId, revision);
  const picture = useBlobUrl(() => fetchLabelPicture(l.materialId, revision, false), `${l.materialId}-${revision}`);
  const bankStatus = useBankStatus();
  const library = useLibrary();
  const topics = (library.data ?? [])
    .filter((s) => s.status === 'ACTIVE')
    .flatMap((s) =>
      s.modules
        .filter((m) => m.status === 'ACTIVE')
        .map((m) => ({ subject: s.title, module: m.title, topics: m.topics.filter((t) => t.status === 'ACTIVE') })),
    )
    .filter((g) => g.topics.length > 0);
  const [topicId, setTopicId] = useState('');
  const [bank, setBank] = useState<'MAIN' | 'TRIAL'>('MAIN');
  const [kinds, setKinds] = useState<LabelKind[]>(['WHICH_LETTER', 'WHAT_PART']);
  const [result, setResult] = useState<LabelSendResult>();
  const [error, setError] = useState<string>();
  const send = useMutation({
    mutationFn: () => sendLabelQuestions(l.materialId, revision, { topicId, bank, kinds }),
    onSuccess: (r) => {
      setError(undefined);
      setResult(r);
    },
    onError: (e) => setError(message(e)),
  });
  const count = (questions.data ?? []).filter((q) => kinds.includes(q.kind)).length;

  return (
    <Card className="flex flex-col gap-4 p-5">
      <div>
        <h2 className="font-bold">Questions from revision {revision}</h2>
        <p className="text-[14px] text-muted">
          Made from your labels, so their answers are certain. No AI is used. They go to the question bank as drafts; a person
          reviews them before an administrator publishes them.
        </p>
      </div>
      <div className="grid gap-5 md:grid-cols-[minmax(0,2fr)_minmax(0,3fr)]">
        <figure className="flex flex-col gap-1.5">
          {picture.url ? (
            <img src={picture.url} alt={l.altText} className="w-full rounded-md border border-border" />
          ) : (
            <Skeleton className="aspect-[4/3] w-full" />
          )}
          <figcaption className="text-[13px] text-muted">What students see: letters only.</figcaption>
        </figure>
        <div className="flex min-w-0 flex-col gap-3">
          {questions.isPending ? (
            <Skeleton className="h-24" />
          ) : questions.isError || questions.data.length === 0 ? (
            <EmptyState title="No questions">These labels can’t make questions.</EmptyState>
          ) : (
            <details className="rounded-md border border-border p-3 text-[14.5px]">
              <summary className="cursor-pointer font-semibold">{questions.data.length} questions</summary>
              <ol className="mt-2 flex flex-col gap-3">
                {questions.data.map((q) => (
                  <li key={q.id}>
                    <p className="font-semibold">{q.question}</p>
                    <p className="text-ink-2">
                      {q.options.map((o, i) => {
                        const letter = 'ABCD'[i] ?? '';
                        return (
                          <span key={letter} className={letter === q.correct ? 'font-bold text-success' : undefined}>
                            {i > 0 && ' · '}
                            {letter}. {o}
                            {letter === q.correct && ' ✓'}
                          </span>
                        );
                      })}
                    </p>
                  </li>
                ))}
              </ol>
            </details>
          )}

          {bankStatus.data && !bankStatus.data.configured ? (
            <Alert tone="info" title="Sending isn’t set up on this server">
              <p>It needs KNOWLEDGE_SERVICE_CLIENT_SECRET (see the deployment notes for Phase 9).</p>
            </Alert>
          ) : (
            <fieldset className="flex flex-col gap-3 rounded-md border border-border p-3">
              <legend className="px-1 text-sm font-semibold">Send to the question bank</legend>
              <SelectField label="Exam topic" value={topicId} onChange={(e) => setTopicId(e.target.value)}>
                <option value="">Choose a topic</option>
                {topics.map((g) => (
                  <optgroup key={`${g.subject}-${g.module}`} label={`${g.subject} › ${g.module}`}>
                    {g.topics.map((t) => (
                      <option key={t.id} value={t.id}>
                        {t.title}
                      </option>
                    ))}
                  </optgroup>
                ))}
              </SelectField>
              <SelectField label="Bank" value={bank} onChange={(e) => setBank(e.target.value as 'MAIN' | 'TRIAL')}>
                <option value="MAIN">{BANK_LABEL.MAIN}</option>
                <option value="TRIAL">{BANK_LABEL.TRIAL}</option>
              </SelectField>
              {(Object.keys(KIND_LABEL) as LabelKind[]).map((k) => (
                <CheckboxField
                  key={k}
                  label={KIND_LABEL[k]}
                  checked={kinds.includes(k)}
                  onChange={(e) => setKinds(e.target.checked ? [...kinds, k] : kinds.filter((x) => x !== k))}
                />
              ))}
              {error && <Alert tone="error" title={error} />}
              {result && (
                <Alert tone={result.stoppedBecause ? 'warning' : 'success'} title={sentText(result)}>
                  {result.stoppedBecause && <p>{result.stoppedBecause} Send again to finish; nothing is made twice.</p>}
                  {result.skipped.map((s) => (
                    <p key={`${s.letter}-${s.kind}`}>
                      {s.letter}: {s.reason}
                    </p>
                  ))}
                  {result.sent > 0 && (
                    <p>
                      They wait in <Link to="/review">Review AI questions</Link>.
                    </p>
                  )}
                </Alert>
              )}
              <Button disabled={!topicId || count === 0} loading={send.isPending} onClick={() => send.mutate()}>
                <Send aria-hidden="true" className="size-4" /> Send {count}
              </Button>
            </fieldset>
          )}
        </div>
      </div>
    </Card>
  );
}

function sentText(r: LabelSendResult) {
  const parts = [];
  if (r.sent > 0) parts.push(`${r.sent} sent to the question bank`);
  if (r.already > 0) parts.push(`${r.already} already there`);
  return parts.length === 0 ? 'Nothing was sent.' : `${parts.join(', ')}.`;
}
