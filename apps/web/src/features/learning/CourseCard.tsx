import { Link } from 'react-router';
import { BookOpen } from 'lucide-react';
import { Badge, Card, buttonClasses } from '@/components/ui';
import type { Course } from './courses';

/** One published course: its board, name, and how many of its chapters are published and free. */
export function CourseCard({ course, headingLevel: Heading = 'h2' }: { course: Course; headingLevel?: 'h2' | 'h3' }) {
  const free = course.chapters.filter((c) => c.free).length;
  return (
    <Card className="flex h-full flex-col gap-4 p-5 sm:p-6">
      <div className="flex items-start justify-between gap-3">
        <span className="flex size-11 flex-none items-center justify-center rounded-md bg-primary-soft text-primary">
          <BookOpen aria-hidden="true" className="size-5" />
        </span>
        {free > 0 && <Badge tone="free">{free === course.chapters.length ? 'Free' : `${free} free`}</Badge>}
      </div>
      <div className="flex flex-col gap-1">
        <Heading className="text-xl font-bold text-balance">{course.title}</Heading>
        {course.description && <p className="text-[15px] text-muted">{course.description}</p>}
        <p className="text-[14.5px] text-ink-2">
          {course.chapters.length} {course.chapters.length === 1 ? 'chapter' : 'chapters'}
          {free > 0 && free < course.chapters.length && `, ${free} free to start with`}
        </p>
      </div>
      <Link to={course.to} aria-label={`View course: ${course.title}`} className={buttonClasses('secondary', 'md', 'mt-auto self-start')}>
        View course
      </Link>
    </Card>
  );
}
