import type { NewDiscount } from '@labos/api-client/billing';
import { parseRupees } from '@labos/i18n';

/** How the desk gives a discount: a percent of the visit's total, or an amount in rupees. */
export type DiscountKind = 'percent' | 'amount';

/** The discount form as typed. */
export interface DiscountValues {
  kind: DiscountKind;
  value: string;
  reason: string;
}

export type DiscountProblem =
  | 'percentRequired'
  | 'percentInvalid'
  | 'amountRequired'
  | 'amountInvalid'
  | 'amountMoreThanTotal'
  | 'tooSmall'
  | 'reasonRequired'
  | 'reasonTooLong';

export type DiscountField = 'value' | 'reason';

/** The longest reason or note the server keeps (server: DiscountTerms). */
export const MAX_NOTE = 200;

const PERCENT = /^\d{1,3}$/;

/**
 * What [percent] takes off [subtotalPaise], as the server works it out (DiscountTerms): the total
 * left is rounded up to the whole rupee, so the discount is never more than asked.
 */
export function percentOf(subtotalPaise: number, percent: number): number {
  const asked = Math.floor((subtotalPaise * percent) / 100);
  const total = Math.ceil((subtotalPaise - asked) / 100) * 100;
  return Math.max(subtotalPaise - total, 0);
}

/**
 * [values] as the server takes them for [visitId], whose total is [subtotalPaise]; or the first
 * problem with each field. A percent is worked out as the server does it.
 */
export function toNewDiscount(
  visitId: string,
  values: DiscountValues,
  subtotalPaise: number,
): { data: NewDiscount } | { problems: Partial<Record<DiscountField, DiscountProblem>> } {
  const problems: Partial<Record<DiscountField, DiscountProblem>> = {};
  const value = values.value.trim();
  const reason = values.reason.trim();
  let amount: { percent: number } | { amountPaise: number } | undefined;
  if (values.kind === 'percent') {
    const percent = Number(value);
    if (value === '') problems.value = 'percentRequired';
    else if (!PERCENT.test(value) || percent < 1 || percent > 100) problems.value = 'percentInvalid';
    else if (percentOf(subtotalPaise, percent) < 1) problems.value = 'tooSmall';
    else amount = { percent };
  } else {
    const paise = parseRupees(value);
    if (value === '') problems.value = 'amountRequired';
    else if (paise === undefined) problems.value = 'amountInvalid';
    else if (paise < 1) problems.value = 'tooSmall';
    else if (paise > subtotalPaise) problems.value = 'amountMoreThanTotal';
    else amount = { amountPaise: paise };
  }
  if (reason === '') problems.reason = 'reasonRequired';
  else if (reason.length > MAX_NOTE) problems.reason = 'reasonTooLong';
  if (amount === undefined || problems.reason !== undefined) return { problems };
  return { data: { visitId, reason, ...amount } };
}

/** The form's field and problem for an error the server named; null for one the form can't place. */
export function serverDiscountProblem(
  field: string,
  code: string,
): { field: DiscountField; problem: DiscountProblem } | null {
  if (field === 'reason') return { field: 'reason', problem: code === 'TooLong' ? 'reasonTooLong' : 'reasonRequired' };
  if (code === 'MoreThanTotal') return { field: 'value', problem: 'amountMoreThanTotal' };
  if (code === 'TooSmall') return { field: 'value', problem: 'tooSmall' };
  return null;
}
