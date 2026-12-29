import { Check, Clock } from 'lucide-react';
import { Badge, Card } from '@/components/ui';
import { MODES, modeLabels, type Mode } from '@/features/exams/api';
import { cn } from '@/lib/cn';
import { Reveal } from './motion';

const types: Record<Mode, { text: string; facts: [string, string][]; picture: () => React.ReactNode }> = {
  PRACTICE: {
    text: 'Work through the topics you choose, one question at a time, and learn from each answer before the next.',
    facts: [
      ['You choose', 'Topics, and a number of questions or minutes'],
      ['Timer', 'No countdown'],
      ['Answers', 'Right answer and explanation after each question'],
      ['Good for', 'Learning or repairing one topic'],
    ],
    picture: PracticePicture,
  },
  MOCK: {
    text: 'Sit a timed set of questions the way you would in an exam room: no help until you hand it in.',
    facts: [
      ['You choose', 'The length, and topics where the exam allows it'],
      ['Timer', 'Countdown, handed in for you when time runs out'],
      ['Answers', 'After you submit; until then, move around, flag and change them'],
      ['Good for', 'Checking pace and readiness'],
    ],
    picture: MockPicture,
  },
  USER_FRIENDLY: {
    text: 'Practice that follows you: each question is chosen after your last answer, at your level.',
    facts: [
      ['You choose', 'Topics, and a number of questions or minutes'],
      ['Timer', 'No countdown'],
      ['Answers', 'Right answer and explanation after each question'],
      ['Good for', 'Spending more time on topics that need work'],
    ],
    picture: AdaptivePicture,
  },
};

/** The three types of exam and how they differ. One that no published exam offers yet says so. */
export function ExamTypes({ offered }: { offered: readonly Mode[] }) {
  return (
    <ul className="grid grid-cols-1 gap-5 lg:grid-cols-3">
      {MODES.map((mode, i) => {
        const { text, facts, picture: Picture } = types[mode];
        return (
          <li key={mode}>
            <Reveal order={i}>
              <Card className="flex h-full flex-col overflow-hidden">
                <div aria-hidden="true" className="flex h-40 items-center justify-center bg-primary-soft px-8">
                  <Picture />
                </div>
                <div className="flex flex-1 flex-col gap-3 p-6">
                  <div className="flex flex-wrap items-center gap-x-3 gap-y-1.5">
                    <h3 className="text-2xl font-bold">{modeLabels[mode]}</h3>
                    {!offered.includes(mode) && <Badge tone="neutral">Not open yet</Badge>}
                  </div>
                  <p className="text-ink-2">{text}</p>
                  <dl className="mt-auto divide-y divide-border border-t border-border text-[15px]">
                    {facts.map(([name, value]) => (
                      <div key={name} className="flex flex-wrap gap-x-4 py-2.5">
                        <dt className="w-24 flex-none font-semibold">{name}</dt>
                        <dd className="min-w-0 flex-1 basis-40 text-muted">{value}</dd>
                      </div>
                    ))}
                  </dl>
                </div>
              </Card>
            </Reveal>
          </li>
        );
      })}
    </ul>
  );
}

/** A checked answer with its explanation under it. */
function PracticePicture() {
  return (
    <div className="flex w-full max-w-60 flex-col gap-2">
      <span className="h-8 rounded-md border border-border-strong bg-surface" />
      <span className="flex h-8 items-center justify-end rounded-md border border-success bg-success-soft px-2.5 text-success">
        <Check className="size-4" />
      </span>
      <span className="flex flex-col gap-1.5 rounded-md bg-surface p-2.5">
        <span className="h-1.5 w-full rounded-full bg-border-strong" />
        <span className="h-1.5 w-2/3 rounded-full bg-border-strong" />
      </span>
    </div>
  );
}

/** A clock and the numbered questions, some answered. */
function MockPicture() {
  return (
    <div className="flex w-full max-w-60 flex-col gap-3">
      <span className="flex items-center gap-2 self-end rounded-full bg-surface px-3 py-1 font-bold tabular-nums text-primary">
        <Clock className="size-4" /> 24:59
      </span>
      <span className="grid grid-cols-6 gap-1.5">
        {Array.from({ length: 12 }, (_, i) => (
          <span
            key={i}
            className={cn(
              'flex aspect-square items-center justify-center rounded-md border text-[12px] font-bold',
              i < 7 ? 'border-primary bg-primary text-white' : 'border-border-strong bg-surface text-muted',
            )}
          >
            {i + 1}
          </span>
        ))}
      </span>
    </div>
  );
}

/** Steps that rise, dip after a wrong answer, and rise again. */
function AdaptivePicture() {
  return (
    <div className="flex h-24 w-full max-w-60 items-end gap-2">
      {[35, 50, 65, 45, 60, 78, 95].map((height, i) => (
        <span
          key={i}
          style={{ height: `${height}%` }}
          className={cn('flex-1 rounded-t-md', i === 3 ? 'bg-accent' : 'bg-primary')}
        />
      ))}
    </div>
  );
}
