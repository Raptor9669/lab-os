import type { NewSharedPayment, NewSharedPaymentMethod } from '@labos/api-client/billing';
import { parseRupees } from '@labos/i18n';
import { type AmountProblem, amountProblem } from '../bills/payment-form';
import { referenceProblem, typedReference } from '../bills/payment-reference';

/** The fewest and the most bills one payment at the desk is split over (server: PayerReceiptTerms). */
export const MIN_SHARED = 2;
export const MAX_SHARED = 20;

/** A bill the payment is split over, with what the desk typed for it. */
export interface SharedLine {
  billId: string;
  number: string;
  patientName: string;
  duePaise: number;
  amount: string;
}

export interface SharedPaymentValues {
  payerName: string;
  method: NewSharedPaymentMethod;
  reference: string;
  lines: readonly SharedLine[];
}

export interface SharedPaymentProblems {
  payerName?: 'payerRequired';
  reference?: 'referenceRequired' | 'referenceFormat' | 'referenceUsed';
  lines?: 'tooFewBills';
  /** By bill. */
  bills: Readonly<Record<string, AmountProblem>>;
}

/** What the lines typed as rupees add up to, in paise: what the payer's UPI app or card slip must show. */
export function sharedTotal(lines: readonly SharedLine[]): number {
  return lines.reduce((total, line) => total + (parseRupees(line.amount) ?? 0), 0);
}

/** The payment the form asks for, or why it can't be sent, as the server checks it. */
export function readSharedPayment(
  values: SharedPaymentValues,
): { payment: NewSharedPayment } | { problems: SharedPaymentProblems } {
  const payerName = values.payerName.trim();
  const reference = referenceProblem(values.method, values.reference);
  const bills = Object.fromEntries(
    values.lines.flatMap((line): [string, AmountProblem][] => {
      const problem = amountProblem(line.amount, line.duePaise);
      return problem === undefined ? [] : [[line.billId, problem]];
    }),
  );
  const problems: SharedPaymentProblems = {
    ...(payerName === '' ? { payerName: 'payerRequired' } : {}),
    ...(reference === undefined ? {} : { reference }),
    ...(values.lines.length < MIN_SHARED ? { lines: 'tooFewBills' } : {}),
    bills,
  };
  if (Object.keys(problems).length > 1 || Object.keys(bills).length > 0) return { problems };
  return {
    payment: {
      payerName,
      method: values.method,
      reference: typedReference(values.reference),
      lines: values.lines.map((line) => ({ billId: line.billId, amountPaise: parseRupees(line.amount) ?? 0 })),
    },
  };
}
