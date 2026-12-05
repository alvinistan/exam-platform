import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { CheckCheck, Download, ImagePlus, Pencil, Plus } from 'lucide-react';
import {
  Alert,
  Badge,
  Button,
  Card,
  CheckboxField,
  Dialog,
  ErrorState,
  SelectField,
  Skeleton,
  TextAreaField,
  TextField,
} from '@/components/ui';
import type { BadgeTone } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import {
  EXTRACTION_STATUS,
  addQuestion,
  approveReady,
  downloadExport,
  inputOf,
  paperKeys,
  updateQuestion,
  useExtraction,
  type Detail,
  type Difficulty,
  type PaperQuestion,
  type QuestionInput,
  type Review,
} from './api';

const LETTERS = ['A', 'B', 'C', 'D', 'E'];

const REVIEW: Record<Review, { label: string; tone: BadgeTone }> = {
  PROPOSED: { label: 'To review', tone: 'warning' },
  APPROVED: { label: 'Approved', tone: 'free' },
  REJECTED: { label: 'Rejected', tone: 'neutral' },
};

const FOUND_BY = { RULES: 'Found by rules', AI: 'Read by AI', ADMIN: 'Added by an admin' } as const;

const pages = (q: PaperQuestion) => (q.pageFrom === q.pageTo ? `p. ${q.pageFrom}` : `pp. ${q.pageFrom}–${q.pageTo}`);

const message = (e: unknown) =>
  e instanceof ApiError ? (e.problem?.errors?.[0]?.message ?? e.problem?.detail ?? e.message) : 'That didn’t work. Try again.';

