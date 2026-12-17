import type { MoneyMethod, NewRefund } from '@labos/api-client/billing';
import { parseRupees } from '@labos/i18n';
import { z } from 'zod';

/** A reason or a note: at most this many characters (server: RefundTerms). */
export const MAX_REFUND_TEXT = 200;

/**
 * What a refund does: cancel a bill and give back what was paid on it, give back part of a bill
 * paid in full, or give back what is left of an advance (ADR-055).
 */
export type RefundKind = 'cancel' | 'bill' | 'advance';

/** The refund form as typed. */
export interface RefundValues {
  amount: string;
  method: MoneyMethod;
  reason: string;
}

const validationKeys = [
  'amountRequired',
  'amountInvalid',
  'amountZero',
  'amountMoreThanRefundable',
  'reasonRequired',
  'reasonTooLong',
] as const;
export type RefundValidationKey = (typeof validationKeys)[number];

export function isRefundValidationKey(value: string): value is RefundValidationKey {
  return validationKeys.some((key) => key === value);
}

/** The form's field and message for an error the server named; null for one it can't place. */
export function serverRefundError(
  field: string,
  code: string,
): { field: 'amount' | 'reason'; message: RefundValidationKey } | null {
  if (field === 'amountPaise' && code === 'MoreThanRefundable') {
    return { field: 'amount', message: 'amountMoreThanRefundable' };
  }
  if (field === 'reason' && code === 'Required') return { field: 'reason', message: 'reasonRequired' };
  if (field === 'reason' && code === 'Size') return { field: 'reason', message: 'reasonTooLong' };
  return null;
}

/** What the refund is for. */
export type RefundSubject = { billId: string } | { advanceId: string };

/**
 * Checks the refund form for [kind] on [subject], giving back at most [returnablePaise], and turns it
 * into the refund to ask for: a cancellation gives back all that was paid, so it carries no amount,
 * and a method only when there is money to give back.
 */
export function refundSchema(kind: RefundKind, subject: RefundSubject, returnablePaise: number) {
  return z
    .object({ amount: z.string(), method: z.enum(['cash', 'upi']), reason: z.string() })
    .superRefine((values, context) => {
      const issue = (path: keyof RefundValues, message: RefundValidationKey) => {
        context.addIssue({ code: 'custom', path: [path], message });
      };
      const reason = values.reason.trim();
      if (reason === '') issue('reason', 'reasonRequired');
      else if (reason.length > MAX_REFUND_TEXT) issue('reason', 'reasonTooLong');
      if (kind === 'cancel') return;
      const paise = parseRupees(values.amount);
      if (values.amount.trim() === '') issue('amount', 'amountRequired');
      else if (paise === undefined) issue('amount', 'amountInvalid');
      else if (paise === 0) issue('amount', 'amountZero');
      else if (paise > returnablePaise) issue('amount', 'amountMoreThanRefundable');
    })
    .transform((values): NewRefund => {
      const reason = values.reason.trim();
      if (kind === 'cancel') {
        return returnablePaise === 0
          ? { ...subject, cancelBill: true, reason }
          : { ...subject, cancelBill: true, method: values.method, reason };
      }
      return { ...subject, amountPaise: parseRupees(values.amount) ?? 0, method: values.method, reason };
    });
}
