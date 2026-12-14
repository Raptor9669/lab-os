import { parseDateTime } from '@labos/i18n';
import { Field, Input } from '@labos/ui';
import type { Ref } from 'react';
import { useTranslation } from 'react-i18next';

interface TimeFieldProps {
  id: string;
  label: string;
  value: string;
  onChange: (value: string) => void;
  error: string | undefined;
  required?: boolean;
  inputRef?: Ref<HTMLInputElement>;
}

/** A time in India, typed as DD-MM-YYYY HH:MM, as dates are typed everywhere else (guide §9.3). */
export function TimeField({ id, label, value, onChange, error, required = false, inputRef }: TimeFieldProps) {
  const { t } = useTranslation('consent');
  return (
    <Field id={id} label={label} hint={t('breaches.time.hint')} error={error} required={required}>
      {(control) => (
        <Input
          {...control}
          ref={inputRef}
          inputMode="numeric"
          autoComplete="off"
          className="max-w-56"
          value={value}
          onChange={(event) => {
            onChange(event.target.value);
          }}
        />
      )}
    </Field>
  );
}

/** What is wrong with [typed] as a time no later than [now]: nothing typed, not a time, or in the future. */
export function timeProblem(
  typed: string,
  now: Date,
  required: boolean,
): 'required' | 'invalid' | 'future' | undefined {
  if (typed.trim() === '') return required ? 'required' : undefined;
  const instant = parseDateTime(typed);
  if (instant === undefined) return 'invalid';
  return new Date(instant).getTime() > now.getTime() + CLOCK_SKEW_MS ? 'future' : undefined;
}

/** How far ahead of the browser's clock a time may be typed: a minute, for the time it takes to type. */
const CLOCK_SKEW_MS = 60_000;
