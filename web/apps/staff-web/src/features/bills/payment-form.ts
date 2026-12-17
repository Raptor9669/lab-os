import type { DeskPaymentMethod, NewPayment } from '@labos/api-client/billing';
import { parseRupees } from '@labos/i18n';
import { z } from 'zod';

/** The payment form as typed: how it was paid, rupees, the UPI reference for UPI, and the advance for an advance. */
export interface PaymentValues {
  method: DeskPaymentMethod;
  amount: string;
  reference: string;
  advanceId: string;
}

/** One of the patient's advances the payment can come from, with what is left of it. */
export interface SpendableAdvance {
  id: string;
  leftPaise: number;
}

/** What UPI apps show as a payment's reference (server: TakePayment). */
export const UPI_REFERENCE = /^[A-Z0-9]{6,35}$/;

const validationKeys = [
  'amountRequired',
  'amountInvalid',
  'amountZero',
  'amountMoreThanDue',
  'amountMoreThanLeft',
  'advanceRequired',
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
): { field: 'amount' | 'reference' | 'advanceId'; message: PaymentValidationKey } | null {
  if (field === 'amountPaise' && code === 'MoreThanDue') return { field: 'amount', message: 'amountMoreThanDue' };
  if (field === 'amountPaise' && code === 'MoreThanLeft') return { field: 'amount', message: 'amountMoreThanLeft' };
  if (field === 'advanceId') return { field: 'advanceId', message: 'advanceRequired' };
  if (field === 'reference' && code === 'Used') return { field: 'reference', message: 'referenceUsed' };
  if (field === 'reference' && code === 'Format') return { field: 'reference', message: 'referenceFormat' };
  if (field === 'reference' && code === 'Required') return { field: 'reference', message: 'referenceRequired' };
  return null;
}

/** Why [typed] rupees can't be taken against [duePaise]: missing, not rupees, nothing, or more than is due; undefined when they can. */
export function amountProblem(
  typed: string,
  duePaise: number,
): 'amountRequired' | 'amountInvalid' | 'amountZero' | 'amountMoreThanDue' | undefined {
  const paise = parseRupees(typed);
  if (typed.trim() === '') return 'amountRequired';
  if (paise === undefined) return 'amountInvalid';
  if (paise === 0) return 'amountZero';
  if (paise > duePaise) return 'amountMoreThanDue';
  return undefined;
}

/** Paise as the rupees a person would type: 60050 as 600.50, 45000 as 450. */
export function typedRupees(paise: number): string {
  const rupees = String(Math.trunc(paise / 100));
  const rest = paise % 100;
  return rest === 0 ? rupees : `${rupees}.${String(rest).padStart(2, '0')}`;
}

/** The form at first: the whole of what is due, in cash, with the patient's only advance chosen should they pay from it. */
export function paymentDefaults(duePaise: number, advances: readonly SpendableAdvance[] = []): PaymentValues {
  const advanceId = advances.length === 1 ? (advances[0]?.id ?? '') : '';
  return { method: 'cash', amount: typedRupees(duePaise), reference: '', advanceId };
}

/**
 * Checks the payment form against what is due on the bill, and turns it into the payment to take:
 * whole paise, more than nothing and at most what is due, with the UPI reference in capitals for UPI,
 * and for an advance one of [advances] with that much left of it.
 */
export function paymentSchema(duePaise: number, advances: readonly SpendableAdvance[] = []) {
  return z
    .object({
      method: z.enum(['cash', 'upi', 'advance']),
      amount: z.string(),
      reference: z.string(),
      advanceId: z.string(),
    })
    .superRefine((values, context) => {
      const issue = (path: keyof PaymentValues, message: PaymentValidationKey) => {
        context.addIssue({ code: 'custom', path: [path], message });
      };
      const paise = parseRupees(values.amount);
      const amountIssue = amountProblem(values.amount, duePaise);
      if (amountIssue !== undefined) issue('amount', amountIssue);
      if (values.method === 'advance') {
        const advance = advances.find((candidate) => candidate.id === values.advanceId);
        if (advance === undefined) issue('advanceId', 'advanceRequired');
        else if (paise !== undefined && paise <= duePaise && paise > advance.leftPaise) {
          issue('amount', 'amountMoreThanLeft');
        }
        return;
      }
      if (values.method === 'cash') return;
      const reference = values.reference.trim().toUpperCase();
      if (reference === '') issue('reference', 'referenceRequired');
      else if (!UPI_REFERENCE.test(reference)) issue('reference', 'referenceFormat');
    })
    .transform((values): NewPayment => {
      const amountPaise = parseRupees(values.amount) ?? 0;
      switch (values.method) {
        case 'cash':
          return { method: 'cash', amountPaise };
        case 'upi':
          return { method: 'upi', amountPaise, reference: values.reference.trim().toUpperCase() };
        case 'advance':
          return { method: 'advance', amountPaise, advanceId: values.advanceId };
      }
    });
}
