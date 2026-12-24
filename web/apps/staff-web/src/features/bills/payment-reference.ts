import type { DeskPaymentMethod } from '@labos/api-client/billing';

/** The ways of paying the desk copies a reference for (ADR-120). */
export type ReferencedMethod = 'upi' | 'card' | 'bank-transfer';

/**
 * What each reference looks like, in capitals (server: PaymentMethod): what UPI apps show; the
 * 12-digit RRN on a card machine's charge slip; and a bank transfer's UTR. A card's number fits neither
 * of the last two.
 */
const FORMATS: Record<ReferencedMethod, RegExp> = {
  upi: /^[A-Z0-9]{6,35}$/,
  card: /^[0-9]{12}$/,
  'bank-transfer': /^([0-9]{12}|(?=[0-9]*[A-Z])[A-Z0-9]{12,22})$/,
};

export function takesReference(method: DeskPaymentMethod): method is ReferencedMethod {
  return method in FORMATS;
}

/** A reference as it is recorded: trimmed, in capitals. */
export function typedReference(typed: string): string {
  return typed.trim().toUpperCase();
}

/** Why [typed] can't be the reference of a payment by [method]; undefined when it can. */
export function referenceProblem(
  method: ReferencedMethod,
  typed: string,
): 'referenceRequired' | 'referenceFormat' | undefined {
  const reference = typedReference(typed);
  if (reference === '') return 'referenceRequired';
  return FORMATS[method].test(reference) ? undefined : 'referenceFormat';
}
