import { useId } from 'react';

/** A few options as buttons, one chosen. */
export function Choice<T extends string>(props: {
  label: string;
  value: T;
  options: readonly (readonly [T, string])[];
  onChange: (value: T) => void;
}) {
  const name = useId();
  return (
    <fieldset>
      <legend className="mb-2 text-sm font-semibold">{props.label}</legend>
      <div className="flex flex-wrap gap-2.5">
        {props.options.map(([value, text]) => (
          <label
            key={value}
            className="flex min-h-11 cursor-pointer items-center gap-2 rounded-md border border-border-strong px-3.5 py-2 text-[14.5px] font-medium has-checked:border-primary has-checked:bg-primary-soft has-checked:font-semibold has-checked:text-primary-ink"
          >
            <input
              type="radio"
              name={name}
              checked={props.value === value}
              onChange={() => props.onChange(value)}
              className="size-4 accent-primary"
            />
            {text}
          </label>
        ))}
      </div>
    </fieldset>
  );
}
