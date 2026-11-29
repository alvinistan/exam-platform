import { useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { FileSearch } from 'lucide-react';
import { Alert, Badge, Button, Card, Dialog, EmptyState, ErrorState, SelectField, Skeleton, TextField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { useTasks } from '@/features/admin/ai/api';
import { curriculumName, useCurricula, useMaterials } from '@/features/admin/library/api';
import { EXTRACTION_STATUS, paperKeys, startExtraction, useExtractions, type Method } from './api';

const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

/**
 * Past papers (AI extension Phase 6): read the questions of a past paper and its mark scheme, review them, and
 * download them as a question import file.
 */
export function PapersPage() {
  const list = useExtractions();
  const [starting, setStarting] = useState(false);
  return (
    <div className="flex flex-col gap-6">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <h1 className="text-2xl font-extrabold tracking-tight">Past papers</h1>
          <p className="max-w-2xl text-muted">
            Read the multiple-choice questions of a past paper, with the answers from its mark scheme. You check each one, then
            download a file to import in the <Link to="/admin/questions/import">question bank</Link>. Nothing goes into the
            question bank until you import it.
          </p>
        </div>
        <Button onClick={() => setStarting(true)}>
          <FileSearch aria-hidden="true" className="size-4" /> Read a past paper
        </Button>
      </div>

      {list.isPending ? (
        <Skeleton className="h-40" />
      ) : list.isError ? (
        <ErrorState onRetry={() => void list.refetch()} />
      ) : list.data.length === 0 ? (
        <EmptyState title="No papers read yet">
          Upload the paper (type Past paper) and its mark scheme in the material library, then read it here.
        </EmptyState>
      ) : (
        <Card className="overflow-x-auto p-0">
          <table className="w-full text-left text-[14.5px]">
            <caption className="sr-only">Papers read</caption>
            <thead>
              <tr className="border-b border-border text-[12.5px] font-bold tracking-wider text-muted uppercase">
                <th scope="col" className="px-5 py-3">
                  Paper
                </th>
                <th scope="col" className="px-5 py-3">
                  Status
                </th>
                <th scope="col" className="px-5 py-3 text-right">
                  Questions
                </th>
                <th scope="col" className="px-5 py-3 text-right">
                  Approved
                </th>
                <th scope="col" className="px-5 py-3">
                  Started
                </th>
              </tr>
            </thead>
            <tbody>
              {list.data.map((e) => (
                <tr key={e.id} className="border-b border-border last:border-0">
                  <td className="px-5 py-3">
                    <Link to={`/admin/ai/papers/${e.id}`} className="font-semibold">
                      {e.sourceLabel}
                    </Link>
                    <span className="block text-[13px] text-muted">
                      {e.markSchemeTitle ? `With ${e.markSchemeTitle}` : 'No mark scheme'}
                      {e.method === 'AI' ? ' · rules and AI' : ' · rules only'}
                    </span>
                  </td>
                  <td className="px-5 py-3">
                    <Badge tone={EXTRACTION_STATUS[e.status].tone}>{EXTRACTION_STATUS[e.status].label}</Badge>
                  </td>
                  <td className="px-5 py-3 text-right tabular-nums">{e.counts.total}</td>
                  <td className="px-5 py-3 text-right tabular-nums">{e.counts.approved}</td>
                  <td className="px-5 py-3 whitespace-nowrap">{dateTime.format(new Date(e.createdAt))}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </Card>
      )}
      {starting && <StartDialog onClose={() => setStarting(false)} />}
    </div>
  );
}

function StartDialog({ onClose }: { onClose: () => void }) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const curricula = useCurricula();
  const [curriculumId, setCurriculumId] = useState('');
  const papers = useMaterials({ curriculumId: curriculumId || undefined, status: 'ACTIVE', page: 0, size: 100 });
  const tasks = useTasks();
  const [paperId, setPaperId] = useState('');
  const [schemeId, setSchemeId] = useState('');
  const [method, setMethod] = useState<Method>('RULES');
  const [subject, setSubject] = useState('');
  const [module, setModule] = useState('');
  const [label, setLabel] = useState('');
  const [error, setError] = useState<string>();
  const all = papers.data?.items ?? [];
  const paperChoices = all.filter((m) => m.type === 'PAST_PAPER' || m.type === 'MODEL_PAPER');
  const paper = paperChoices.find((m) => m.id === paperId);
  const schemeChoices = all.filter((m) => m.type === 'MARK_SCHEME' && (!paper || m.curriculumId === paper.curriculumId));
  const reader = tasks.data?.find((t) => t.task === 'EXTRACTION')?.model;
  const curriculum = curricula.data?.find((c) => c.id === (paper?.curriculumId ?? curriculumId));
  const start = useMutation({
    mutationFn: () =>
      startExtraction({
        paperMaterialId: paperId,
        markSchemeMaterialId: schemeId || null,
        method,
        subject: subject.trim() || null,
        module: module.trim() || null,
        sourceLabel: label.trim() || null,
      }),
    onSuccess: (d) => {
      void queryClient.invalidateQueries({ queryKey: paperKeys.all });
      void navigate(`/admin/ai/papers/${d.extraction.id}`);
    },
    onError: (e) => setError(e instanceof ApiError ? (e.problem?.errors?.[0]?.message ?? e.message) : 'That didn’t work.'),
  });
  return (
    <Dialog
      open
      onClose={onClose}
      title="Read a past paper"
      description="The paper and mark scheme must be in the material library, and read (their status shows Read)."
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" form="start-paper" loading={start.isPending} disabled={!paperId}>
            Read the paper
          </Button>
        </>
      }
    >
      <form
        id="start-paper"
        className="flex flex-col gap-4"
        noValidate
        onSubmit={(e) => {
          e.preventDefault();
          start.mutate();
        }}
      >
        {error && <Alert tone="error" title={error} />}
        <SelectField
          label="Curriculum"
          value={curriculumId}
          onChange={(e) => {
            setCurriculumId(e.target.value);
            setPaperId('');
            setSchemeId('');
          }}
        >
          <option value="">All curricula</option>
          {curricula.data?.map((c) => (
            <option key={c.id} value={c.id}>
              {curriculumName(c)}
            </option>
          ))}
        </SelectField>
        <SelectField
          label="Paper"
          value={paperId}
          onChange={(e) => {
            setPaperId(e.target.value);
            setSchemeId('');
          }}
        >
          <option value="">Choose a paper</option>
          {paperChoices.map((m) => (
            <option key={m.id} value={m.id}>
              {m.title}
              {m.current.processingStatus !== 'COMPLETED' ? ' (not read yet)' : ''}
            </option>
          ))}
        </SelectField>
        {paperChoices.length === 0 && !papers.isPending && (
          <p className="-mt-2 text-[13px] text-muted">
            No past papers here. Upload one in the <Link to="/admin/library">material library</Link> with type Past paper.
          </p>
        )}
        <SelectField label="Mark scheme" value={schemeId} onChange={(e) => setSchemeId(e.target.value)}>
          <option value="">No mark scheme (enter answers by hand)</option>
          {schemeChoices.map((m) => (
            <option key={m.id} value={m.id}>
              {m.title}
            </option>
          ))}
        </SelectField>
        <fieldset className="flex flex-col gap-2">
          <legend className="pb-1 text-sm font-semibold text-ink">How to read it</legend>
          <label className="flex items-start gap-2 text-[14.5px]">
            <input type="radio" name="method" className="mt-1" checked={method === 'RULES'} onChange={() => setMethod('RULES')} />
            <span>
              <strong>Rules only</strong> (free). Finds numbered questions with options A–D or (1)–(4).
            </span>
          </label>
          <label className="flex items-start gap-2 text-[14.5px]">
            <input
              type="radio"
              name="method"
              className="mt-1"
              checked={method === 'AI'}
              disabled={!reader}
              onChange={() => setMethod('AI')}
            />
            <span>
              <strong>Rules, then AI</strong> for pages the rules couldn’t read.{' '}
              {reader ? (
                <>Uses {reader.displayName}; checked against the paper; never decides answers.</>
              ) : (
                <>
                  Choose a model for reading past papers in <Link to="/admin/ai">AI settings</Link> first.
                </>
              )}
            </span>
          </label>
        </fieldset>
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField
            label="Subject in the import file"
            help={`Default: ${curriculum?.subject ?? 'the curriculum’s subject'}`}
            value={subject}
            onChange={(e) => setSubject(e.target.value)}
            maxLength={200}
          />
          <TextField
            label="Module"
            help="Default: Topics"
            value={module}
            onChange={(e) => setModule(e.target.value)}
            maxLength={200}
          />
        </div>
        <TextField
          label="Source name"
          help={`Shown in each explanation and tag. Default: ${paper?.title ?? 'the paper’s title'}`}
          value={label}
          onChange={(e) => setLabel(e.target.value)}
          maxLength={200}
        />
      </form>
    </Dialog>
  );
}
