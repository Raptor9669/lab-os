import type { MoneyMethod, NewRefund, Payment, RefundKind } from '@labos/api-client/billing';
import { parseRupees } from '@labos/i18n';
import { z } from 'zod';

/** A reason or a note: at most this many characters (server: RefundTerms). */
export const MAX_REFUND_TEXT = 200;

/**
 * What the desk may ask for (ADR-055, ADR-139): give money back on a bill paid in full, cancel a bill
 * with its tests, cancel it to bill the same tests again, take off a payment typed wrong, or lower
 * what is due; or give back what is left of an advance. At most [upToPaise] is given back or credited.
 */
export type RefundAction =
  | { kind: Exclude<RefundKind, 'reversal'> | 'advance'; upToPaise: number }
  | { kind: 'reversal'; payment: Pick<Payment, 'id' | 'method' | 'amountPaise'> };
export type RefundActionKind = RefundAction['kind'];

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
  'amountMoreThanDue',
  'paymentRefunded',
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
): { field: 'amount' | 'reason' | 'root'; message: RefundValidationKey } | null {
  if (field === 'paymentId' && code === 'Refunded') return { field: 'root', message: 'paymentRefunded' };
  if (field === 'amountPaise' && code === 'MoreThanDue') return { field: 'amount', message: 'amountMoreThanDue' };
  if (field === 'amountPaise' && code === 'MoreThanRefundable') {
    return { field: 'amount', message: 'amountMoreThanRefundable' };
  }
  if (field === 'reason' && code === 'Required') return { field: 'reason', message: 'reasonRequired' };
  if (field === 'reason' && code === 'Size') return { field: 'reason', message: 'reasonTooLong' };
  return null;
}

/** What the refund is for. */
export type RefundSubject = { billId: string } | { advanceId: string };

/** Whether [action] asks for an amount. */
export function takesAmount(action: RefundAction): boolean {
  return action.kind === 'refund' || action.kind === 'advance' || action.kind === 'credit';
}

/** Whether [action] hands money back, so it asks how. */
export function givesMoney(action: RefundAction): boolean {
  return (
    action.kind === 'refund' || action.kind === 'advance' || (action.kind === 'cancellation' && action.upToPaise > 0)
  );
}

/**
 * Checks the form of [action] on [subject], and turns it into the refund to ask for, with only what
 * its kind takes: a cancellation gives back all that was paid, so it carries no amount, and a method
 * only when there is money to give back.
 */
export function refundSchema(action: RefundAction, subject: RefundSubject) {
  return z
    .object({ amount: z.string(), method: z.enum(['cash', 'upi', 'card', 'bank-transfer']), reason: z.string() })
    .superRefine((values, context) => {
      const issue = (path: keyof RefundValues, message: RefundValidationKey) => {
        context.addIssue({ code: 'custom', path: [path], message });
      };
      const reason = values.reason.trim();
      if (reason === '') issue('reason', 'reasonRequired');
      else if (reason.length > MAX_REFUND_TEXT) issue('reason', 'reasonTooLong');
      if (action.kind === 'reversal' || !takesAmount(action)) return;
      const paise = parseRupees(values.amount);
      if (values.amount.trim() === '') issue('amount', 'amountRequired');
      else if (paise === undefined) issue('amount', 'amountInvalid');
      else if (paise === 0) issue('amount', 'amountZero');
      else if (paise > action.upToPaise) {
        issue('amount', action.kind === 'credit' ? 'amountMoreThanDue' : 'amountMoreThanRefundable');
      }
    })
    .transform((values): NewRefund => ({
      ...subject,
      kind: action.kind === 'advance' ? 'refund' : action.kind,
      ...(action.kind === 'reversal' ? { paymentId: action.payment.id } : {}),
      ...(takesAmount(action) ? { amountPaise: parseRupees(values.amount) ?? 0 } : {}),
      ...(givesMoney(action) ? { method: values.method } : {}),
      reason: values.reason.trim(),
    }));
}
