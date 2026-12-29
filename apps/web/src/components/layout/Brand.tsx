import { Link } from 'react-router';
import mark from '@/assets/brand/edubito-mark.webp';

/** The Edubito lock-up: the symbol from the owner's logo plus the typed wordmark. */
export function Brand() {
  return (
    <Link
      to="/"
      className="flex min-h-11 items-center gap-2 text-[19px] font-extrabold tracking-tight text-ink no-underline hover:text-ink sm:gap-2.5 sm:text-[21px]"
    >
      <img src={mark} alt="" width={36} height={36} className="size-9 flex-none object-contain" />
      <span className="whitespace-nowrap">Edubito</span>
    </Link>
  );
}
