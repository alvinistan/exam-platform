import { useState } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ArrowRightLeft, BookOpen, FileText, FolderTree, Image, PenLine, Settings2, LayoutDashboard } from 'lucide-react';
import { Alert, Badge, Button, Card, EmptyState, ErrorState, SelectField, Skeleton } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { useAdminCategories, useAdminExams } from '@/features/admin/catalog/api';
import { CurriculaDialog } from '@/features/admin/library/CurriculaDialog';
import { curriculumName, libraryKeys, updateCurriculum, useCurricula, type Curriculum } from '@/features/admin/library/api';
import { NewRequestDialog } from '@/features/admin/writing/WritingPage';
import { STATUS } from '@/features/admin/writing/api';
import { categoryKeys, useCategoryOverview, useCategoryWriting, type CategoryOverview } from './api';
import { AiSection, ImagesSection, MaterialsSection, PapersSection } from './CategorySections';
import { BOOK_TYPES } from './api';

const SECTIONS = [
  { id: 'overview', label: 'Overview', icon: LayoutDashboard },
  { id: 'curricula', label: 'Curricula', icon: FolderTree },
  { id: 'books', label: 'Books and notes', icon: BookOpen },
  { id: 'papers', label: 'Past papers', icon: FileText },
  { id: 'images', label: 'Image library', icon: Image },
  { id: 'writing', label: 'AI writing', icon: PenLine },
  { id: 'ai', label: 'AI and instructions', icon: Settings2 },
] as const;
type SectionId = (typeof SECTIONS)[number]['id'];

const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

/**
 * One exam category as a workspace (e.g. Cambridge): its exams, curricula, books, past papers, images, AI writing, and
 * its own AI models, notes for the AI and guidance for admins.
 */
export function CategoryWorkspacePage() {
  const { categoryId = '' } = useParams();
  const [params, setParams] = useSearchParams();
  const raw = params.get('section');
  const section: SectionId = SECTIONS.some((s) => s.id === raw) ? (raw as SectionId) : 'overview';
  const categories = useAdminCategories();
  const overview = useCategoryOverview(categoryId);
  const category = categories.data?.find((c) => c.id === categoryId);
  const go = (id: SectionId) => setParams(id === 'overview' ? {} : { section: id });

  if (categories.isPending) return <Skeleton className="h-96" />;
  if (categories.isError) return <ErrorState onRetry={() => void categories.refetch()} />;
  if (!category) {
    return (
      <EmptyState title="Category not found" action={<Link to="/admin/categories">All categories</Link>}>
        It may have been removed.
      </EmptyState>
    );
  }

  return (
    <div className="flex flex-col gap-6">
      <div>
        <p className="text-[14px]">
          <Link to="/admin/categories">Categories</Link>
        </p>
        <h1 className="flex flex-wrap items-center gap-2 text-2xl font-extrabold tracking-tight">
          {category.name}
          {category.status === 'ARCHIVED' && <Badge>Archived</Badge>}
        </h1>
        {category.description && <p className="max-w-2xl text-muted">{category.description}</p>}
      </div>

      <nav aria-label="Category sections" className="-mx-1 overflow-x-auto">
        <ul className="flex min-w-max gap-0.5 border-b border-border px-1 sm:min-w-0 sm:flex-wrap">
          {SECTIONS.map((s) => (
            <li key={s.id}>
              <Link
                to={s.id === 'overview' ? '?' : `?section=${s.id}`}
                aria-current={section === s.id ? 'page' : undefined}
                className={`-mb-px flex items-center gap-1.5 border-b-2 px-2.5 py-2.5 text-[14px] font-semibold no-underline ${
                  section === s.id ? 'border-primary text-primary' : 'border-transparent text-ink-2 hover:text-ink'
                }`}
              >
                <s.icon aria-hidden="true" className="size-4" /> {s.label}
              </Link>
            </li>
          ))}
        </ul>
      </nav>

      {section === 'overview' && <OverviewSection categoryId={categoryId} overview={overview} go={go} />}
      {section === 'curricula' && <CurriculaSection categoryId={categoryId} categoryName={category.name} />}
      {section === 'books' && (
        <MaterialsSection
          categoryId={categoryId}
          types={BOOK_TYPES}
          title="Books and notes"
          intro="Textbooks, notes and syllabuses. Only approved ones are used to write questions."
          empty="No books yet"
          goToCurricula={() => go('curricula')}
        />
      )}
      {section === 'papers' && <PapersSection categoryId={categoryId} goToCurricula={() => go('curricula')} />}
      {section === 'images' && <ImagesSection categoryId={categoryId} goToCurricula={() => go('curricula')} />}
      {section === 'writing' && <WritingSection categoryId={categoryId} />}
      {section === 'ai' && <AiSection categoryId={categoryId} overview={overview} />}
    </div>
  );
}

