import { Link, useParams } from 'react-router';
import { Alert, ErrorState, Skeleton } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { useAdminCategories } from '@/features/admin/catalog/api';
import { useSubtopicPreview } from '@/features/learning/api';
import { LessonView } from '@/features/learning/LessonView';

/** Admin → Learning → Preview as a student: the subtopic page with drafts included and no access check. */
export function PreviewPage() {
  const { categoryId = '', nodeId = '' } = useParams();
  const page = useSubtopicPreview(nodeId);
  const categories = useAdminCategories();
  const categoryName = categories.data?.find((c) => c.id === categoryId)?.name ?? 'Category';

  return (
    <div className="flex flex-col gap-5">
      <title>{`Preview · ${page.data?.subtopic.title ?? 'Lesson'} · Leenex Labs`}</title>
      <Alert tone="info" title="Preview as a student">
        <p>
          Drafts are included and plans aren’t checked. Students only see published items.{' '}
          <Link to={`/admin/learning/${categoryId}/items/${nodeId}`}>Back to the topics</Link>
          {page.data && (
            <>
              {' · '}
              <Link to={`/admin/learning/${categoryId}/chapters/${page.data.chapter.id}/display`}>Chapter layout</Link>
            </>
          )}
        </p>
      </Alert>
      {page.isPending ? (
        <Skeleton className="h-64 w-full" />
      ) : page.isError ? (
        <ErrorState title="We couldn’t load the preview" onRetry={() => void page.refetch()}>
          <p>{page.error instanceof ApiError ? page.error.message : 'Please try again.'}</p>
        </ErrorState>
      ) : (
        <div className="rounded-lg border border-border bg-bg p-4 sm:p-8">
          <LessonView
            page={page.data}
            sectionPath={(sectionId) => `/admin/lessons/nodes/${page.data.subtopic.id}/sections/${sectionId}/preview`}
            linkFor={(n) => `/admin/learning/${categoryId}/items/${n.id}/preview`}
            breadcrumb={
              <nav aria-label="Breadcrumb" className="text-sm text-muted">
                {categoryName}
                {page.data.path.map((p) => (
                  <span key={p.id}>
                    {' '}
                    <span aria-hidden="true">/</span> {p.title}
                  </span>
                ))}
              </nav>
            }
          />
        </div>
      )}
    </div>
  );
}
