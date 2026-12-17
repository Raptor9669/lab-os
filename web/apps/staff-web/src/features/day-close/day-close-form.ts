import type { DayTakings, NewDayClose } from '@labos/api-client/billing';
import { parseRupees } from '@labos/i18n';
import { z } from 'zod';

/** A reason for a difference: at most this many characters (server: DayCloseTerms). */
export const MAX_CLOSE_REASON = 200;

/** The close as typed: the cash in the drawer and the UPI the lab's UPI app shows, in rupees, and why they differ. */
export interface DayCloseValues {
  cash: string;
  upi: string;
  reason: string;
}

const validationKeys = [
  'cashRequired',
  'cashInvalid',
  'upiRequired',
  'upiInvalid',
  'reasonRequired',
  'reasonTooLong',
] as const;
export type DayCloseValidationKey = (typeof validationKeys)[number];

export function isDayCloseValidationKey(value: string): value is DayCloseValidationKey {
  return validationKeys.some((key) => key === value);
}

/** The form's field and message for an error the server named; null for one it can't place. */
export function serverDayCloseError(
  field: string,
  code: string,
): { field: 'reason'; message: DayCloseValidationKey } | null {
  if (field === 'reason' && code === 'Required') return { field: 'reason', message: 'reasonRequired' };
  if (field === 'reason' && code === 'Size') return { field: 'reason', message: 'reasonTooLong' };
  return null;
}

/** Counted less expected, in paise, for cash and for UPI; undefined for an amount not yet typed as one. */
export function differences(
  values: Pick<DayCloseValues, 'cash' | 'upi'>,
  takings: Pick<DayTakings, 'expectedCashPaise' | 'expectedUpiPaise'>,
): { cash: number | undefined; upi: number | undefined } {
  const cash = parseRupees(values.cash);
  const upi = parseRupees(values.upi);
  return {
    cash: cash === undefined ? undefined : cash - takings.expectedCashPaise,
    upi: upi === undefined ? undefined : upi - takings.expectedUpiPaise,
  };
}

/** Whether what was counted differs from what [takings] expect, so the close needs a reason. */
export function differs(values: Pick<DayCloseValues, 'cash' | 'upi'>, takings: DayTakings): boolean {
  const { cash, upi } = differences(values, takings);
  return (cash ?? 0) !== 0 || (upi ?? 0) !== 0;
}

/**
 * Checks the close of [date] at [siteId] against what [takings] expect, and turns it into the close
 * to make: whole paise counted, and a reason exactly when the count differs (ADR-056).
 */
export function dayCloseSchema(siteId: string, date: string, takings: DayTakings) {
  return z
    .object({ cash: z.string(), upi: z.string(), reason: z.string() })
    .superRefine((values, context) => {
      const issue = (path: keyof DayCloseValues, message: DayCloseValidationKey) => {
        context.addIssue({ code: 'custom', path: [path], message });
      };
      if (values.cash.trim() === '') issue('cash', 'cashRequired');
      else if (parseRupees(values.cash) === undefined) issue('cash', 'cashInvalid');
      if (values.upi.trim() === '') issue('upi', 'upiRequired');
      else if (parseRupees(values.upi) === undefined) issue('upi', 'upiInvalid');
      if (!differs(values, takings)) return;
      const reason = values.reason.trim();
      if (reason === '') issue('reason', 'reasonRequired');
      else if (reason.length > MAX_CLOSE_REASON) issue('reason', 'reasonTooLong');
    })
    .transform((values): NewDayClose => {
      const close: NewDayClose = {
        siteId,
        date,
        countedCashPaise: parseRupees(values.cash) ?? 0,
        countedUpiPaise: parseRupees(values.upi) ?? 0,
      };
      return differs(values, takings) ? { ...close, reason: values.reason.trim() } : close;
    });
}
