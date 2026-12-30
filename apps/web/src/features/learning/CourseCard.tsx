import { Link } from 'react-router';
import { BookOpen } from 'lucide-react';
import { Badge, Card, buttonClasses } from '@/components/ui';
import { useAuth } from '@/lib/auth/AuthContext';
import { useCategoryProgress } from './api';
import { bySubject, type Course } from './courses';

/** "11 chapters, 3 free to start with". */
const chapterCount = (course: Course) => {
  const free = course.chapters.filter((c) => c.free).length;
  const count = `${course.chapters.length} ${course.chapters.length === 1 ? 'chapter' : 'chapters'}`;
  return free > 0 && free < course.chapters.length ? `${count}, ${free} free to start with` : count;
};

/**
 * One published course, or one part of a subject (AS Level, A Level): its name, how many of its chapters are published
 * and free, and for a signed-in student how many of its lessons they finished.
 */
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
        <Heading className="text-xl font-bold text-balance">{course.part ?? course.title}</Heading>
        {course.part !== null && <p className="font-semibold text-primary-ink">{course.subject.title}</p>}
        {course.description && <p className="text-[15px] text-muted">{course.description}</p>}
        <p className="text-[14.5px] text-ink-2">{chapterCount(course)}</p>
      </div>
      <CourseProgress course={course} />
      <Link to={course.to} aria-label={`View course: ${course.title}`} className={buttonClasses('secondary', 'md', 'mt-auto self-start')}>
        View course
      </Link>
    </Card>
  );
}

/** Course cards by subject. The parts of a divided subject stand side by side under its name. */
export function CourseCards({ courses, headingLevel = 'h2' }: { courses: Course[]; headingLevel?: 'h2' | 'h3' }) {
  const Heading = headingLevel;
  const groups = bySubject(courses);
  const single = groups.filter((g) => g.courses[0]?.part === null).flatMap((g) => g.courses);
  return (
    <div className="flex flex-col gap-8">
      {groups
        .filter((g) => g.courses[0]?.part !== null)
        .map((g) => (
          <section key={g.subject.id} aria-labelledby={`subject-${g.subject.id}`} className="flex flex-col gap-3">
            <Heading id={`subject-${g.subject.id}`} className="text-2xl font-bold text-balance">
              {g.subject.title}
            </Heading>
            <ul className="grid grid-cols-1 gap-5 sm:grid-cols-2">
              {g.courses.map((c) => (
                <li key={c.id}>
                  <CourseCard course={c} headingLevel="h3" />
                </li>
              ))}
            </ul>
          </section>
        ))}
      {single.length > 0 && (
        <ul className="grid grid-cols-1 gap-5 sm:grid-cols-2">
          {single.map((c) => (
            <li key={c.id}>
              <CourseCard course={c} headingLevel={headingLevel} />
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

/** Lessons finished in this course; nothing for visitors, or while it has no lessons. */
export function CourseProgress({ course }: { course: Course }) {
  const signedIn = useAuth().state.status === 'signedIn';
  const progress = useCategoryProgress(course.categoryId, signedIn);
  const own = (progress.data ?? []).filter((p) => course.chapters.some((c) => c.id === p.nodeId));
  const total = own.reduce((sum, p) => sum + p.total, 0);
  const done = own.reduce((sum, p) => sum + p.completed, 0);
  if (!signedIn || total === 0) return null;
  return (
    <div className="flex flex-col gap-1.5">
      <p className="text-[14px] font-semibold tabular-nums">
        {done} of {total} lessons completed
      </p>
      <div
        role="progressbar"
        aria-label={`Lessons completed in ${course.title}`}
        aria-valuemin={0}
        aria-valuemax={total}
        aria-valuenow={done}
        className="h-2 overflow-hidden rounded-full bg-surface-2"
      >
        <div className="h-full rounded-full bg-primary" style={{ width: `${Math.round((done / total) * 100)}%` }} />
      </div>
    </div>
  );
}
