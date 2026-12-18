import { formatDate, parseDate, todayInIst } from '@labos/i18n';
import { Button, Field, Input } from '@labos/ui';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';

/** The longest period the server reports on: a year, leap day included. */
const MAX_DAYS = 366;
const DAY_MS = 24 * 60 * 60 * 1000;

/** Days in India, as ISO dates, both included. */
export interface Period {
  from: string;
  until: string;
}

/** The last [count] days, today included. */
export function lastDays(count: number): Period {
  const until = todayInIst();
  return { from: addDays(until, 1 - count), until };
}

interface PeriodProblems {
  from?: string;
  until?: string;
}

interface PeriodFormProps {
  period: Period;
  onChange: (period: Period) => void;
  /** The most days the server takes, when fewer than a year. */
  maxDays?: number;
}

/**
 * The days a report covers, typed as DD-MM-YYYY: checked as the server checks them, so a period
 * that ends before it starts, or is longer than the server takes, is caught at its field.
 */
export function PeriodForm({ period, onChange, maxDays = MAX_DAYS }: PeriodFormProps) {
  const { t } = useTranslation('common');
  const id = useId();
  const [from, setFrom] = useState(formatDate(period.from));
  const [until, setUntil] = useState(formatDate(period.until));
  const [problems, setProblems] = useState<PeriodProblems>({});
  const fromInput = useRef<HTMLInputElement>(null);
  const untilInput = useRef<HTMLInputElement>(null);

  const submit = () => {
    const fromDate = parseDate(from);
    const untilDate = parseDate(until);
    const found: PeriodProblems = {
      ...(fromDate === undefined ? { from: t('period.dateInvalid') } : {}),
      ...(untilDate === undefined
        ? { until: t('period.dateInvalid') }
        : fromDate === undefined
          ? {}
          : untilDate < fromDate
            ? { until: t('period.untilBeforeFrom') }
            : daysIn({ from: fromDate, until: untilDate }) > maxDays
              ? { until: maxDays === MAX_DAYS ? t('period.tooLong') : t('period.tooManyDays', { days: maxDays }) }
              : {}),
    };
    setProblems(found);
    if (found.from !== undefined) fromInput.current?.focus();
    else if (found.until !== undefined) untilInput.current?.focus();
    else if (fromDate !== undefined && untilDate !== undefined) onChange({ from: fromDate, until: untilDate });
  };

  return (
    <form
      noValidate
      aria-label={t('period.label')}
      className="flex flex-wrap items-end gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      <Field id={`${id}-from`} label={t('period.from')} hint={t('period.dateHint')} error={problems.from}>
        {(control) => (
          <Input
            {...control}
            ref={fromInput}
            inputMode="numeric"
            className="max-w-40"
            value={from}
            onChange={(event) => {
              setFrom(event.target.value);
            }}
          />
        )}
      </Field>
      <Field id={`${id}-until`} label={t('period.until')} hint={t('period.dateHint')} error={problems.until}>
        {(control) => (
          <Input
            {...control}
            ref={untilInput}
            inputMode="numeric"
            className="max-w-40"
            value={until}
            onChange={(event) => {
              setUntil(event.target.value);
            }}
          />
        )}
      </Field>
      <Button type="submit" variant="secondary">
        {t('period.show')}
      </Button>
    </form>
  );
}

/** The days in [period], both ends included. */
function daysIn(period: Period): number {
  return Math.round((Date.parse(period.until) - Date.parse(period.from)) / DAY_MS) + 1;
}

function addDays(isoDate: string, days: number): string {
  return new Date(Date.parse(isoDate) + days * DAY_MS).toISOString().slice(0, 10);
}
