import { useState } from 'react';
import { ImageOff } from 'lucide-react';
import { Button } from '@/components/ui';

interface QuestionImageProps {
  src: string;
  alt: string;
  className: string;
  /** Inside an answer option there is no button: the whole option is already one control. */
  retry?: boolean;
}

/** A question's picture. If it doesn't load, the student is told, since the question may not make sense without it. */
export function QuestionImage({ src, alt, className, retry = false }: QuestionImageProps) {
  const [failed, setFailed] = useState<string | null>(null);
  if (failed !== src) return <img src={src} alt={alt} className={className} onError={() => setFailed(src)} />;
  return (
    <span className="flex flex-wrap items-center gap-3 rounded-md border border-border bg-surface-2 p-3 text-[15px] text-ink-2">
      <ImageOff aria-hidden="true" className="size-5 flex-none text-muted" />
      <span className="min-w-40 flex-1">
        <span className="font-semibold">This picture didn’t load.</span>
        {alt && ` It shows: ${alt}`}
      </span>
      {retry && (
        <Button size="sm" variant="secondary" onClick={() => setFailed(null)}>
          Load the picture again
        </Button>
      )}
    </span>
  );
}
