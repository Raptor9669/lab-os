import type { NewPrice } from '@labos/api-client/pricing';
import { parseDate, parseRupees } from '@labos/i18n';
import { z } from 'zod';

/** The most a price can be: ₹10,00,000 (server: PriceRules). */
export const MAX_PAISE = 100_000_000;

export type PriceTiming = 'now' | 'day';

/** The price form as typed: rupees, and a DD-MM-YYYY day when it starts later. */
export interface PriceValues {
  amount: string;
  timing: PriceTiming;
  day: string;
}

export const emptyPrice: PriceValues = { amount: '', timing: 'now', day: '' };

/** The price to set, for the test the form is for. */
export type PriceChange = Omit<NewPrice, 'testId'>;

const validationKeys = [
  'amountRequired',
  'amountInvalid',
  'amountTooHigh',
  'dayInvalid',
  'dayPast',
  'dayTooFar',
] as const;
export type PriceValidationKey = (typeof validationKeys)[number];

export function isPriceValidationKey(value: string): value is PriceValidationKey {
  return validationKeys.some((key) => key === value);
}

/** The same day a year after an ISO date, as the server's limit for a price's start. */
function aYearAfter(isoDate: string): string {
  return `${String(Number(isoDate.slice(0, 4)) + 1)}${isoDate.slice(4)}`;
}

/**
 * Checks the price form, given today's date in India, and turns it into the price to set: whole
 * paise, from now or from the start of a later day, within a year.
 */
export function priceSchema(today: string) {
  return z
    .object({ amount: z.string(), timing: z.enum(['now', 'day']), day: z.string() })
    .superRefine((values, context) => {
      const issue = (path: keyof PriceValues, message: PriceValidationKey) => {
        context.addIssue({ code: 'custom', path: [path], message });
      };
      const paise = parseRupees(values.amount);
      if (values.amount.trim() === '') issue('amount', 'amountRequired');
      else if (paise === undefined) issue('amount', 'amountInvalid');
      else if (paise > MAX_PAISE) issue('amount', 'amountTooHigh');
      if (values.timing === 'now') return;
      const day = parseDate(values.day);
      if (day === undefined) issue('day', 'dayInvalid');
      else if (day <= today) issue('day', 'dayPast');
      else if (day > aYearAfter(today)) issue('day', 'dayTooFar');
    })
    .transform((values): PriceChange => {
      const amountPaise = parseRupees(values.amount) ?? 0;
      const day = values.timing === 'day' ? parseDate(values.day) : undefined;
      return day === undefined ? { amountPaise } : { amountPaise, effectiveOn: day };
    });
}

/** The withdrawal form as typed: now, or a DD-MM-YYYY day. */
export interface WithdrawalValues {
  timing: PriceTiming;
  day: string;
}

export const emptyWithdrawal: WithdrawalValues = { timing: 'now', day: '' };

/** When a test comes off a card: now, or from the start of a later day, given as an ISO date. */
export interface WithdrawalChange {
  effectiveOn?: string;
}

/** Checks when a test comes off a card, given today's date in India: now, or a later day within a year. */
export function withdrawalSchema(today: string) {
  return z
    .object({ timing: z.enum(['now', 'day']), day: z.string() })
    .superRefine((values, context) => {
      if (values.timing === 'now') return;
      const day = parseDate(values.day);
      const message: PriceValidationKey | undefined =
        day === undefined ? 'dayInvalid' : day <= today ? 'dayPast' : day > aYearAfter(today) ? 'dayTooFar' : undefined;
      if (message !== undefined) context.addIssue({ code: 'custom', path: ['day'], message });
    })
    .transform((values): WithdrawalChange => {
      const day = values.timing === 'day' ? parseDate(values.day) : undefined;
      return day === undefined ? {} : { effectiveOn: day };
    });
}
