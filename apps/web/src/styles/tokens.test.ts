import css from './index.css?raw';

const token = (name: string) => {
  const hex = new RegExp(`--color-${name}: (#[0-9a-f]{6});`).exec(css)?.[1];
  if (!hex) throw new Error(`No token --color-${name}`);
  return hex;
};
const luminance = (hex: string) => {
  const [r = 0, g = 0, b = 0] = [1, 3, 5].map((i) => {
    const c = Number.parseInt(hex.slice(i, i + 2), 16) / 255;
    return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
};
const contrast = (a: string, b: string) => {
  const [hi = 0, lo = 0] = [luminance(token(a)), luminance(token(b))].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
};

describe('colour tokens', () => {
  const pairs: [string, string[]][] = [
    ['ink', ['surface', 'bg', 'surface-2']],
    ['ink-2', ['surface', 'bg', 'surface-2']],
    ['muted', ['surface', 'bg', 'surface-2']],
    ['subtle', ['surface', 'bg', 'surface-2']],
    ['primary', ['surface', 'bg', 'primary-soft']],
    ['primary-ink', ['surface', 'primary-soft']],
    ['info', ['surface']],
    ['info-ink', ['info-soft']],
    ['premium', ['surface']],
    ['premium-ink', ['premium-soft']],
    ['success-ink', ['surface', 'success-soft']],
    ['danger-ink', ['surface', 'danger-soft']],
    ['warning-ink', ['surface', 'warning-soft']],
  ];
  it.each(pairs.flatMap(([text, fills]) => fills.map((fill) => [text, fill] as const)))(
    '%s text on %s keeps 4.5:1',
    (text, fill) => {
      expect(contrast(text, fill)).toBeGreaterThanOrEqual(4.5);
    },
  );
});
