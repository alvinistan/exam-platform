import type { ReactNode } from 'react';
import { Card } from '@/components/ui';

/** The frame every sign-in and registration page shares. */
export function AuthCard({ title, intro, children, below }: { title: string; intro?: ReactNode; children?: ReactNode; below?: ReactNode }) {
  return (
    <div className="mx-auto flex max-w-md flex-col gap-5 px-4 py-8 sm:py-16">
      <title>{`${title} · Edubito`}</title>
      <Card className="flex flex-col gap-5 p-6 sm:p-8">
        <div className="flex flex-col gap-2">
          <h1 className="text-2xl font-extrabold tracking-tight">{title}</h1>
          {intro && <div className="text-muted">{intro}</div>}
        </div>
        {children}
      </Card>
      {below}
    </div>
  );
}
