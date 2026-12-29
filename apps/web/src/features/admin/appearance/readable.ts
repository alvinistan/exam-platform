import { contrast, isHex, MIN_CONTRAST } from '@/features/appearance/theme';

/** White text reads well on this colour, or there is none and the site makes its own. */
export const readableOrAuto = (color: string | null) =>
  color === null || (isHex(color) && contrast(color, '#ffffff') >= MIN_CONTRAST);
