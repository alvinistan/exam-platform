import { useId } from 'react';
import { Check } from 'lucide-react';
import { TextField } from '@/components/ui';
import { GRADIENTS, gradientCss, isHex, type Appearance } from '@/features/appearance/theme';
import { Choice } from './Choice';
import { readableOrAuto } from './readable';

type Props = { draft: Appearance; set: (change: Partial<Appearance>) => void };

/** The home page's background: automatic from the main colour, a ready-made gradient, or two colours of one's own. */
export function HomeColours({ draft, set }: Props) {
  const automatic = draft.homeColor === null && draft.homeColorEnd === null;
  const from = draft.homeColor ?? draft.primaryColor;
  const same = (a: string | null, b: string) => a?.toLowerCase() === b;
  const card =
    'relative flex h-20 cursor-pointer items-end rounded-md p-2.5 text-left text-[14.5px] font-semibold text-white home-hero ' +
    'aria-pressed:ring-2 aria-pressed:ring-ink aria-pressed:ring-offset-2';
  const chosen = <Check aria-hidden="true" className="absolute top-2 right-2 size-5" />;
  return (
    <div className="flex flex-col gap-5">
      <div>
        <p id="gradient-label" className="font-semibold">
          Background gradient
        </p>
        <p className="mb-3 text-[14.5px] text-muted">For the large bands on the home page. Buttons and links keep the main colour.</p>
        <div role="group" aria-labelledby="gradient-label" className="grid grid-cols-2 gap-3 sm:grid-cols-3">
          <button
            type="button"
            aria-pressed={automatic}
            onClick={() => set({ homeColor: null, homeColorEnd: null })}
            style={{ background: `linear-gradient(135deg, ${isHex(draft.primaryColor) ? draft.primaryColor : '#0b6e4f'}, #04140e)` }}
            className={card}
          >
            Follow the main colour
            {automatic && chosen}
          </button>
          {GRADIENTS.map((g) => {
            const on = same(draft.homeColor, g.from) && same(draft.homeColorEnd, g.to);
            return (
              <button
                key={g.name}
                type="button"
                aria-pressed={on}
                onClick={() => set({ homeColor: g.from, homeColorEnd: g.to })}
                style={{ background: gradientCss(g.from, g.to, draft.homeGradient) }}
                className={card}
              >
                {g.name}
                {on && chosen}
              </button>
            );
          })}
        </div>
      </div>
      <fieldset className="flex flex-wrap gap-x-8 gap-y-4">
        <legend className="mb-2 text-sm font-semibold">Your own colours</legend>
        <ColourBox label="First colour" value={from} onChange={(homeColor) => set({ homeColor })} />
        <ColourBox
          label="Second colour"
          value={draft.homeColorEnd ?? from}
          onChange={(homeColorEnd) => set({ homeColor: from, homeColorEnd })}
        />
      </fieldset>
      {draft.homeColorEnd !== null && (
        <Choice
          label="Direction"
          value={draft.homeGradient}
          onChange={(homeGradient) => set({ homeGradient })}
          options={[
            ['DIAGONAL', 'Diagonal'],
            ['DOWN', 'Top to bottom'],
            ['ACROSS', 'Left to right'],
            ['GLOW', 'Glow'],
          ]}
        />
      )}
      <Level
        label="Darkness of the bands"
        help="More makes the colours deeper. They can’t be made paler than the colours chosen above, or the white text would fade."
        max={60}
        step={5}
        value={draft.homeDarkness}
        onChange={(homeDarkness) => set({ homeDarkness })}
      />
      <Level
        label="Tint behind the rest of the page"
        help="A pale version of the same colours. 0 is the plain background."
        max={12}
        step={1}
        value={draft.homeTint}
        onChange={(homeTint) => set({ homeTint })}
      />
    </div>
  );
}

function ColourBox({ label, value, onChange }: { label: string; value: string; onChange: (value: string) => void }) {
  return (
    <div className="flex items-end gap-2.5">
      <input
        type="color"
        aria-label={`Pick the ${label.toLowerCase()}`}
        value={isHex(value) ? value.toLowerCase() : '#000000'}
        onChange={(e) => onChange(e.target.value)}
        className="h-11 w-14 cursor-pointer rounded-md border border-border-strong bg-surface p-1"
      />
      <div className="w-40">
        <TextField
          label={label}
          value={value}
          maxLength={7}
          spellCheck={false}
          error={readableOrAuto(value) ? undefined : 'Too light for white text.'}
          onChange={(e) => onChange(e.target.value.trim())}
        />
      </div>
    </div>
  );
}

function Level(props: { label: string; help: string; max: number; step: number; value: number; onChange: (value: number) => void }) {
  const id = useId();
  return (
    <div className="flex max-w-md flex-col gap-1.5">
      <div className="flex items-baseline justify-between gap-4">
        <label htmlFor={id} className="text-sm font-semibold">
          {props.label}
        </label>
        <output htmlFor={id} className="text-sm font-semibold tabular-nums">
          {props.value}%
        </output>
      </div>
      <input
        id={id}
        type="range"
        min={0}
        max={props.max}
        step={props.step}
        value={props.value}
        aria-valuetext={`${props.value}%`}
        aria-describedby={`${id}-help`}
        onChange={(e) => props.onChange(Number(e.target.value))}
        className="h-11 w-full cursor-pointer accent-primary"
      />
      <p id={`${id}-help`} className="text-[14px] text-muted">
        {props.help}
      </p>
    </div>
  );
}
