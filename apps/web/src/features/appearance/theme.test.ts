import css from '@/styles/index.css?raw';
import { applyTheme, cachedAppearance, contrast, DEFAULT_APPEARANCE, GRADIENTS, MIN_CONTRAST, palette, PRESETS, rememberAppearance, themeVars } from './theme';

afterEach(() => {
  applyTheme(DEFAULT_APPEARANCE);
  localStorage.clear();
});

describe('theme colours', () => {
  // the presets, and awkward colours an administrator could still save
  it.each([...PRESETS.map((p) => p.color), '#b45309', '#c2185b', '#000000', '#767600', '#0b7285'].filter((c) => contrast(c, '#ffffff') >= MIN_CONTRAST))(
    '%s keeps every text pair at 4.5:1',
    (color) => {
      const p = palette(color);
      const of = (name: string) => p[`--color-${name}`] ?? '';
      const pairs: [string, string][] = [
        ['#ffffff', of('primary')],
        ['#ffffff', of('primary-hover')],
        [of('primary'), of('bg')],
        [of('primary-ink'), of('primary-soft')],
        ['#163047', of('surface-2')],
        ['#526479', of('surface-2')],
        ['#526479', of('bg')],
        ['#5b6c80', of('surface-2')],
      ];
      for (const [text, fill] of pairs) expect(contrast(text, fill), `${text} on ${fill}`).toBeGreaterThanOrEqual(4.5);
    },
  );
  it('offers only presets the server accepts', () => {
    for (const p of PRESETS) expect(contrast(p.color, '#ffffff')).toBeGreaterThanOrEqual(MIN_CONTRAST);
  });
  it('derives the stylesheet’s own colours from the default colour, so the two can’t drift apart', () => {
    for (const [name, value] of Object.entries(palette(DEFAULT_APPEARANCE.primaryColor))) expect(css, name).toContain(`${name}: ${value};`);
  });
  it('keeps small text readable on the strongest tint, whatever the colour', () => {
    for (const color of [...PRESETS.map((p) => p.color), ...GRADIENTS.flatMap((g) => [g.from, g.to]), '#000000']) {
      const page = themeVars({ ...DEFAULT_APPEARANCE, homeColor: color, homeTint: 12 })['--home-page'] ?? '';
      for (const fill of page.match(/#[0-9a-f]{6}/g) ?? []) expect(contrast('#526479', fill), `${color} → ${fill}`).toBeGreaterThanOrEqual(4.5);
    }
  });
  it('changes nothing for the defaults, and never the colours of right and wrong', () => {
    expect(themeVars(DEFAULT_APPEARANCE)).toEqual({});
    expect(Object.keys(palette('#0b3efb')).join()).not.toMatch(/success|danger|warning/);
  });
});

describe('applying it', () => {
  it('sets the page’s tokens and takes them off again', () => {
    const style = document.documentElement.style;
    applyTheme({ ...DEFAULT_APPEARANCE, primaryColor: '#176b61', buttonShape: 'PILL', pageWidth: 'WIDE' });
    expect(style.getPropertyValue('--color-primary')).toBe('#176b61');
    expect(style.getPropertyValue('--radius-button')).toBe('999px');
    expect(style.getPropertyValue('--container-page')).toBe('1440px');
    applyTheme(DEFAULT_APPEARANCE);
    expect(style.getPropertyValue('--color-primary')).toBe('');
    expect(style.getPropertyValue('--radius-button')).toBe('');
  });
  it('remembers the last one, and ignores a broken memory', () => {
    rememberAppearance({ ...DEFAULT_APPEARANCE, primaryColor: '#1e3a8a' });
    expect(cachedAppearance()?.primaryColor).toBe('#1e3a8a');
    localStorage.setItem('edubito.appearance', '{"primaryColor":"red;}"}');
    expect(cachedAppearance()).toBeUndefined();
    localStorage.setItem('edubito.appearance', 'nonsense');
    expect(cachedAppearance()).toBeUndefined();
  });
});
