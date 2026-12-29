/** How the site looks (contracts/openapi/catalog-service.yaml → Appearance); set in Admin → Appearance. */
export interface Appearance {
  /** `#rrggbb`: buttons, links and highlights. */
  primaryColor: string;
  buttonShape: 'SQUARE' | 'ROUNDED' | 'PILL';
  pageWidth: 'STANDARD' | 'WIDE';
  chapterLayout: 'LIST' | 'CARDS';
  homeLayout: 'SPLIT' | 'CENTERED';
  logoKey: string | null;
  /** A signed link, or null for the built-in Edubito symbol. */
  logoUrl: string | null;
  /** The word "Edubito" beside the logo. */
  showName: boolean;
  /** The home page's bands; null follows the main colour. */
  homeColor: string | null;
  /** Where the bands' gradient ends; null for the automatic one. */
  homeColorEnd: string | null;
  homeGradient: 'DIAGONAL' | 'DOWN' | 'ACROSS' | 'GLOW';
  /** Per cent of black mixed into the bands, 0 to 60. */
  homeDarkness: number;
  /** Per cent of the same colours behind the rest of the home page, 0 to 12: more would make small text hard to read. */
  homeTint: number;
  /** Real students taught before the site had accounts; the home page adds them to the accounts. */
  earlierStudents: number;
  version: number;
}

export const DEFAULT_APPEARANCE: Appearance = {
  primaryColor: '#0b6e4f',
  buttonShape: 'ROUNDED',
  pageWidth: 'STANDARD',
  chapterLayout: 'LIST',
  homeLayout: 'SPLIT',
  logoKey: null,
  logoUrl: null,
  showName: true,
  homeColor: null,
  homeColorEnd: null,
  homeGradient: 'DIAGONAL',
  homeDarkness: 0,
  homeTint: 0,
  earlierStudents: 0,
  version: 0,
};

/** Ready-made colours. All read well under white text, and stay clear of the red and amber of answers. The greens are the
 * owner's choice (30 Dec 2026); a right answer always has a tick and the word beside its green. */
export const PRESETS: readonly { name: string; color: string }[] = [
  { name: 'Emerald', color: '#0b6e4f' },
  { name: 'Forest green', color: '#166534' },
  { name: 'Classic blue', color: '#0b3efb' },
  { name: 'Logo blue', color: '#0a52d6' },
  { name: 'Navy', color: '#1e3a8a' },
  { name: 'Violet', color: '#6432d9' },
  { name: 'Plum', color: '#86256f' },
  { name: 'Academic teal', color: '#176b61' },
];

/** Ready-made home page gradients; white text reads well on both ends, so also on everything between. */
export const GRADIENTS: readonly { name: string; from: string; to: string }[] = [
  { name: 'Emerald', from: '#047857', to: '#064e3b' },
  { name: 'Fresh green', from: '#15803d', to: '#065f46' },
  { name: 'Deep ocean', from: '#0b3efb', to: '#061a6b' },
  { name: 'Blue to violet', from: '#0a52d6', to: '#6432d9' },
  { name: 'Night sky', from: '#1e3a8a', to: '#4c1d95' },
  { name: 'Violet dusk', from: '#5b21b6', to: '#9d174d' },
  { name: 'Plum sunset', from: '#86256f', to: '#b4341f' },
  { name: 'Lagoon', from: '#176b61', to: '#0a52d6' },
  { name: 'Forest', from: '#14532d', to: '#176b61' },
  { name: 'Graphite', from: '#1f2937', to: '#475569' },
];

/** The CSS background of a two-colour gradient. */
export function gradientCss(from: string, to: string, shape: Appearance['homeGradient']): string {
  if (shape === 'GLOW') return `radial-gradient(90rem 45rem at 80% 0%, ${to}, ${from} 75%)`;
  return `linear-gradient(${{ DIAGONAL: '135deg', DOWN: '180deg', ACROSS: '90deg' }[shape]}, ${from}, ${to})`;
}

type HomeColours = Pick<Appearance, 'primaryColor' | 'homeColor' | 'homeColorEnd' | 'homeGradient' | 'homeDarkness' | 'homeTint'>;

