import { useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Calculator, PenLine } from 'lucide-react';
import {
  Alert,
  Badge,
  Button,
  Card,
  Dialog,
  EmptyState,
  ErrorState,
  SelectField,
  Skeleton,
  TextAreaField,
  TextField,
} from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { kindLabel, useGraph } from '@/features/admin/ai/api';
import { curriculumName, useCurricula } from '@/features/admin/library/api';
import {
  STATUS,
  money,
  pages,
  previewRequest,
  startRequest,
  useRequests,
  writingKeys,
  type Difficulty,
  type Mode,
  type Preview,
  type RequestInput,
  type Target,
} from './api';

const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

const message = (e: unknown) =>
  e instanceof ApiError ? (e.problem?.errors?.[0]?.message ?? e.problem?.detail ?? e.message) : 'That didn’t work. Try again.';

/**
 * AI question writing (AI extension Phase 7): questions written by AI from approved material only. They wait in the
 * Temporary AI Bank; nothing reaches students until they are checked and reviewed.
 */
export function WritingPage() {
  const list = useRequests();
  const [open, setOpen] = useState(false);
  return (
    <div className="flex flex-col gap-6">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <h1 className="text-2xl font-extrabold tracking-tight">AI question writing</h1>
          <p className="max-w-2xl text-muted">
            AI writes questions for one topic, using only approved material linked to it on the{' '}
            <Link to="/admin/ai/map">knowledge map</Link>. The questions wait here as drafts; students never see them. Independent
            checking and review come next.
          </p>
        </div>
        <Button onClick={() => setOpen(true)}>
          <PenLine aria-hidden="true" className="size-4" /> Write questions
        </Button>
      </div>
      {list.isPending ? (
        <Skeleton className="h-40" />
      ) : list.isError ? (
        <ErrorState onRetry={() => void list.refetch()} />
      ) : list.data.length === 0 ? (
        <EmptyState title="No questions written yet">
          Choose a model for writing questions in AI settings, then click Write questions.
        </EmptyState>
      ) : (
        <Card className="overflow-x-auto p-0">
          <table className="w-full text-left text-[14.5px]">
            <caption className="sr-only">Writing requests</caption>
            <thead>
              <tr className="border-b border-border text-[12.5px] font-bold tracking-wider text-muted uppercase">
                <th scope="col" className="px-5 py-3">
                  Topic
                </th>
                <th scope="col" className="px-5 py-3">
                  Status
                </th>
                <th scope="col" className="px-5 py-3 text-right">
                  Written
                </th>
                <th scope="col" className="px-5 py-3">
                  Started
                </th>
              </tr>
            </thead>
            <tbody>
              {list.data.map((r) => (
                <tr key={r.id} className="border-b border-border last:border-0">
                  <td className="px-5 py-3">
                    <Link to={`/admin/ai/writing/${r.id}`} className="font-semibold">
                      {r.topic}
                    </Link>
                    <span className="block text-[13px] text-muted">
                      {r.mode === 'VARIATION' ? 'Variations of a question' : r.mode === 'FIGURES' ? 'Picture questions from figures' : 'New questions'} · {r.difficulty.toLowerCase()}
                    </span>
                  </td>
                  <td className="px-5 py-3">
                    <Badge tone={STATUS[r.status].tone}>{STATUS[r.status].label}</Badge>
                  </td>
                  <td className="px-5 py-3 text-right tabular-nums">
                    {r.made} of {r.count}
                  </td>
                  <td className="px-5 py-3 whitespace-nowrap">{dateTime.format(new Date(r.createdAt))}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </Card>
      )}
      {open && <NewRequestDialog onClose={() => setOpen(false)} />}
    </div>
  );
}

/** Filled in by Topic needs (Phase 11): the exam topic the questions are for, and what to write. */
export interface RequestPreset {
  target: Target;
  difficulty: Difficulty;
  count: number;
  instructions: string;
}

const norm = (s: string) => s.toLowerCase().replace(/[^a-z0-9]+/g, ' ').trim();

/**
 * Starts a writing request. Opened from an exam category, it offers only that category's curricula. With a preset
 * (from Topic needs), the knowledge-map topic with the same name is chosen, and the request remembers the exam topic.
 */
export function NewRequestDialog({
  onClose,
  categoryId,
  preset,
}: {
  onClose: () => void;
  categoryId?: string | undefined;
  preset?: RequestPreset | undefined;
}) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const curricula = useCurricula(false, categoryId);
  const [curriculumId, setCurriculumId] = useState('');
  const chosenCurriculum = curriculumId || curricula.data?.[0]?.id || '';
  const graph = useGraph(chosenCurriculum);
  const [nodeId, setNodeId] = useState('');
  const [mode, setMode] = useState<Mode>('NEW');
  const [count, setCount] = useState(String(preset?.count ?? 10));
  const [difficulty, setDifficulty] = useState<Difficulty>(preset?.difficulty ?? 'MIXED');
  const [instructions, setInstructions] = useState(preset?.instructions ?? '');
  const [seedQuestion, setSeedQuestion] = useState('');
  const [seedOptions, setSeedOptions] = useState(['', '', '', '']);
  const [seedCorrect, setSeedCorrect] = useState('A');
  const [preview, setPreview] = useState<Preview>();
  const [error, setError] = useState<string>();
  const topics = (graph.data?.nodes ?? [])
    .filter((n) => n.status === 'APPROVED')
    .sort((a, b) => a.name.localeCompare(b.name, undefined, { numeric: true }));
  const wanted = preset ? norm(preset.target.topicTitle) : '';
  const matched = wanted
    ? (topics.find((t) => norm(t.name) === wanted) ?? topics.find((t) => norm(t.name).includes(wanted)))?.id
    : undefined;
  const chosenNode = nodeId || matched || '';

  const input = (): RequestInput => ({
    nodeId: chosenNode,
    mode,
    seed:
      mode === 'VARIATION'
        ? { question: seedQuestion, options: seedOptions.filter((o) => o.trim()), correct: seedCorrect }
        : null,
    count: Number(count) || 0,
    difficulty,
    subject: null,
    module: null,
    topic: null,
    instructions: instructions.trim() || null,
    ...(preset ? { target: preset.target } : {}),
  });
  const changed = () => setPreview(undefined);
  const check = useMutation({
    mutationFn: () => previewRequest(input()),
    onSuccess: (p) => {
      setError(undefined);
      setPreview(p);
    },
    onError: (e) => setError(message(e)),
  });
  const start = useMutation({
    mutationFn: () => startRequest(input()),
    onSuccess: (d) => {
      void queryClient.invalidateQueries({ queryKey: writingKeys.all });
      void navigate(`/admin/ai/writing/${d.request.id}`);
    },
    onError: (e) => setError(message(e)),
  });
  const n = Number(count);
  const countError = !Number.isInteger(n) || n < 1 || n > 50 ? 'From 1 to 50.' : undefined;

  return (
    <Dialog
      open
      onClose={onClose}
      title="Write questions"
      description="Check the cost first. Nothing is written or charged until you start."
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button variant="secondary" disabled={!chosenNode || !!countError} loading={check.isPending} onClick={() => check.mutate()}>
            <Calculator aria-hidden="true" className="size-4" /> Check the cost
          </Button>
          <Button disabled={!preview || !!preview.blockedReason} loading={start.isPending} onClick={() => start.mutate()}>
            Start writing
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-4">
        {error && <Alert tone="error" title={error} />}
        {preset && (
          <Alert tone="info" title={`For ${preset.target.examTitle} › ${preset.target.topicTitle}`}>
            <p>
              {matched
                ? 'The knowledge-map topic with the same name is chosen. Change it if it isn’t the right one.'
                : 'No knowledge-map topic has that name in this curriculum. Choose the one that matches.'}{' '}
              The questions will be suggested for this exam topic when you send them to the question bank.
            </p>
          </Alert>
        )}
        <SelectField
          label="Curriculum"
          value={chosenCurriculum}
          onChange={(e) => {
            setCurriculumId(e.target.value);
            setNodeId('');
            changed();
          }}
        >
          {curricula.data?.map((c) => (
            <option key={c.id} value={c.id}>
              {curriculumName(c)}
            </option>
          ))}
        </SelectField>
        <SelectField
          label="Topic"
          value={chosenNode}
          onChange={(e) => {
            setNodeId(e.target.value);
            changed();
          }}
        >
          <option value="">Choose from the knowledge map</option>
          {topics.map((t) => (
            <option key={t.id} value={t.id}>
              {t.name} ({kindLabel(t.kind)}, {t.sourceCount} sources)
            </option>
          ))}
        </SelectField>
        <fieldset className="flex flex-col gap-2">
          <legend className="pb-1 text-sm font-semibold text-ink">What to write</legend>
          <label className="flex items-center gap-2 text-[14.5px]">
            <input
              type="radio"
              name="mode"
              checked={mode === 'NEW'}
              onChange={() => {
                setMode('NEW');
                changed();
              }}
            />
            New questions about the topic
          </label>
          <label className="flex items-center gap-2 text-[14.5px]">
            <input
              type="radio"
              name="mode"
              checked={mode === 'VARIATION'}
              onChange={() => {
                setMode('VARIATION');
                changed();
              }}
            />
            Variations of one question (same idea, different numbers or wording)
          </label>
        </fieldset>
        {mode === 'VARIATION' && (
          <fieldset className="flex flex-col gap-2 rounded-md border border-border p-3">
            <legend className="px-1 text-sm font-semibold text-ink">The question</legend>
            <TextAreaField
              label="Question"
              rows={3}
              value={seedQuestion}
              onChange={(e) => {
                setSeedQuestion(e.target.value);
                changed();
              }}
            />
            {seedOptions.map((o, i) => (
              <TextField
                key={i}
                label={`Option ${'ABCD'[i]}`}
                value={o}
                onChange={(e) => {
                  setSeedOptions(seedOptions.map((x, j) => (j === i ? e.target.value : x)));
                  changed();
                }}
              />
            ))}
            <SelectField
              label="Correct answer"
              value={seedCorrect}
              onChange={(e) => {
                setSeedCorrect(e.target.value);
                changed();
              }}
            >
              {['A', 'B', 'C', 'D'].map((l) => (
                <option key={l}>{l}</option>
              ))}
            </SelectField>
          </fieldset>
        )}
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField
            label="How many"
            inputMode="numeric"
            value={count}
            error={countError}
            onChange={(e) => {
              setCount(e.target.value);
              changed();
            }}
          />
          <SelectField
            label="Difficulty"
            value={difficulty}
            onChange={(e) => {
              setDifficulty(e.target.value as Difficulty);
              changed();
            }}
          >
            <option value="MIXED">Mixed</option>
            <option value="SIMPLE">Simple</option>
            <option value="MEDIUM">Medium</option>
            <option value="HARD">Hard</option>
          </SelectField>
        </div>
        <TextAreaField
          label="Note for the writer (optional)"
          help="For example: use Sri Lankan place names. The safety rules always apply."
          rows={2}
          maxLength={1000}
          value={instructions}
          onChange={(e) => {
            setInstructions(e.target.value);
            changed();
          }}
        />
        {preview && <PreviewCard preview={preview} />}
      </div>
    </Dialog>
  );
}

function PreviewCard({ preview: p }: { preview: Preview }) {
  return (
    <section aria-label="Cost check" className="flex flex-col gap-2 rounded-md bg-surface-2 p-4 text-[14px]">
      {p.blockedReason && <Alert tone="warning" title={p.blockedReason} />}
      <p>
        <strong>Model:</strong> {p.model ?? 'none chosen'}
        {p.free ? ' (free)' : ''}
      </p>
      <p>
        <strong>About {money(p.costUsd)}</strong> for {p.calls} AI {p.calls === 1 ? 'call' : 'calls'} (
        {p.tokensIn.toLocaleString()} tokens in, up to {p.tokensOut.toLocaleString()} out).
        {!p.free &&
          ` Left this month: ${money(p.monthLeftUsd)}; today: ${money(p.dayLeftUsd)}; per job: ${money(p.jobLimitUsd)}.`}
      </p>
      <div>
        <strong>Evidence ({p.evidence.length} pieces):</strong>
        <ul className="list-disc pl-5">
          {p.evidence.slice(0, 8).map((e, i) => (
            <li key={i}>
              {e.title}, {pages(e)}
            </li>
          ))}
        </ul>
      </div>
    </section>
  );
}
