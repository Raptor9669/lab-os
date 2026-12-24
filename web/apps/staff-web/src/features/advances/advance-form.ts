import type { MoneyMethod, NewAdvance } from '@labos/api-client/billing';
import { parseRupees } from '@labos/i18n';
import { z } from 'zod';
import { referenceProblem, takesReference, typedReference } from '../bills/payment-reference';

/** The advance form as typed: how it was paid, rupees, and the reference for UPI, a card or a bank transfer. */
export interface AdvanceValues {
  method: MoneyMethod;
  amount: string;
  reference: string;
}

/** The most one advance takes: ₹10 lakh (server: billing.advance). */
export const MAX_ADVANCE_PAISE = 100_000_000;

const validationKeys = [
  'amountRequired',
  'amountInvalid',
  'amountZero',
  'amountTooMuch',
  'referenceRequired',
  'referenceFormat',
  'referenceUsed',
] as const;
export type AdvanceValidationKey = (typeof validationKeys)[number];

export function isAdvanceValidationKey(value: string): value is AdvanceValidationKey {
  return validationKeys.some((key) => key === value);
}

/** The form's message for a reference the server refused, by its code; null for one the form can't place. */
export function serverReferenceError(field: string, code: string): AdvanceValidationKey | null {
  if (field !== 'reference') return null;
  if (code === 'Used') return 'referenceUsed';
  if (code === 'Format') return 'referenceFormat';
  if (code === 'Required') return 'referenceRequired';
  return null;
}

export const ADVANCE_DEFAULTS: AdvanceValues = { method: 'cash', amount: '', reference: '' };

/**
 * Checks the advance form and turns it into the advance to take at [siteId] for [patientId]: whole
 * paise from ₹0.01 to ₹10 lakh, with its reference in capitals but for cash.
 */
export function advanceSchema(patientId: string, siteId: string) {
  return z
    .object({ method: z.enum(['cash', 'upi', 'card', 'bank-transfer']), amount: z.string(), reference: z.string() })
    .superRefine((values, context) => {
      const issue = (path: keyof AdvanceValues, message: AdvanceValidationKey) => {
        context.addIssue({ code: 'custom', path: [path], message });
      };
      const paise = parseRupees(values.amount);
      if (values.amount.trim() === '') issue('amount', 'amountRequired');
      else if (paise === undefined) issue('amount', 'amountInvalid');
      else if (paise === 0) issue('amount', 'amountZero');
      else if (paise > MAX_ADVANCE_PAISE) issue('amount', 'amountTooMuch');
      if (!takesReference(values.method)) return;
      const referenceIssue = referenceProblem(values.method, values.reference);
      if (referenceIssue !== undefined) issue('reference', referenceIssue);
    })
    .transform((values): NewAdvance => {
      const amountPaise = parseRupees(values.amount) ?? 0;
      return values.method === 'cash'
        ? { patientId, siteId, method: 'cash', amountPaise }
        : { patientId, siteId, method: values.method, amountPaise, reference: typedReference(values.reference) };
    });
}