/** Reviewing the questions read from one past paper, then downloading them for import. */
export function PaperPage() {
  const { extractionId = '' } = useParams();
  const detail = useExtraction(extractionId);
  const queryClient = useQueryClient();
  const [editing, setEditing] = useState<PaperQuestion | 'new' | null>(null);
  const [filter, setFilter] = useState<'ALL' | Review>('ALL');
  const [notice, setNotice] = useState<string>();
  const [error, setError] = useState<string>();
  const approve = useMutation({
    mutationFn: () => approveReady(extractionId),
    onSuccess: (r) => {
      setError(undefined);
      setNotice(r.approved === 0 ? 'No questions were ready to approve.' : `${r.approved} approved.`);
      void queryClient.invalidateQueries({ queryKey: paperKeys.all });
    },
    onError: (e) => setError(message(e)),
  });
  const download = useMutation({
    mutationFn: (format: 'xlsx' | 'csv') => downloadExport(extractionId, format),
    onError: (e) => setError(message(e)),
  });

  if (detail.isPending) return <Skeleton className="h-96" />;
  if (detail.isError) return <ErrorState onRetry={() => void detail.refetch()} />;
  const { extraction: e, questions } = detail.data;
  const busy = e.status === 'QUEUED' || e.status === 'RUNNING';
  const ready = questions.filter((q) => q.question.status === 'PROPOSED' && q.problems.length === 0).length;
  const shown = questions.filter((q) => filter === 'ALL' || q.question.status === filter);

  return (
    <div className="flex flex-col gap-6">
      <div>
        <p className="text-[14px]">
          <Link to="/admin/ai/papers">Past papers</Link>
        </p>
        <h1 className="text-2xl font-extrabold tracking-tight">{e.sourceLabel}</h1>
        <p className="mt-1 flex flex-wrap items-center gap-2 text-[14px] text-muted">
          <Badge tone={EXTRACTION_STATUS[e.status].tone}>{EXTRACTION_STATUS[e.status].label}</Badge>
          <Link to={`/admin/library/${e.paperMaterialId}`}>{e.paperTitle}</Link>
          {e.markSchemeTitle && e.markSchemeMaterialId && (
            <>
              · answers from <Link to={`/admin/library/${e.markSchemeMaterialId}`}>{e.markSchemeTitle}</Link>
            </>
          )}
          · {e.method === 'AI' ? 'rules and AI' : 'rules only'}
        </p>
      </div>

      {busy && (
        <Alert tone="info" title="Reading the paper">
          <p>This page updates by itself. A paper takes a few seconds; with AI, longer.</p>
        </Alert>
      )}
      {e.status === 'FAILED' && (
        <Alert tone="error" title="Reading failed">
          {e.error && <p>{e.error}</p>}
        </Alert>
      )}
      {e.warnings.length > 0 && (
        <Alert tone="warning" title="Check these">
          <ul className="list-disc pl-5">
            {e.warnings.map((w) => (
              <li key={w}>{w}</li>
            ))}
          </ul>
        </Alert>
      )}
      {notice && <Alert tone="success" title={notice} />}
      {error && <Alert tone="error" title={error} />}

      {e.status === 'COMPLETED' && (
        <Card className="flex flex-col gap-4 p-5">
          <dl className="grid grid-cols-2 gap-3 text-center sm:grid-cols-4">
            {[
              ['Questions', e.counts.total],
              ['With an answer', e.counts.withAnswer],
              ['Need a figure', e.counts.needsFigure],
              ['Approved', e.counts.approved],
            ].map(([label, value]) => (
              <div key={label} className="rounded-md bg-surface-2 px-3 py-3">
                <dt className="text-[13px] text-muted">{label}</dt>
                <dd className="text-xl font-extrabold tabular-nums">{value}</dd>
              </div>
            ))}
          </dl>
          <div className="flex flex-wrap items-center gap-2">
            <Button variant="secondary" disabled={ready === 0} loading={approve.isPending} onClick={() => approve.mutate()}>
              <CheckCheck aria-hidden="true" className="size-4" /> Approve all ready ({ready})
            </Button>
            <Button variant="secondary" onClick={() => setEditing('new')}>
              <Plus aria-hidden="true" className="size-4" /> Add a missed question
            </Button>
            <span className="flex-1" />
            <Button disabled={e.counts.approved === 0} loading={download.isPending} onClick={() => download.mutate('xlsx')}>
              <Download aria-hidden="true" className="size-4" /> Download for import (Excel)
            </Button>
            <Button variant="ghost" disabled={e.counts.approved === 0} onClick={() => download.mutate('csv')}>
              CSV
            </Button>
          </div>
          <p className="text-[13px] text-muted">
            The file holds the approved questions only, in the question import format. Import it in{' '}
            <Link to="/admin/questions/import">Question bank → Import</Link>: the questions arrive as drafts. Questions tagged
            “needs figure” need their picture added there.
          </p>
        </Card>
      )}

      {questions.length > 0 && (
        <section aria-labelledby="questions" className="flex flex-col gap-3">
          <div className="flex flex-wrap items-end justify-between gap-3">
            <h2 id="questions" className="text-lg font-bold">
              Questions
            </h2>
            <div className="w-48">
              <SelectField label="Show" value={filter} onChange={(ev) => setFilter(ev.target.value as 'ALL' | Review)}>
                <option value="ALL">All</option>
                <option value="PROPOSED">To review</option>
                <option value="APPROVED">Approved</option>
                <option value="REJECTED">Rejected</option>
              </SelectField>
            </div>
          </div>
          <ol className="flex flex-col gap-3">
            {shown.map(({ question: q, problems }) => (
              <li key={q.id}>
                <QuestionCard q={q} problems={problems} onEdit={() => setEditing(q)} />
              </li>
            ))}
          </ol>
        </section>
      )}

      {editing && (
        <EditDialog
          key={editing === 'new' ? 'new' : `${editing.id}-${editing.version}`}
          extractionId={extractionId}
          question={editing === 'new' ? null : editing}
          nextNumber={Math.max(0, ...questions.map((q) => q.question.number)) + 1}
          onClose={() => setEditing(null)}
          onSaved={(d) => {
            queryClient.setQueryData(paperKeys.detail(extractionId), d);
            void queryClient.invalidateQueries({ queryKey: paperKeys.list() });
            setEditing(null);
          }}
        />
      )}
    </div>
  );
}

