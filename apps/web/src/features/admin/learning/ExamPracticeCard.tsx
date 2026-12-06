import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Dumbbell } from 'lucide-react';
import { Alert, Badge, Button, Card, CheckboxField, Dialog, SelectField, Skeleton } from '@/components/ui';
import { apiFetch } from '@/lib/api/client';
import { ApiError } from '@/lib/api/problem';
import { useAdminExam, useAdminExams, useLibrary } from '@/features/admin/catalog/api';

/** contracts/openapi/content-service.yaml → NodeExamLinks. */
interface NodeLinks {
  nodeId: string;
  categoryId: string;
  exams: {
    examId: string;
    title: string;
    slug: string;
    status: 'DRAFT' | 'PUBLISHED' | 'ARCHIVED';
    modes: string[];
    topics: { topicId: string; title: string }[];
  }[];
}

const linksKey = (nodeId: string) => ['admin', 'learning', 'exam-topics', nodeId] as const;
const message = (e: unknown) => (e instanceof ApiError ? e.message : 'Please try again.');

/**
 * Exam Practice (Learning Phase 10, decision D3): the exam topics a subtopic links to. Students get a "practise these
 * topics" link on the page, for published exams of this category.
 */
export function ExamPracticeCard({ categoryId, nodeId }: { categoryId: string; nodeId: string }) {
  const queryClient = useQueryClient();
  const links = useQuery({
    queryKey: linksKey(nodeId),
    queryFn: ({ signal }) => apiFetch<NodeLinks>(`/admin/lessons/nodes/${nodeId}/exam-topics`, { signal }),
  });
  const [editing, setEditing] = useState<{ examId: string; topicIds: string[] } | null>(null);
  const save = useMutation({
    mutationFn: (v: { examId: string; topicIds: string[] }) =>
      apiFetch<NodeLinks>(`/admin/lessons/nodes/${nodeId}/exam-topics`, { method: 'PUT', json: v }),
    onSuccess: (data) => {
      queryClient.setQueryData(linksKey(nodeId), data);
      setEditing(null);
    },
  });

  return (
    <Card className="flex flex-col gap-3 p-5" aria-labelledby="exam-practice-title">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 id="exam-practice-title" className="flex items-center gap-2 text-lg font-bold">
          <Dumbbell aria-hidden="true" className="size-5 text-primary" /> Exam practice
        </h2>
        <Button size="sm" variant="secondary" onClick={() => setEditing({ examId: '', topicIds: [] })}>
          Link exam topics
        </Button>
      </div>
      <p className="text-sm text-muted">
        Students see a “Practise these topics” link to each published exam linked here, with these topics chosen.
      </p>
      {links.isPending ? (
        <Skeleton className="h-12" />
      ) : links.isError ? (
        <Alert tone="error" title="The exam links didn’t load">
          <p>{message(links.error)}</p>
        </Alert>
      ) : links.data.exams.length === 0 ? (
        <p className="text-sm">No exam topics linked yet.</p>
      ) : (
        <ul className="flex flex-col divide-y divide-border">
          {links.data.exams.map((e) => (
            <li key={e.examId} className="flex flex-wrap items-center justify-between gap-2 py-2.5">
              <span>
                <span className="font-semibold">{e.title}</span>{' '}
                {e.status !== 'PUBLISHED' && (
                  <Badge tone="warning">{e.status === 'DRAFT' ? 'Draft' : 'Archived'}: not shown</Badge>
                )}
                <span className="block text-sm text-muted">{e.topics.map((t) => t.title).join(' · ')}</span>
              </span>
              <span className="flex gap-1">
                <Button
                  size="sm"
                  variant="ghost"
                  aria-label={`Change topics of ${e.title}`}
                  onClick={() => setEditing({ examId: e.examId, topicIds: e.topics.map((t) => t.topicId) })}
                >
                  Change
                </Button>
                <Button
                  size="sm"
                  variant="ghost"
                  aria-label={`Unlink ${e.title}`}
                  loading={save.isPending && save.variables?.examId === e.examId && save.variables.topicIds.length === 0}
                  onClick={() => save.mutate({ examId: e.examId, topicIds: [] })}
                >
                  Unlink
                </Button>
              </span>
            </li>
          ))}
        </ul>
      )}
      {save.isError && !editing && (
        <Alert tone="error" title="That didn’t work">
          <p>{message(save.error)}</p>
        </Alert>
      )}
      {editing && (
        <LinkDialog
          categoryId={categoryId}
          initial={editing}
          pending={save.isPending}
          error={save.error}
          onCancel={() => {
            save.reset();
            setEditing(null);
          }}
          onSave={(v) => save.mutate(v)}
        />
      )}
    </Card>
  );
}

