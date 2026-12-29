import { Link } from 'react-router';
import { Skeleton, buttonClasses } from '@/components/ui';
import { useAvailability } from './useAvailability';

/** Next steps for someone with nothing yet: courses and practice, each shown only when something is published. */
export function StudyLinks() {
  const { pending, courses, exams } = useAvailability();
  if (pending) return <Skeleton className="h-11 w-44" />;
  if (!courses && !exams) return <p className="text-muted">Courses and practice questions are not available yet.</p>;
  return (
    <div className="flex flex-wrap gap-3">
      {courses && (
        <Link to="/learn" className={buttonClasses('primary')}>
          Browse courses
        </Link>
      )}
      {exams && (
        <Link to="/exams" className={buttonClasses(courses ? 'secondary' : 'primary')}>
          Practise questions
        </Link>
      )}
    </div>
  );
}
