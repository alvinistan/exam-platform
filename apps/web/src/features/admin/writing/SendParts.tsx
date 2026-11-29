import { useState } from 'react';
import { Link } from 'react-router';
import { useMutation } from '@tanstack/react-query';
import { Alert, Button, Dialog, SelectField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { useLibrary } from '@/features/admin/catalog/api';
import { BANK_LABEL, sendToBank, type SendResult, type TargetBank, type WrittenQuestion } from './api';

const message = (e: unknown) =>
  e instanceof ApiError ? (e.problem?.errors?.[0]?.message ?? e.problem?.detail ?? e.message) : 'That didn’t work. Try again.';

const norm = (s: string) =>
  s
    .toLowerCase()
    .replace(/^(chapter|unit|topic)\s*[\d.]+\s*/u, '')
    .trim();

/**
 * Sends the ready drafts to the question bank, as drafts in an exam topic and bank. A person reviews them there before
 * an administrator can publish them.
 */
export function SendDialog({
  requestId,
  topic,
  targetTopicId,
  ready,
  onClose,
  onSent,
}: {
  requestId: string;
  /** The writing request's topic name, used to suggest the exam topic. */
  topic: string;
  /** The exam topic the request was made for (Phase 11), suggested first when it exists. */
  targetTopicId?: string | undefined;
  ready: WrittenQuestion[];
  onClose: () => void;
  onSent: (r: SendResult) => void;
}) {
  const library = useLibrary();
  const topics = (library.data ?? [])
    .filter((s) => s.status === 'ACTIVE')
    .flatMap((s) =>
      s.modules
        .filter((m) => m.status === 'ACTIVE')
        .map((m) => ({ subject: s.title, module: m.title, topics: m.topics.filter((t) => t.status === 'ACTIVE') })),
    )
    .filter((g) => g.topics.length > 0);
  const all = topics.flatMap((g) => g.topics);
  const suggested =
    all.find((t) => t.id === targetTopicId)?.id ?? all.find((t) => norm(t.title) === norm(topic))?.id ?? '';
  const [topicId, setTopicId] = useState('');
  const chosenTopic = topicId || suggested;
  const [bank, setBank] = useState<TargetBank>('MAIN');
  const [error, setError] = useState<string>();
  const send = useMutation({
    mutationFn: () => sendToBank(requestId, { questionIds: ready.map((q) => q.id), topicId: chosenTopic, bank }),
    onSuccess: onSent,
    onError: (e) => setError(message(e)),
  });

  return (
    <Dialog
      open
      onClose={onClose}
      title="Send to the question bank"
      description={`${ready.length} ready ${ready.length === 1 ? 'question goes' : 'questions go'} in as drafts. A reviewer checks each one before an administrator can publish it.`}
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button disabled={!chosenTopic || ready.length === 0} loading={send.isPending} onClick={() => send.mutate()}>
            Send {ready.length}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-4">
        {error && <Alert tone="error" title={error} />}
        <SelectField label="Exam topic" value={chosenTopic} onChange={(e) => setTopicId(e.target.value)}>
          <option value="">Choose a topic</option>
          {topics.map((g) => (
            <optgroup key={`${g.subject}/${g.module}`} label={g.module === 'Topics' ? g.subject : `${g.subject} › ${g.module}`}>
              {g.topics.map((t) => (
                <option key={t.id} value={t.id}>
                  {t.title}
                </option>
              ))}
            </optgroup>
          ))}
        </SelectField>
        {library.isSuccess && topics.length === 0 && (
          <Alert tone="info" title="No exam topics yet">
            Add subjects and topics in the <Link to="/admin/content">content library</Link> first.
          </Alert>
        )}
        <SelectField label="Bank" value={bank} onChange={(e) => setBank(e.target.value as TargetBank)}>
          <option value="MAIN">{BANK_LABEL.MAIN} (paid exams)</option>
          <option value="TRIAL">{BANK_LABEL.TRIAL} (free questions)</option>
        </SelectField>
      </div>
    </Dialog>
  );
}
