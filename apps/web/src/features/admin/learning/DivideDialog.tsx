import { useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { Alert, Button, Dialog, SelectField, TextField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { divideSubjects, type LessonNode } from './api';

const NONE = '';

/**
 * Splits every subject of the category into two parts, AS Level and A Level: the admin names the chapter where the
 * second part starts. Chapters only move; they keep their ids, so links, lessons and progress stay.
 */
export function DivideDialog(props: {
  categoryId: string;
  subjects: LessonNode[];
  chapters: LessonNode[];
  onClose: () => void;
  onSaved: () => void;
}) {
  const [first, setFirst] = useState('AS Level');
  const [second, setSecond] = useState('A Level');
  const [starts, setStarts] = useState<Record<string, string>>({});
  const chaptersOf = (subjectId: string) =>
    props.chapters.filter((c) => c.parentId === subjectId).sort((a, b) => a.position - b.position);
  const save = useMutation({
    mutationFn: () =>
      divideSubjects(
        props.categoryId,
        'Level',
        'Levels',
        props.subjects.map((s) => {
          const ids = chaptersOf(s.id).map((c) => c.id);
          const at = ids.indexOf(starts[s.id] ?? NONE);
          return {
            subjectId: s.id,
            parts: [
              { title: first.trim(), chapterIds: at < 0 ? ids : ids.slice(0, at) },
              { title: second.trim(), chapterIds: at < 0 ? [] : ids.slice(at) },
            ],
          };
        }),
      ),
    onSuccess: props.onSaved,
  });
  const ready = first.trim() !== '' && second.trim() !== '' && first.trim() !== second.trim();
  return (
    <Dialog
      open
      onClose={props.onClose}
      title="Split into AS and A Level"
      description="Students see a card for each level under the same subject. Chapters keep their links, lessons, numbers and free access, and students keep their progress."
      footer={
        <>
          <Button variant="secondary" onClick={props.onClose}>
            Cancel
          </Button>
          <Button type="submit" form="divide-form" loading={save.isPending} disabled={!ready}>
            Split
          </Button>
        </>
      }
    >
      <form
        id="divide-form"
        noValidate
        className="flex flex-col gap-4"
        onSubmit={(e) => {
          e.preventDefault();
          if (ready) save.mutate();
        }}
      >
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField label="First card" value={first} maxLength={200} onChange={(e) => setFirst(e.target.value)} />
          <TextField label="Second card" value={second} maxLength={200} onChange={(e) => setSecond(e.target.value)} />
        </div>
        {props.subjects.map((s) => (
          <SelectField
            key={s.id}
            label={`${s.title}: ${second.trim() || 'the second card'} starts at`}
            value={starts[s.id] ?? NONE}
            onChange={(e) => setStarts((now) => ({ ...now, [s.id]: e.target.value }))}
          >
            <option value={NONE}>No chapters yet: all stay in {first.trim() || 'the first card'}</option>
            {chaptersOf(s.id).map((c) => (
              <option key={c.id} value={c.id}>
                {c.title}
              </option>
            ))}
          </SelectField>
        ))}
        <p className="text-[14.5px] text-muted">
          This can’t be undone with one button. You can still move chapters between the levels later, with Edit.
        </p>
        {save.isError && (
          <Alert tone="error" title="Nothing was changed">
            <p>{save.error instanceof ApiError ? save.error.message : 'Try again.'}</p>
          </Alert>
        )}
      </form>
    </Dialog>
  );
}
