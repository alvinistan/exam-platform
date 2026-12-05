import { useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { PenLine } from 'lucide-react';
import { Alert, Badge, Button, Card, EmptyState, ErrorState, SelectField, Skeleton } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { useAdminExams } from '@/features/admin/catalog/api';
import { NewRequestDialog, type RequestPreset } from '@/features/admin/writing/WritingPage';
import { useRequestsForExam, type TargetReason, type WritingRequest } from '@/features/admin/writing/api';
import { DIFFICULTY_LABEL, NEED_LABEL, useTopicNeeds, type Need, type TopicNeed, type TopicNeedsReport } from './api';

const NEED_TONE = { NO_QUESTIONS: 'danger', WEAK_TOPIC: 'warning', LOW_SUPPLY: 'primary' } as const;

const plural = (n: number, one: string, many = `${one}s`) => `${n} ${n === 1 ? one : many}`;

/**
 * Topic needs (AI extension Phase 11): which topics of an exam need more questions, from students' levels and the
 * question supply, by fixed rules. "Write questions" opens AI writing filled in for that topic.
 */
export function TopicNeedsPage() {
  const [params, setParams] = useSearchParams();
  const examId = params.get('exam') ?? '';
  const exams = useAdminExams({ q: '', status: 'PUBLISHED', categoryId: '', page: 0 });
  const exam = exams.data?.items.find((e) => e.id === examId);
  const report = useTopicNeeds(examId);
  const requests = useRequestsForExam(examId);
  const [writing, setWriting] = useState<RequestPreset>();

  return (
    <div className="flex flex-col gap-6">
      <div>
        <h1 className="text-2xl font-extrabold tracking-tight">Topic needs</h1>
        <p className="mt-1 max-w-3xl text-[15px] text-muted">
          Where students struggle, and where there are too few questions for their levels. Counts across students only. Write
          questions for a topic with AI, then check, review and publish them as usual.
        </p>
      </div>

      <div className="max-w-md">
        <SelectField label="Exam" value={examId} onChange={(e) => setParams(e.target.value ? { exam: e.target.value } : {})}>
          <option value="">Choose a published exam</option>
          {exams.data?.items.map((e) => (
            <option key={e.id} value={e.id}>
              {e.title}
            </option>
          ))}
        </SelectField>
      </div>

      {!examId ? (
        <EmptyState title="Choose an exam">
          <p>Its topics are listed with how students are doing and how many questions each level has.</p>
        </EmptyState>
      ) : report.isPending ? (
        <Skeleton className="h-64" />
      ) : report.isError ? (
        <ErrorState title="Couldn’t work out the topic needs" onRetry={() => void report.refetch()}>
          <p>
            {report.error instanceof ApiError && report.error.code === 'EXAM_UNAVAILABLE'
              ? 'The exam must be published.'
              : 'Try again in a moment.'}
          </p>
        </ErrorState>
      ) : (
        <Report
          report={report.data}
          requests={requests.data ?? []}
          onWrite={(topic, need) =>
            setWriting({
              target: {
                examId: report.data.examId,
                examTitle: report.data.examTitle,
                topicId: topic.topicId,
                topicTitle: topic.title,
                reason: need.kind as TargetReason,
              },
              difficulty: need.difficulty,
              count: need.count,
              instructions:
                need.kind === 'WEAK_TOPIC'
                  ? 'Many students get this topic wrong. Focus on the basics, and explain in each explanation why the wrong options are wrong.'
                  : '',
            })
          }
        />
      )}

      {writing && <NewRequestDialog onClose={() => setWriting(undefined)} categoryId={exam?.categoryId} preset={writing} />}
    </div>
  );
}

function Report({
  report,
  requests,
  onWrite,
}: {
  report: TopicNeedsReport;
  requests: WritingRequest[];
  onWrite: (topic: TopicNeed, need: Need) => void;
}) {
  const needing = report.topics.filter((t) => t.needs.length > 0);
  const fine = report.topics.filter((t) => t.needs.length === 0);
  const rules = report.rules;
  return (
    <div className="flex flex-col gap-4">
      <p className="text-[14.5px] text-ink-2">
        <strong>{plural(report.activeStudents, 'student')}</strong> practised this exam in the last {rules.activeDays} days ·{' '}
        <strong>{plural(needing.length, 'topic')}</strong> need questions.
      </p>
      {report.truncated && (
        <Alert tone="info" title="Only the most recent answers were counted">
          <p>This exam has a lot of answers; the oldest were left out.</p>
        </Alert>
      )}
      <details className="rounded-md border border-border bg-surface p-4 text-[14.5px]">
        <summary className="cursor-pointer font-semibold">How topics are chosen</summary>
        <ul className="mt-2 flex list-disc flex-col gap-1 pl-5 text-ink-2">
          <li>
            <strong>No questions:</strong> the topic has no published questions.
          </li>
          <li>
            <strong>Students struggle:</strong> at least {rules.minStudents} students have answered {rules.minEvidence} or more of
            its questions, and {rules.weakSharePct}% or more of them are below {rules.weakPct}% on their recent answers. Easy
            questions with clear explanations help them rebuild the basics.
          </li>
          <li>
            <strong>Too few questions:</strong> students practise the topic at a level (Easy, Medium or Hard), but fewer than{' '}
            {rules.targetPerDifficulty} published questions have that difficulty, so they soon see repeats.
          </li>
          <li>Levels follow the same rules as students’ own progress pages. Guests are never counted.</li>
        </ul>
      </details>

      {needing.length === 0 ? (
        <EmptyState title="No topic needs questions right now">
          <p>Every topic has enough questions for the students practising it.</p>
        </EmptyState>
      ) : (
        <ul className="flex flex-col gap-3">
          {needing.map((t) => (
            <li key={t.topicId}>
              <TopicCard topic={t} requests={requests.filter((r) => r.target?.topicId === t.topicId)} onWrite={onWrite} />
            </li>
          ))}
        </ul>
      )}

      {fine.length > 0 && (
        <details className="rounded-md border border-border bg-surface p-4 text-[14.5px]">
          <summary className="cursor-pointer font-semibold">{plural(fine.length, 'topic')} with enough questions</summary>
          <ul className="mt-2 flex flex-col gap-1 text-ink-2">
            {fine.map((t) => (
              <li key={t.topicId}>
                {t.title} — {plural(t.students.active, 'student')}, {t.supply.simple + t.supply.medium + t.supply.hard} questions
              </li>
            ))}
          </ul>
        </details>
      )}
    </div>
  );
}

function TopicCard({
  topic: t,
  requests,
  onWrite,
}: {
  topic: TopicNeed;
  requests: WritingRequest[];
  onWrite: (topic: TopicNeed, need: Need) => void;
}) {
  const s = t.students;
  const accuracy = s.answered === 0 ? null : Math.round((100 * s.correct) / s.answered);
  return (
    <Card className="flex flex-col gap-4 p-5">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div>
          {t.subjectTitle && <p className="text-[13px] text-muted">{t.subjectTitle}</p>}
          <h2 className="text-lg font-bold">{t.title}</h2>
        </div>
        <div className="flex flex-wrap gap-1.5">
          {[...new Set(t.needs.map((n) => n.kind))].map((k) => (
            <Badge key={k} tone={NEED_TONE[k]}>
              {NEED_LABEL[k]}
            </Badge>
          ))}
        </div>
      </div>

      <dl className="grid gap-3 text-[14px] sm:grid-cols-3">
        <div>
          <dt className="text-muted">Students</dt>
          <dd className="font-semibold">
            {s.active}
            {s.withEvidence > 0 && <span className="font-normal text-ink-2"> · {s.needsWork} need work</span>}
            {accuracy !== null && <span className="font-normal text-ink-2"> · {accuracy}% right</span>}
          </dd>
        </div>
        <div>
          <dt className="text-muted">At level</dt>
          <dd className="font-semibold">
            Easy {s.atEasy} · Medium {s.atMedium} · Hard {s.atHard}
          </dd>
        </div>
        <div>
          <dt className="text-muted">Published questions</dt>
          <dd className="font-semibold">
            Easy {t.supply.simple} · Medium {t.supply.medium} · Hard {t.supply.hard}
          </dd>
        </div>
      </dl>

      <ul className="flex flex-col gap-2 border-t border-border pt-3">
        {t.needs.map((n) => (
          <li key={`${n.kind}-${n.difficulty}`} className="flex flex-wrap items-center justify-between gap-3">
            <p className="min-w-56 flex-1 text-[14.5px]">{n.why}</p>
            <Button size="sm" variant="secondary" onClick={() => onWrite(t, n)}>
              <PenLine aria-hidden="true" className="size-4" /> Write {n.count}{' '}
              {n.difficulty === 'MIXED' ? '' : `${DIFFICULTY_LABEL[n.difficulty]} `}questions
            </Button>
          </li>
        ))}
      </ul>

      {requests.length > 0 && (
        <p className="text-[14px] text-ink-2">
          Already asked:{' '}
          {requests.map((r, i) => (
            <span key={r.id}>
              {i > 0 && ', '}
              <Link to={`/admin/ai/writing/${r.id}`}>
                {r.count} {DIFFICULTY_LABEL[r.difficulty].toLowerCase()} ({r.made} written)
              </Link>
            </span>
          ))}
        </p>
      )}
    </Card>
  );
}