function QuestionCard({ q, problems, onEdit }: { q: PaperQuestion; problems: string[]; onEdit: () => void }) {
  const correct = q.correct?.split(',') ?? [];
  return (
    <Card className="flex flex-col gap-3 p-5" aria-label={`Question ${q.number}`}>
      <div className="flex flex-wrap items-start justify-between gap-2">
        <p className="flex flex-wrap items-center gap-2 text-[13px] text-muted">
          <span className="text-base font-extrabold text-ink tabular-nums">{q.number}.</span>
          <Badge tone={REVIEW[q.status].tone}>{REVIEW[q.status].label}</Badge>
          {pages(q)} · {FOUND_BY[q.foundBy]}
          {q.needsFigure && (
            <Badge tone="premium">
              <ImagePlus aria-hidden="true" className="mr-1 inline size-3.5" />
              Needs a figure
            </Badge>
          )}
        </p>
        <Button size="sm" variant="secondary" aria-label={`Edit question ${q.number}`} onClick={onEdit}>
          <Pencil aria-hidden="true" className="size-4" /> {q.status === 'PROPOSED' ? 'Review' : 'Edit'}
        </Button>
      </div>
      <p className="whitespace-pre-line">{q.question || <em className="text-muted">No text found</em>}</p>
      <ul className="grid gap-1 sm:grid-cols-2">
        {q.options.map((o, i) => {
          const isCorrect = correct.includes(LETTERS[i] ?? '');
          return (
            <li
              key={i}
              className={`rounded-md border px-3 py-1.5 text-[14.5px] ${isCorrect ? 'border-success bg-success-soft' : 'border-border'}`}
            >
              <span className="mr-2 font-bold">{LETTERS[i]}</span>
              {o || <em className="text-muted">picture or empty</em>}
              {isCorrect && <span className="sr-only"> (correct)</span>}
            </li>
          );
        })}
      </ul>
      <p className="text-[13.5px] text-ink-2">
        Answer: <strong>{q.correct ?? 'not known'}</strong>
        {q.answerSource && <span className="text-muted"> ({q.answerSource === 'MARK_SCHEME' ? 'mark scheme' : 'admin'})</span>} ·
        Topic: <strong>{q.topic ?? 'not chosen'}</strong>
        {q.suggestedNodeName && q.topic && <span className="text-muted"> (suggested from the textbooks)</span>}
      </p>
      {(q.warnings.length > 0 || (q.status === 'PROPOSED' && problems.length > 0)) && (
        <ul className="list-disc pl-5 text-[13px] text-warning-ink">
          {q.warnings.map((w) => (
            <li key={w}>{w}</li>
          ))}
          {q.status === 'PROPOSED' && problems.map((p) => <li key={p}>{p}</li>)}
        </ul>
      )}
    </Card>
  );
}

