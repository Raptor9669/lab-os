import type { NewPayment, PaymentMethod } from '@labos/api-client/billing';
import { parseRupees } from '@labos/i18n';
import { z } from 'zod';

/** The payment form as typed: how it was paid, rupees, and the UPI reference for UPI. */
export interface PaymentValues {
  method: PaymentMethod;
  amount: string;
  reference: string;
}

/** What UPI apps show as a payment's reference (server: TakePayment). */
const UPI_REFERENCE = /^[A-Z0-9]{6,35}$/;

const validationKeys = [
  'amountRequired',
  'amountInvalid',
  'amountZero',
  'amountMoreThanDue',
  'referenceRequired',
  'referenceFormat',
  'referenceUsed',
] as const;
export type PaymentValidationKey = (typeof validationKeys)[number];

export function isPaymentValidationKey(value: string): value is PaymentValidationKey {
  return validationKeys.some((key) => key === value);
}

/**
 * The form's field and message for an error the server named, by its field and code; null for one
 * the form can't place. The server alone knows whether a UPI reference was recorded before.
 */
export function serverFieldError(
  field: string,
  code: string,
): { field: 'amount' | 'reference'; message: PaymentValidationKey } | null {
  if (field === 'amountPaise' && code === 'MoreThanDue') return { field: 'amount', message: 'amountMoreThanDue' };
  if (field === 'reference' && code === 'Used') return { field: 'reference', message: 'referenceUsed' };
  if (field === 'reference' && code === 'Format') return { field: 'reference', message: 'referenceFormat' };
  if (field === 'reference' && code === 'Required') return { field: 'reference', message: 'referenceRequired' };
  return null;
}

/** Paise as the rupees a person would type: 60050 as 600.50, 45000 as 450. */
function typedRupees(paise: number): string {
  const rupees = String(Math.trunc(paise / 100));
  const rest = paise % 100;
  return rest === 0 ? rupees : `${rupees}.${String(rest).padStart(2, '0')}`;
}

/** The form at first: the whole of what is due, in cash. */
export function paymentDefaults(duePaise: number): PaymentValues {
  return { method: 'cash', amount: typedRupees(duePaise), reference: '' };
}

/**
 * Checks the payment form against what is due on the bill, and turns it into the payment to take:
 * whole paise, more than nothing and at most what is due, with the UPI reference in capitals for UPI.
 */
export function paymentSchema(duePaise: number) {
  return z
    .object({ method: z.enum(['cash', 'upi']), amount: z.string(), reference: z.string() })
    .superRefine((values, context) => {
      const issue = (path: keyof PaymentValues, message: PaymentValidationKey) => {
        context.addIssue({ code: 'custom', path: [path], message });
      };
      const paise = parseRupees(values.amount);
      if (values.amount.trim() === '') issue('amount', 'amountRequired');
      else if (paise === undefined) issue('amount', 'amountInvalid');
      else if (paise === 0) issue('amount', 'amountZero');
      else if (paise > duePaise) issue('amount', 'amountMoreThanDue');
      if (values.method === 'cash') return;
      const reference = values.reference.trim().toUpperCase();
      if (reference === '') issue('reference', 'referenceRequired');
      else if (!UPI_REFERENCE.test(reference)) issue('reference', 'referenceFormat');
    })
    .transform((values): NewPayment => {
      const amountPaise = parseRupees(values.amount) ?? 0;
      return values.method === 'cash'
        ? { method: 'cash', amountPaise }
        : { method: 'upi', amountPaise, reference: values.reference.trim().toUpperCase() };
    });
}