function OverviewSection({
  categoryId,
  overview,
  go,
}: {
  categoryId: string;
  overview: ReturnType<typeof useCategoryOverview>;
  go: (id: SectionId) => void;
}) {
  const exams = useAdminExams({ q: '', status: '', categoryId, page: 0 });
  if (overview.isPending) return <Skeleton className="h-64" />;
  if (overview.isError) return <ErrorState onRetry={() => void overview.refetch()} />;
  const { counts: c, settings } = overview.data;
  const tiles: { label: string; value: number; to: SectionId; note?: string }[] = [
    { label: 'Curricula', value: c.curricula, to: 'curricula' },
    { label: 'Books and notes', value: c.books, to: 'books', note: `${c.approvedMaterials} materials approved in all` },
    { label: 'Past papers and mark schemes', value: c.papers, to: 'papers', note: `${c.paperReadings} read` },
    { label: 'Images', value: c.images, to: 'images' },
    { label: 'AI writing requests', value: c.writingRequests, to: 'writing', note: `${c.drafts} drafts waiting` },
  ];
  return (
    <div className="flex flex-col gap-6">
      <ul className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
        {tiles.map((t) => (
          <li key={t.label} className="min-w-0">
            <button
              type="button"
              onClick={() => go(t.to)}
              className="flex w-full flex-col items-start rounded-lg border border-border bg-surface p-4 text-left hover:border-primary focus-visible:outline-2 focus-visible:outline-primary"
            >
              <span className="text-[13px] font-semibold text-muted">{t.label}</span>
              <span className="text-2xl font-extrabold tabular-nums">{t.value}</span>
              {t.note && <span className="text-[13px] text-muted">{t.note}</span>}
            </button>
          </li>
        ))}
      </ul>

      <Card className="flex flex-col gap-2 p-5">
        <h2 className="font-bold">Guidance for admins</h2>
        {settings.guidance ? (
          <p className="whitespace-pre-line text-[14.5px] text-ink-2">{settings.guidance}</p>
        ) : (
          <p className="text-[14px] text-muted">
            None yet. Add instructions for whoever works in this category in{' '}
            <button type="button" className="font-semibold text-primary underline" onClick={() => go('ai')}>
              AI and instructions
            </button>
            .
          </p>
        )}
      </Card>

      <Card className="flex flex-col gap-2 p-5">
        <h2 className="font-bold">AI for this category</h2>
        <ModelLine label="Writes questions" e={overview.data.generation} />
        <ModelLine label="Checks questions" e={overview.data.validation} />
      </Card>

      <section aria-labelledby="exams" className="flex flex-col gap-3">
        <h2 id="exams" className="text-lg font-bold">
          Exams in this category
        </h2>
        {exams.isPending ? (
          <Skeleton className="h-24" />
        ) : exams.isError ? (
          <ErrorState onRetry={() => void exams.refetch()} />
        ) : exams.data.items.length === 0 ? (
          <p className="text-[14px] text-muted">
            None yet. <Link to="/admin/exams/new">Create an exam</Link> and choose this category.
          </p>
        ) : (
          <ul className="flex flex-col divide-y divide-border rounded-lg border border-border bg-surface">
            {exams.data.items.map((e) => (
              <li key={e.id} className="flex flex-wrap items-center justify-between gap-2 px-4 py-3">
                <Link to={`/admin/exams/${e.id}`} className="font-semibold">
                  {e.title}
                </Link>
                <span className="flex items-center gap-2 text-[13px] text-muted">
                  {e.publishedQuestionCount} questions
                  <Badge tone={e.status === 'PUBLISHED' ? 'free' : e.status === 'ARCHIVED' ? 'neutral' : 'warning'}>
                    {e.status === 'PUBLISHED' ? 'Live' : e.status === 'ARCHIVED' ? 'Archived' : 'Being set up'}
                  </Badge>
                </span>
              </li>
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}

function ModelLine({ label, e }: { label: string; e: CategoryOverview['generation'] }) {
  return (
    <p className="text-[14.5px]">
      <span className="font-semibold">{label}:</span>{' '}
      {e.model ? (
        <>
          {e.model.displayName}{' '}
          <span className="text-muted">({e.fromCategory ? 'chosen for this category' : 'site default'})</span>
        </>
      ) : (
        <span className="text-muted">no model chosen</span>
      )}
    </p>
  );
}

function CurriculaSection({ categoryId, categoryName }: { categoryId: string; categoryName: string }) {
  const queryClient = useQueryClient();
  const own = useCurricula(true, categoryId);
  const all = useCurricula(false);
  const [editing, setEditing] = useState(false);
  const [moving, setMoving] = useState('');
  const [notice, setNotice] = useState<string>();
  const refresh = () => {
    void queryClient.invalidateQueries({ queryKey: libraryKeys.all });
    void queryClient.invalidateQueries({ queryKey: categoryKeys.overview(categoryId) });
  };
  const elsewhere = (all.data ?? []).filter((c) => c.categoryId !== categoryId);
  const move = useMutation({
    mutationFn: (c: Curriculum) =>
      updateCurriculum(c.id, c.version, {
        board: c.board,
        level: c.level,
        subject: c.subject,
        subjectCode: c.subjectCode,
        categoryId,
      }),
    onSuccess: (c) => {
      setNotice(`${curriculumName(c)} is now in ${categoryName}.`);
      setMoving('');
      refresh();
    },
  });

  return (
    <section aria-labelledby="curricula" className="flex flex-col gap-4">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h2 id="curricula" className="text-lg font-bold">
            Curricula
          </h2>
          <p className="max-w-2xl text-[14px] text-muted">
            An exam board, level and subject. Books, papers and images are filed under a curriculum, so they appear here.
          </p>
        </div>
        <Button onClick={() => setEditing(true)}>Add or edit curricula</Button>
      </div>
      {notice && <Alert tone="success" title={notice} />}
      {move.error instanceof ApiError && <Alert tone="error" title={move.error.message} />}
      {own.isPending ? (
        <Skeleton className="h-24" />
      ) : own.isError ? (
        <ErrorState onRetry={() => void own.refetch()} />
      ) : own.data.length === 0 ? (
        <EmptyState title="No curricula in this category yet">Add one, or move an existing one here.</EmptyState>
      ) : (
        <ul className="flex flex-col divide-y divide-border rounded-lg border border-border bg-surface">
          {own.data.map((c) => (
            <li key={c.id} className="flex flex-wrap items-center justify-between gap-2 px-4 py-3">
              <span>
                <span className="font-semibold">{c.subjectLabel}</span>
                <span className="block text-[13px] text-muted">
                  {c.board} · {c.level}
                </span>
              </span>
              <span className="flex items-center gap-2 text-[13px] text-muted">
                {c.materialCount === 1 ? '1 material' : `${c.materialCount} materials`}
                {c.status === 'ARCHIVED' && <Badge>Archived</Badge>}
              </span>
            </li>
          ))}
        </ul>
      )}
      {elsewhere.length > 0 && (
        <Card className="flex flex-col gap-3 p-4 sm:flex-row sm:items-end">
          <div className="min-w-0 flex-1">
            <SelectField label="Move an existing curriculum here" value={moving} onChange={(e) => setMoving(e.target.value)}>
              <option value="">Choose a curriculum</option>
              {elsewhere.map((c) => (
                <option key={c.id} value={c.id}>
                  {curriculumName(c)}
                  {c.categoryId ? ' (in another category)' : ''}
                </option>
              ))}
            </SelectField>
          </div>
          <Button
            variant="secondary"
            disabled={!moving}
            loading={move.isPending}
            onClick={() => {
              const c = elsewhere.find((x) => x.id === moving);
              if (c) move.mutate(c);
            }}
          >
            <ArrowRightLeft aria-hidden="true" className="size-4" /> Move here
          </Button>
        </Card>
      )}
      {editing && (
        <CurriculaDialog
          curricula={own.data ?? []}
          categoryId={categoryId}
          onChanged={refresh}
          onClose={() => setEditing(false)}
        />
      )}
    </section>
  );
}

function WritingSection({ categoryId }: { categoryId: string }) {
  const list = useCategoryWriting(categoryId);
  const [open, setOpen] = useState(false);
  return (
    <section aria-labelledby="writing" className="flex flex-col gap-4">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h2 id="writing" className="text-lg font-bold">
            AI question writing
          </h2>
          <p className="max-w-2xl text-[14px] text-muted">
            Questions written from this category’s approved material, with its own AI models and notes. They stay drafts until
            checked and reviewed.
          </p>
        </div>
        <Button onClick={() => setOpen(true)}>
          <PenLine aria-hidden="true" className="size-4" /> Write questions
        </Button>
      </div>
      {list.isPending ? (
        <Skeleton className="h-32" />
      ) : list.isError ? (
        <ErrorState onRetry={() => void list.refetch()} />
      ) : list.data.length === 0 ? (
        <EmptyState title="No questions written in this category yet">
          Approve books first, then write questions for a topic.
        </EmptyState>
      ) : (
        <ul className="flex flex-col divide-y divide-border rounded-lg border border-border bg-surface">
          {list.data.map((r) => (
            <li key={r.id} className="flex flex-wrap items-center justify-between gap-2 px-4 py-3">
              <span>
                <Link to={`/admin/ai/writing/${r.id}`} className="font-semibold">
                  {r.topic}
                </Link>
                <span className="block text-[13px] text-muted">
                  {r.made} of {r.count} written · {dateTime.format(new Date(r.createdAt))}
                </span>
              </span>
              <Badge tone={STATUS[r.status].tone}>{STATUS[r.status].label}</Badge>
            </li>
          ))}
        </ul>
      )}
      {open && <NewRequestDialog categoryId={categoryId} onClose={() => setOpen(false)} />}
    </section>
  );
}
