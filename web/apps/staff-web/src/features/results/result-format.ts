import type { Age } from '@labos/api-client/identity';
import type { Flag, RangeUsed, TestResultStatus, TestResultSummary } from '@labos/api-client/results';
import { todayInIst } from '@labos/i18n';
import type { BadgeProps } from '@labos/ui';
import { ageOn } from '../visits/visit-format';

type Tone = NonNullable<BadgeProps['tone']>;

/** How each flag reads at a glance: a value out of range stands out, one the bench can't judge warns. */
export const FLAG_TONES: Record<Flag, Tone> = {
  normal: 'neutral',
  low: 'danger',
  high: 'danger',
  'critical-low': 'danger',
  'critical-high': 'danger',
  'no-range': 'warning',
  'not-numeric': 'warning',
  'unit-mismatch': 'danger',
  'unit-missing': 'danger',
  abnormal: 'danger',
  'not-in-list': 'danger',
  'not-measurable': 'warning',
  impossible: 'danger',
};

export const STATUS_TONES: Record<TestResultStatus, Tone> = {
  'in-process': 'neutral',
  'to-validate': 'info',
  validated: 'success',
  cancelled: 'neutral',
  'sample-rejected': 'neutral',
};

const DAY_MS = 86_400_000;

/**
 * The patient's age on the day the sample was collected, which chose the ranges: the server sends it
 * in days, and the lab reads it in years, months or days.
 */
export function ageAtCollection(test: Pick<TestResultSummary, 'collectedAt' | 'patientAgeDays'>): Age {
  const collected = todayInIst(new Date(test.collectedAt));
  const [year, month, day] = collected.split('-').map(Number) as [number, number, number];
  const birth = new Date(Date.UTC(year, month - 1, day) - test.patientAgeDays * DAY_MS).toISOString().slice(0, 10);
  return ageOn(birth, collected);
}

/** A range as the lab writes it: 12.0–15.5, or one side of it, such as < 5.0 or > 40. */
export function formatRange(range: RangeUsed | undefined): string | undefined {
  if (range === undefined) return undefined;
  const { low, high } = range;
  if (low !== undefined && high !== undefined) return `${low}–${high}`;
  if (high !== undefined) return `≤ ${high}`;
  if (low !== undefined) return `≥ ${low}`;
  return undefined;
}
