import { useState } from 'react';
import { Link } from 'react-router';
import symbol from '@/assets/brand/edubito-mark.webp';
import { useAppearance } from '@/features/appearance/api';

/** The logo and, beside it, the name. An uploaded logo may be wide and carry the name itself. */
export function BrandLockup({ logoUrl, showName }: { logoUrl: string | null; showName: boolean }) {
  // A link that no longer works (a page left open for long) falls back to the built-in symbol and the name.
  const [broken, setBroken] = useState<string | null>(null);
  const custom = logoUrl !== null && logoUrl !== broken ? logoUrl : null;
  const named = showName || custom === null;
  return (
    <span className="flex items-center gap-2 text-[19px] font-extrabold tracking-tight text-ink sm:gap-2.5 sm:text-[21px]">
      <img
        src={custom ?? symbol}
        alt={named ? '' : 'Edubito'}
        onError={() => setBroken(custom)}
        className={custom ? 'h-9 w-auto max-w-40 flex-none object-contain sm:h-10 sm:max-w-48' : 'size-9 flex-none object-contain'}
      />
      {named && <span className="whitespace-nowrap">Edubito</span>}
    </span>
  );
}

/** The site's brand, linking home. The logo comes from Admin → Appearance. */
export function Brand() {
  const { logoUrl, showName } = useAppearance();
  return (
    <Link to="/" className="flex min-h-11 items-center no-underline">
      <BrandLockup logoUrl={logoUrl} showName={showName} />
    </Link>
  );
}
