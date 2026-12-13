import type { ReactNode, Ref } from 'react';
import { cn } from '../cn';

export interface Choice<T extends string> {
  value: T;
  label: ReactNode;
}

export interface ChoiceGroupProps<T extends string> {
  name: string;
  legend: ReactNode;
  choices: readonly Choice<T>[];
  value: T | undefined;
  onChange: (value: T) => void;
  error?: ReactNode;
  required?: boolean;
  disabled?: boolean;
  className?: string;
  /** Receives the first choice, for a form to focus when the group is invalid. */
  inputRef?: Ref<HTMLInputElement>;
}

/**
 * Side-by-side choices for a few options, such as sex. They are native radio buttons, so arrow
 * keys move between them and Tab moves past the group.
 */
export function ChoiceGroup<T extends string>({
  name,
  legend,
  choices,
  value,
  onChange,
  error,
  required = false,
  disabled = false,
  className,
  inputRef,
}: ChoiceGroupProps<T>) {
  const errorId = error === undefined ? undefined : `${name}-error`;
  return (
    <fieldset className={cn('flex flex-col gap-1.5', className)} aria-describedby={errorId} disabled={disabled}>
      <legend className="mb-1.5 text-sm font-medium">{legend}</legend>
      <div
        className={cn(
          'inline-flex w-fit overflow-hidden rounded-md border border-input bg-surface',
          error !== undefined && 'border-danger',
        )}
      >
        {choices.map((choice, index) => (
          <label
            key={choice.value}
            className={cn(
              'relative cursor-pointer border-r border-input px-4 py-2 text-sm last:border-r-0',
              'has-checked:bg-primary has-checked:text-primary-foreground',
              'has-focus-visible:outline-2 has-focus-visible:-outline-offset-2 has-focus-visible:outline-ring',
              'has-disabled:cursor-not-allowed has-disabled:opacity-60',
            )}
          >
            <input
              ref={index === 0 ? inputRef : undefined}
              type="radio"
              className="sr-only"
              name={name}
              value={choice.value}
              required={required}
              checked={value === choice.value}
              onChange={() => {
                onChange(choice.value);
              }}
            />
            {choice.label}
          </label>
        ))}
      </div>
      {error === undefined ? null : (
        <p id={errorId} className="text-sm font-medium text-danger">
          {error}
        </p>
      )}
    </fieldset>
  );
}