function LinkDialog({
  categoryId,
  initial,
  pending,
  error,
  onCancel,
  onSave,
}: {
  categoryId: string;
  initial: { examId: string; topicIds: string[] };
  pending: boolean;
  error: unknown;
  onCancel: () => void;
  onSave: (v: { examId: string; topicIds: string[] }) => void;
}) {
  const [examId, setExamId] = useState(initial.examId);
  const [chosen, setChosen] = useState<string[]>(initial.topicIds);
  const exams = useAdminExams({ q: '', status: '', categoryId, page: 0 });
  const exam = useAdminExam(examId || undefined);
  const library = useLibrary();
  const topics = (library.data ?? [])
    .filter((s) => exam.data?.subjectIds.includes(s.id) && s.status !== 'ARCHIVED')
    .flatMap((s) =>
      s.modules
        .filter((m) => m.status !== 'ARCHIVED')
        .flatMap((m) => m.topics.filter((t) => t.status !== 'ARCHIVED').map((t) => ({ ...t, subject: s.title }))),
    );
  const toggle = (id: string) => setChosen((c) => (c.includes(id) ? c.filter((x) => x !== id) : [...c, id]));

  return (
    <Dialog
      open
      onClose={onCancel}
      title={initial.examId ? 'Change linked topics' : 'Link exam topics'}
      description="Only exams of this category can be linked. Choose the topics this page prepares students for."
      footer={
        <>
          <Button variant="secondary" onClick={onCancel}>
            Cancel
          </Button>
          <Button
            loading={pending}
            disabled={!examId || chosen.length === 0}
            onClick={() => onSave({ examId, topicIds: chosen })}
          >
            Save
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-4">
        <SelectField
          label="Exam"
          value={examId}
          disabled={!!initial.examId}
          onChange={(e) => {
            setExamId(e.target.value);
            setChosen([]);
          }}
        >
          <option value="">Choose an exam</option>
          {(exams.data?.items ?? []).map((x) => (
            <option key={x.id} value={x.id}>
              {x.title}
              {x.status !== 'PUBLISHED' ? ` (${x.status.toLowerCase()})` : ''}
            </option>
          ))}
        </SelectField>
        {examId &&
          (exam.isPending || library.isPending ? (
            <Skeleton className="h-24" />
          ) : topics.length === 0 ? (
            <p className="text-sm text-muted">This exam has no topics yet.</p>
          ) : (
            <fieldset className="flex max-h-72 flex-col gap-2 overflow-y-auto">
              <legend className="mb-1 text-sm font-semibold">Topics</legend>
              {topics.map((t) => (
                <CheckboxField
                  key={t.id}
                  label={t.title}
                  help={t.subject}
                  checked={chosen.includes(t.id)}
                  onChange={() => toggle(t.id)}
                />
              ))}
            </fieldset>
          ))}
        {error !== null && error !== undefined && (
          <Alert tone="error" title="It wasn’t saved">
            <p>{message(error)}</p>
          </Alert>
        )}
      </div>
    </Dialog>
  );
}
