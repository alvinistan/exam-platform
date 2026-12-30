import { useState } from 'react';
import { Link } from 'react-router';
import { ArrowRight, CircleCheck, Lock } from 'lucide-react';
import { Badge, Card } from '@/components/ui';
import { bySubject, plainTitle, unnumbered, type Course } from '@/features/learning/courses';
import { Reveal } from './motion';

const CHAPTERS_SHOWN = 8;

/**
 * Everything published in Learning: category, then subject, then its parts (AS Level, A Level) if it has any, then the
 * chapters. All
 * of it comes from Admin → Learning, so a new category, level or chapter is here as soon as it is published.
 */
export function Explore({ courses }: { courses: Course[] }) {
  const categories = [...new Map(courses.map((c) => [c.categoryId, c.categoryName]))];
  const [categoryId, setCategoryId] = useState<string>();
  const [courseId, setCourseId] = useState<string>();
  const category = categories.some(([id]) => id === categoryId) ? categoryId : categories[0]?.[0];
  const inCategory = courses.filter((c) => c.categoryId === category);
  const course = inCategory.find((c) => c.id === courseId) ?? inCategory[0];
  if (!course) return null;
  const subjects = bySubject(inCategory);
  const parts = subjects.find((s) => s.subject.id === course.subject.id)?.courses ?? [];
  const base = course.to.split('?')[0];
  const free = course.chapters.filter((c) => c.free).length;
  return (
    <div className="flex flex-col gap-6">
      {categories.length > 1 && (
        <Pills
          label="Category"
          large
          options={categories.map(([id, name]) => [id, name] as const)}
          value={category}
          onChange={(id) => {
            setCategoryId(id);
            setCourseId(undefined);
          }}
        />
      )}
      {subjects.length > 1 && (
        <Pills
          label={`Courses in ${course.categoryName}`}
          options={subjects.map((s) => [s.subject.id, s.courses[0]?.nameInCategory ?? s.subject.shortTitle] as const)}
          value={course.subject.id}
          onChange={(id) => setCourseId(subjects.find((s) => s.subject.id === id)?.courses[0]?.id)}
        />
      )}
      {course.part !== null && (
        <div className="flex flex-col gap-3">
          <h3 id="subject-parts" className="text-2xl font-bold text-balance">
            {course.subject.title}
          </h3>
          <div role="group" aria-labelledby="subject-parts" className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            {parts.map((c) => (
              <PartButton key={c.id} course={c} on={c.id === course.id} onChoose={() => setCourseId(c.id)} />
            ))}
          </div>
        </div>
      )}
      <div className="flex flex-wrap items-end justify-between gap-x-8 gap-y-2" aria-live="polite">
        <div className="min-w-0">
          {course.part === null ? (
            <h3 className="text-2xl font-bold text-balance">{course.title}</h3>
          ) : (
            <h3 className="text-xl font-bold text-balance">{course.part} chapters</h3>
          )}
          <p className="text-muted">
            {course.chapters.length} {course.chapters.length === 1 ? 'chapter' : 'chapters'}
            {free > 0 && `, ${free} free with a free account`}
          </p>
          {course.description && <p className="mt-1 max-w-2xl text-muted">{course.description}</p>}
        </div>
        <Link to={course.to} className="py-1 font-semibold text-primary-ink">
          {course.chapters.length > CHAPTERS_SHOWN ? `See all ${course.chapters.length} chapters` : 'Open the course'}
        </Link>
      </div>
      {/* a new key: another course's chapters are new cards, not the old ones with other words */}
      <ol key={course.id} className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
        {course.chapters.slice(0, CHAPTERS_SHOWN).map((c, i) => (
          <li key={c.id}>
            <Reveal order={i % 4}>
              <Card className="group relative flex h-full min-h-36 flex-col justify-between gap-4 p-5 transition-shadow hover:shadow-raised">
                <span className="flex items-start justify-between gap-3">
                  <span aria-hidden="true" className="text-2xl font-extrabold text-primary tabular-nums">
                    {course.firstNumber + i}
                  </span>
                  {c.free ? (
                    <Badge tone="free">Free</Badge>
                  ) : (
                    <Badge tone="premium">
                      <Lock aria-hidden="true" className="size-3.5" /> Plan required
                    </Badge>
                  )}
                </span>
                <span className="flex items-end justify-between gap-3">
                  <h4 className="min-w-0 text-[17px] leading-snug font-bold">
                    <Link
                      to={`${base}/chapters/${c.id}`}
                      className="text-ink no-underline after:absolute after:inset-0 after:content-[''] group-hover:text-primary hover:text-primary"
                    >
                      {unnumbered(plainTitle(c.title))}
                    </Link>
                  </h4>
                  <ArrowRight aria-hidden="true" className="size-5 flex-none text-subtle group-hover:text-primary" />
                </span>
              </Card>
            </Reveal>
          </li>
        ))}
      </ol>
    </div>
  );
}

/** One part of the subject as a card to choose. */
function PartButton({ course, on, onChoose }: { course: Course; on: boolean; onChoose: () => void }) {
  const free = course.chapters.filter((c) => c.free).length;
  return (
    <button
      type="button"
      aria-pressed={on}
      onClick={onChoose}
      className="flex cursor-pointer items-center justify-between gap-4 rounded-lg border border-border-strong bg-surface p-5 text-left shadow-card hover:border-primary aria-pressed:border-primary aria-pressed:ring-1 aria-pressed:ring-primary"
    >
      <span className="min-w-0">
        <span className="block text-xl font-bold">{course.part}</span>
        <span className="text-muted">
          {course.chapters.length} {course.chapters.length === 1 ? 'chapter' : 'chapters'}
          {free > 0 && `, ${free} free`}
        </span>
      </span>
      {on && <CircleCheck aria-hidden="true" className="size-6 flex-none text-primary" />}
    </button>
  );
}

function Pills(props: {
  label: string;
  options: (readonly [string, string])[];
  value: string | undefined;
  onChange: (id: string) => void;
  large?: boolean;
}) {
  return (
    <div role="group" aria-label={props.label} className="flex flex-wrap gap-2.5">
      {props.options.map(([id, name]) => (
        <button
          key={id}
          type="button"
          aria-pressed={props.value === id}
          onClick={() => props.onChange(id)}
          className={
            'min-h-11 cursor-pointer rounded-full border border-border-strong bg-surface px-5 py-2 text-left font-semibold hover:border-primary hover:text-primary ' +
            'aria-pressed:border-primary aria-pressed:bg-primary aria-pressed:text-white' +
            (props.large ? ' text-lg' : '')
          }
        >
          {name}
        </button>
      ))}
    </div>
  );
}
