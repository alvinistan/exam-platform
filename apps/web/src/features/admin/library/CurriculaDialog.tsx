import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { useMutation } from '@tanstack/react-query';
import { Plus } from 'lucide-react';
import { z } from 'zod';
import { Alert, Badge, Button, Dialog, SelectField, TextField } from '@/components/ui';
import { useAdminCategories } from '@/features/admin/catalog/api';
import { ApiError } from '@/lib/api/problem';
import { createCurriculum, setCurriculumArchived, updateCurriculum, type Curriculum, type CurriculumInput } from './api';

const schema = z.object({
  board: z.string().trim().min(2, 'Use at least 2 characters.').max(120),
  level: z.string().trim().min(1, 'Enter the level, e.g. “AS & A Level”.').max(120),
  subject: z.string().trim().min(2, 'Use at least 2 characters.').max(120),
  subjectCode: z.string().trim().max(40, 'Use 40 characters or fewer.'),
  categoryId: z.string(),
});
type Values = z.infer<typeof schema>;

/** Curricula are configured, not built in: an exam board, a level and a subject (with its code, if it has one). */
export function CurriculaDialog({
  curricula,
  categoryId,
  onChanged,
  onClose,
}: {
  curricula: Curriculum[];
  /** New curricula go in this exam category (when opened from a category). */
  categoryId?: string | undefined;
  onChanged: () => void;
  onClose: () => void;
}) {
  const [editing, setEditing] = useState<Curriculum | 'new' | null>(curricula.length === 0 ? 'new' : null);
  const [notice, setNotice] = useState<string | null>(null);
  const toggle = useMutation({
    mutationFn: (c: Curriculum) => setCurriculumArchived(c.id, c.status === 'ACTIVE'),
    onSuccess: (c) => {
      setNotice(c.status === 'ARCHIVED' ? 'Archived. Its materials stay in the library.' : 'Active again.');
      onChanged();
    },
  });

  return (
    <Dialog open onClose={onClose} title="Curricula" className="max-w-2xl"
      description="Materials are filed under a curriculum: an exam board, a level and a subject.">
      <div className="flex flex-col gap-4">
        {notice && <Alert tone="success" title={notice} />}
        {toggle.error instanceof ApiError && <Alert tone="error" title={toggle.error.message} />}
        {curricula.length > 0 && (
          <ul className="flex flex-col divide-y divide-border rounded-md border border-border" aria-label="Curricula">
            {curricula.map((c) => (
              <li key={c.id} className="flex flex-wrap items-center gap-3 px-3 py-2.5">
                <div className="min-w-0 flex-1">
                  <p className="font-semibold">{c.subjectLabel}</p>
                  <p className="text-[13px] text-muted">
                    {c.board} · {c.level} · {c.materialCount === 1 ? '1 material' : `${c.materialCount} materials`}
                  </p>
                </div>
                {c.status === 'ARCHIVED' && <Badge>Archived</Badge>}
                <Button size="sm" variant="secondary" aria-label={`Edit ${c.subjectLabel}, ${c.level}`} onClick={() => setEditing(c)}>
                  Edit
                </Button>
                <Button
                  size="sm"
                  variant="ghost"
                  aria-label={`${c.status === 'ACTIVE' ? 'Archive' : 'Restore'} ${c.subjectLabel}, ${c.level}`}
                  loading={toggle.isPending && toggle.variables?.id === c.id}
                  onClick={() => {
                    setNotice(null);
                    toggle.mutate(c);
                  }}
                >
                  {c.status === 'ACTIVE' ? 'Archive' : 'Restore'}
                </Button>
              </li>
            ))}
          </ul>
        )}
        {editing === null ? (
          <div>
            <Button variant="secondary" onClick={() => setEditing('new')}>
              <Plus aria-hidden="true" className="size-4" /> Add a curriculum
            </Button>
          </div>
        ) : (
          <CurriculumForm
            key={editing === 'new' ? 'new' : editing.id}
            curriculum={editing === 'new' ? undefined : editing}
            categoryId={categoryId}
            onCancel={() => setEditing(null)}
            onSaved={(c) => {
              setEditing(null);
              setNotice(`${c.subjectLabel} (${c.level}) saved.`);
              onChanged();
            }}
          />
        )}
        <div className="flex justify-end">
          <Button variant="secondary" onClick={onClose}>
            Done
          </Button>
        </div>
      </div>
    </Dialog>
  );
}

function CurriculumForm({
  curriculum,
  categoryId,
  onCancel,
  onSaved,
}: {
  curriculum: Curriculum | undefined;
  categoryId: string | undefined;
  onCancel: () => void;
  onSaved: (c: Curriculum) => void;
}) {
  const categories = useAdminCategories();
  const { register, handleSubmit, formState } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      board: curriculum?.board ?? '',
      level: curriculum?.level ?? '',
      subject: curriculum?.subject ?? '',
      subjectCode: curriculum?.subjectCode ?? '',
      categoryId: curriculum ? (curriculum.categoryId ?? '') : (categoryId ?? ''),
    },
  });
  const save = useMutation({
    mutationFn: (v: Values) => {
      const input: CurriculumInput = { ...v, subjectCode: v.subjectCode.trim() || null, categoryId: v.categoryId || null };
      return curriculum ? updateCurriculum(curriculum.id, curriculum.version, input) : createCurriculum(input);
    },
    onSuccess: onSaved,
  });

  return (
    <form
      noValidate
      aria-label={curriculum ? 'Edit curriculum' : 'New curriculum'}
      className="flex flex-col gap-3 rounded-md border border-border bg-surface-2 p-4"
      onSubmit={handleSubmit((v) => save.mutate(v))}
    >
      <p className="font-semibold">{curriculum ? 'Edit curriculum' : 'New curriculum'}</p>
      <div className="grid gap-3 sm:grid-cols-2">
        <TextField label="Exam board" placeholder="Cambridge International" maxLength={120} error={formState.errors.board?.message} {...register('board')} />
        <TextField label="Level" placeholder="AS & A Level" maxLength={120} error={formState.errors.level?.message} {...register('level')} />
        <TextField label="Subject" placeholder="Biology" maxLength={120} error={formState.errors.subject?.message} {...register('subject')} />
        <TextField label="Subject code (optional)" placeholder="9700" maxLength={40} error={formState.errors.subjectCode?.message} {...register('subjectCode')} />
        <SelectField label="Exam category" {...register('categoryId')}>
          <option value="">No category</option>
          {categories.data?.map((c) => (
            <option key={c.id} value={c.id}>
              {c.name}
              {c.status === 'ARCHIVED' ? ' (archived)' : ''}
            </option>
          ))}
        </SelectField>
      </div>
      {save.error instanceof ApiError && <Alert tone="error" title={save.error.message} />}
      <div className="flex justify-end gap-2">
        <Button type="button" variant="ghost" onClick={onCancel}>
          Cancel
        </Button>
        <Button type="submit" loading={save.isPending}>
          Save curriculum
        </Button>
      </div>
    </form>
  );
}