/** The home page's own tokens; the automatic look is in styles/index.css (.home-hero). */
function homeVars(a: HomeColours): Record<string, string> {
  const main = a.homeColor && isHex(a.homeColor) ? a.homeColor : a.primaryColor;
  if (!isHex(main)) return {};
  const end = a.homeColorEnd && isHex(a.homeColorEnd) ? a.homeColorEnd : null;
  const dark = (hex: string) => (a.homeDarkness > 0 ? mix(hex, '#000000', a.homeDarkness / 100) : hex);
  const pale = (hex: string, share: number) => mix('#ffffff', hex, (a.homeTint / 100) * share);
  return {
    ...(a.homeColor || a.homeDarkness > 0 ? { '--home-color': dark(main) } : {}),
    ...(end ? { '--home-band': gradientCss(dark(main), dark(end), a.homeGradient) } : {}),
    ...(a.homeTint > 0
      ? { '--home-page': `linear-gradient(180deg, ${pale(main, 1)}, ${pale(end ?? main, 0.5)} 50%, ${pale(end ?? main, 1)})` }
      : {}),
  };
}

/** The server refuses less: button text is white, and links also sit on the tinted page. */
export const MIN_CONTRAST = 5;

export const isHex = (value: string) => /^#[0-9a-f]{6}$/i.test(value);

const channels = (hex: string) => [1, 3, 5].map((i) => Number.parseInt(hex.slice(i, i + 2), 16));

function luminance(hex: string): number {
  const [r = 0, g = 0, b = 0] = channels(hex).map((v) => {
    const c = v / 255;
    return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

/** WCAG 2 contrast ratio of two `#rrggbb` colours. */
export function contrast(a: string, b: string): number {
  const [hi = 0, lo = 0] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
}

/** `amount` (0–1) of `top` over `base`. */
function mix(base: string, top: string, amount: number): string {
  const t = channels(top);
  return `#${channels(base)
    .map((v, i) => Math.round(v + ((t[i] ?? v) - v) * amount).toString(16).padStart(2, '0'))
    .join('')}`;
}

/** The colours that follow from the main one. Green, red and amber never change: they mean right, wrong and careful. */
export function palette(primary: string): Record<string, string> {
  return {
    '--color-primary': primary,
    '--color-primary-hover': mix(primary, '#000000', 0.2),
    '--color-primary-soft': mix('#ffffff', primary, 0.1),
    '--color-primary-ink': mix(primary, '#000000', 0.2),
    '--color-bg': mix('#f6f7f9', primary, 0.012),
    '--color-surface-2': mix('#eff1f5', primary, 0.02),
    '--color-border': mix('#dfe3e9', primary, 0.03),
    '--color-border-strong': mix('#c3cad4', primary, 0.04),
  };
}

const RADIUS = { SQUARE: '4px', ROUNDED: '10px', PILL: '999px' } as const;
const WIDTH = { STANDARD: '1200px', WIDE: '1440px' } as const;

/** The design tokens this appearance changes; whatever is left out keeps its value from styles/index.css. */
export function themeVars(a: Pick<Appearance, 'buttonShape' | 'pageWidth'> & HomeColours): Record<string, string> {
  const color = a.primaryColor.toLowerCase();
  return {
    ...(color !== DEFAULT_APPEARANCE.primaryColor && isHex(color) ? palette(color) : {}),
    ...(a.buttonShape !== DEFAULT_APPEARANCE.buttonShape ? { '--radius-button': RADIUS[a.buttonShape] } : {}),
    ...(a.pageWidth !== DEFAULT_APPEARANCE.pageWidth ? { '--container-page': WIDTH[a.pageWidth] } : {}),
    ...homeVars(a),
  };
}

const MANAGED = [...Object.keys(palette('#000000')), '--radius-button', '--container-page', '--home-color', '--home-band', '--home-page'];

/** Puts the appearance on the whole page. */
export function applyTheme(a: Appearance): void {
  const root = document.documentElement;
  const vars = themeVars(a);
  for (const name of MANAGED) {
    const value = vars[name];
    if (value === undefined) root.style.removeProperty(name);
    else root.style.setProperty(name, value);
  }
  document.querySelector('meta[name="theme-color"]')?.setAttribute('content', a.primaryColor);
  document.querySelector('link[rel="icon"]')?.setAttribute('href', a.logoUrl ?? '/favicon.png');
}

const CACHE_KEY = 'edubito.appearance';

/** The last appearance this browser saw, so a page doesn't start in the default colours and then change. */
export function cachedAppearance(): Appearance | undefined {
  try {
    const value = JSON.parse(localStorage.getItem(CACHE_KEY) ?? 'null') as Partial<Appearance> | null;
    if (!value || typeof value.primaryColor !== 'string' || !isHex(value.primaryColor)) return undefined;
    return { ...DEFAULT_APPEARANCE, ...value };
  } catch {
    return undefined; // storage off or unreadable: start from the defaults
  }
}

export function rememberAppearance(a: Appearance): void {
  try {
    localStorage.setItem(CACHE_KEY, JSON.stringify(a));
  } catch {
    // storage off: the next page just starts from the defaults
  }
}