function EditDialog({
  extractionId,
  question,
  nextNumber,
  onClose,
  onSaved,
}: {
  extractionId: string;
  question: PaperQuestion | null;
  nextNumber: number;
  onClose: () => void;
  onSaved: (d: Detail) => void;
}) {
  const start: QuestionInput = question
    ? inputOf(question)
    : {
        question: '',
        options: ['', '', '', ''],
        type: 'SINGLE',
        correct: null,
        needsFigure: false,
        topic: null,
        difficulty: 'MEDIUM',
        seconds: 90,
        status: 'PROPOSED',
      };
  const [f, setF] = useState<QuestionInput>({ ...start, options: [...start.options, '', '', '', '', ''].slice(0, 5) });
  const [number, setNumber] = useState(String(nextNumber));
  const [page, setPage] = useState('1');
  const [error, setError] = useState<string>();
  const [blockers, setBlockers] = useState<string[]>([]);
  const set = (change: Partial<QuestionInput>) => setF((x) => ({ ...x, ...change }));
  const correct = f.correct?.split(',') ?? [];
  const toggle = (letter: string, on: boolean) => {
    const next = f.type === 'SINGLE' ? (on ? [letter] : []) : on ? [...correct, letter] : correct.filter((l) => l !== letter);
    set({ correct: next.length ? next.sort().join(',') : null });
  };
  const save = useMutation({
    mutationFn: (status: Review) => {
      const options = f.options.slice(0, f.options.findLastIndex((o) => o.trim() !== '') + 1);
      const input = { ...f, options, status };
      return question
        ? updateQuestion(question, input)
        : addQuestion(extractionId, Number(number), Math.max(1, Number(page) || 1), input);
    },
    onSuccess: onSaved,
    onError: (e) => {
      const b = e instanceof ApiError ? (e.problem?.['blockers'] as string[] | undefined) : undefined;
      setBlockers(b ?? []);
      setError(b ? 'Fix these before approving:' : message(e));
    },
  });
  return (
    <Dialog
      open
      onClose={onClose}
      title={question ? `Question ${question.number}` : 'Add a missed question'}
      description={question ? `${pages(question)} of the paper. ${FOUND_BY[question.foundBy]}.` : undefined}
      footer={
        <>
          {question && question.status !== 'REJECTED' && (
            <Button variant="ghost" onClick={() => save.mutate('REJECTED')}>
              Reject
            </Button>
          )}
          <Button variant="secondary" loading={save.isPending} onClick={() => save.mutate(question?.status ?? 'PROPOSED')}>
            Save
          </Button>
          <Button loading={save.isPending} onClick={() => save.mutate('APPROVED')}>
            Save and approve
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-4">
        {error && (
          <Alert tone="error" title={error}>
            {blockers.length > 0 && (
              <ul className="list-disc pl-5">
                {blockers.map((b) => (
                  <li key={b}>{b}</li>
                ))}
              </ul>
            )}
          </Alert>
        )}
        {!question && (
          <div className="grid grid-cols-2 gap-4">
            <TextField label="Number" inputMode="numeric" value={number} onChange={(e) => setNumber(e.target.value)} />
            <TextField label="Page" inputMode="numeric" value={page} onChange={(e) => setPage(e.target.value)} />
          </div>
        )}
        <TextAreaField
          label="Question"
          rows={4}
          value={f.question}
          onChange={(e) => set({ question: e.target.value })}
          maxLength={5000}
        />
        <SelectField
          label="Type"
          value={f.type}
          onChange={(e) => set({ type: e.target.value as 'SINGLE' | 'MULTI', correct: null })}
        >
          <option value="SINGLE">One correct answer</option>
          <option value="MULTI">Two or more correct answers</option>
        </SelectField>
        <fieldset className="flex flex-col gap-2">
          <legend className="pb-1 text-sm font-semibold text-ink">Options (tick the correct one)</legend>
          {f.options.map((o, i) => (
            <div key={i} className="flex items-center gap-2">
              <input
                type={f.type === 'SINGLE' ? 'radio' : 'checkbox'}
                name="correct"
                aria-label={`Option ${LETTERS[i]} is correct`}
                checked={correct.includes(LETTERS[i] ?? '')}
                onChange={(e) => toggle(LETTERS[i] ?? 'A', e.target.checked)}
              />
              <div className="flex-1">
                <TextField
                  label={`Option ${LETTERS[i]}${i === 4 ? ' (optional)' : ''}`}
                  hideLabel
                  placeholder={`Option ${LETTERS[i]}${i === 4 ? ' (optional)' : ''}`}
                  value={o}
                  onChange={(e) => set({ options: f.options.map((x, j) => (j === i ? e.target.value : x)) })}
                  maxLength={2000}
                />
              </div>
            </div>
          ))}
        </fieldset>
        <TextField
          label="Topic"
          help={
            question?.suggestedNodeName
              ? `Suggested from the textbooks: ${question.suggestedNodeName}. It must match a topic of the exam exactly.`
              : 'It must match a topic of the exam exactly.'
          }
          value={f.topic ?? ''}
          onChange={(e) => set({ topic: e.target.value || null })}
          maxLength={200}
        />
        <div className="grid grid-cols-2 gap-4">
          <SelectField
            label="Difficulty"
            value={f.difficulty}
            onChange={(e) => set({ difficulty: e.target.value as Difficulty })}
          >
            <option value="SIMPLE">Simple</option>
            <option value="MEDIUM">Medium</option>
            <option value="HARD">Hard</option>
          </SelectField>
          <TextField
            label="Seconds to answer"
            inputMode="numeric"
            value={String(f.seconds)}
            onChange={(e) => set({ seconds: Number(e.target.value) || 0 })}
          />
        </div>
        <CheckboxField
          label="Needs a figure"
          help="Tagged “needs figure” in the file; add the picture after importing."
          checked={f.needsFigure}
          onChange={(e) => set({ needsFigure: e.target.checked })}
        />
      </div>
    </Dialog>
  );
}
