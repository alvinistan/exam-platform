import { Link } from 'react-router';
import { BrandMark } from './BrandMark';

/** The Edubito lock-up: the mark plus the typed wordmark. */
export function Brand() {
  return (
    <Link
      to="/"
      className="flex min-h-11 items-center gap-2 text-[19px] font-extrabold tracking-tight text-ink no-underline hover:text-ink sm:gap-2.5 sm:text-[21px]"
    >
      <BrandMark className="size-8 flex-none" />
      <span className="whitespace-nowrap">Edubito</span>
    </Link>
  );
}
