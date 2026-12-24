import type { NewPayerReceipt, PayerReceiptMethod } from '@labos/api-client/billing';
import { parseDate, parseRupees, todayInIst } from '@labos/i18n';
import { referenceProblem, typedReference } from '../bills/payment-reference';

/** A bill the payer's money can go to. */
export interface PayableBill {
  id: string;
  number: string;
  patientName: string;
  issuedAt: string;
  duePaise: number;
}

/** What goes to one bill, as typed: the money, and the tax the payer deducted from it. */
export interface LineValues {
  amount: string;
  tax: string;
}

/** The form as typed; a bill that isn't chosen has no line. */
export interface ReceiptValues {
  payerName: string;
  method: PayerReceiptMethod;
  reference: string;
  bankName: string;
  datedOn: string;
  lines: Readonly<Record<string, LineValues>>;
}

export type FieldProblem =
  | 'payerRequired'
  | 'payerTooLong'
  | 'referenceRequired'
  | 'transferFormat'
  | 'referenceFormat'
  | 'chequeFormat'
  | 'referenceUsed'
  | 'bankRequired'
  | 'bankTooLong'
  | 'dateInvalid'
  | 'dateFuture'
  | 'linesRequired'
  | 'tooManyLines'
  | 'noMoney'
  | 'taxOnly';

export type LineProblem =
  | 'amountInvalid'
  | 'taxInvalid'
  | 'moreThanDue'
  | 'unknown'
  | 'cancelled'
  | 'refundWaiting'
  | 'upiWaiting'
  | 'chequeWaiting';

/** Everything the form can't send as it is, at its fields and at its bills. */
export interface ReceiptProblems {
  payerName?: FieldProblem;
  reference?: FieldProblem;
  bankName?: FieldProblem;
  datedOn?: FieldProblem;
  lines?: FieldProblem;
  /** By bill. */
  bills: Readonly<Record<string, LineProblem>>;
}

/** The longest a payer's and a bank's name may be, and the most bills one receipt covers (server: PayerReceiptTerms). */
export const MAX_PAYER = 100;
export const MAX_BANK = 60;
export const MAX_LINES = 1000;
const CHEQUE_NUMBER = /^[0-9]{6}$/;

/** The paise of an amount left empty, or typed: undefined when it isn't rupees. */
function paiseOf(typed: string): number | undefined {
  return typed.trim() === '' ? 0 : parseRupees(typed);
}

/** The money and the tax the chosen bills add up to, leaving out what isn't rupees yet. */
export function totalsOf(lines: ReceiptValues['lines']): { bills: number; moneyPaise: number; taxPaise: number } {
  const all = Object.values(lines);
  const sum = (typed: (line: LineValues) => string) =>
    all.reduce((total, line) => total + (paiseOf(typed(line)) ?? 0), 0);
  return { bills: all.length, moneyPaise: sum((line) => line.amount), taxPaise: sum((line) => line.tax) };
}

/**
 * The receipt the form asks for, or why it can't be sent: checked as the server checks it, so a
 * mistake is caught at its field. The server alone knows what else waits for a bill.
 */
export function readReceipt(
  values: ReceiptValues,
  bills: readonly PayableBill[],
  today: string = todayInIst(),
): { receipt: NewPayerReceipt } | { problems: ReceiptProblems } {
  // Tax learned of after the money is recorded alone, so its lines carry none (ADR-139).
  const taxOnly = values.method === 'tax-deducted';
  const chosen = bills.flatMap((bill) => {
    const line = values.lines[bill.id];
    return line === undefined ? [] : [{ bill, amount: taxOnly ? 0 : paiseOf(line.amount), tax: paiseOf(line.tax) }];
  });
  const payerName = values.payerName.trim();
  const bankName = values.bankName.trim();
  const datedOn = parseDate(values.datedOn);
  const cheque = values.method === 'cheque';
  const reference = referenceOf(values);
  const billProblems = Object.fromEntries(
    chosen.flatMap(({ bill, amount, tax }): [string, LineProblem][] => {
      if (tax === undefined) return [[bill.id, 'taxInvalid']];
      if (amount === undefined || amount + tax === 0) return [[bill.id, 'amountInvalid']];
      return amount + tax > bill.duePaise ? [[bill.id, 'moreThanDue']] : [];
    }),
  );
  const problems: ReceiptProblems = {
    ...(payerName === ''
      ? { payerName: 'payerRequired' }
      : payerName.length > MAX_PAYER
        ? { payerName: 'payerTooLong' }
        : {}),
    ...(reference === undefined ? {} : { reference }),
    ...(!cheque
      ? {}
      : bankName === ''
        ? { bankName: 'bankRequired' }
        : bankName.length > MAX_BANK
          ? { bankName: 'bankTooLong' }
          : {}),
    ...(datedOn === undefined ? { datedOn: 'dateInvalid' } : datedOn > today ? { datedOn: 'dateFuture' } : {}),
    ...(chosen.length === 0
      ? { lines: 'linesRequired' }
      : chosen.length > MAX_LINES
        ? { lines: 'tooManyLines' }
        : !taxOnly && Object.keys(billProblems).length === 0 && chosen.every(({ amount }) => amount === 0)
          ? { lines: 'noMoney' }
          : {}),
    bills: billProblems,
  };
  if (datedOn === undefined || Object.keys(problems).length > 1 || Object.keys(billProblems).length > 0)
    return { problems };
  return {
    receipt: {
      payerName,
      method: values.method,
      ...(taxOnly ? {} : { reference: typedReference(values.reference) }),
      ...(cheque ? { bankName } : {}),
      datedOn,
      lines: chosen.map(({ bill, amount = 0, tax = 0 }) => ({
        billId: bill.id,
        amountPaise: amount,
        ...(tax === 0 ? {} : { taxPaise: tax }),
      })),
    },
  };
}

function referenceOf({ method, reference }: ReceiptValues): FieldProblem | undefined {
  if (method === 'cheque') {
    if (reference.trim() === '') return 'referenceRequired';
    return CHEQUE_NUMBER.test(reference.trim()) ? undefined : 'chequeFormat';
  }
  // Tax alone came with no money, so nothing carries a reference.
  if (method === 'tax-deducted') return undefined;
  const problem = referenceProblem(method, reference);
  return problem === 'referenceFormat' && method === 'bank-transfer' ? 'transferFormat' : problem;
}

const FIELD_CODES: Record<string, Partial<Record<string, FieldProblem>>> = {
  payerName: { Required: 'payerRequired', Size: 'payerTooLong' },
  reference: { Required: 'referenceRequired', Used: 'referenceUsed' },
  bankName: { Required: 'bankRequired', Size: 'bankTooLong' },
  datedOn: { Future: 'dateFuture' },
  lines: { Required: 'linesRequired', Size: 'tooManyLines', NoMoney: 'noMoney', TaxOnly: 'taxOnly' },
};
const LINE_CODES: Partial<Record<string, LineProblem>> = {
  Unknown: 'unknown',
  Duplicate: 'unknown',
  Cancelled: 'cancelled',
  RefundWaiting: 'refundWaiting',
  UpiWaiting: 'upiWaiting',
  ChequeWaiting: 'chequeWaiting',
  MoreThanDue: 'moreThanDue',
};
const LINE_FIELD = /^lines\[(\d+)\]\.(billId|amountPaise|taxPaise)$/;

/** Where the server's [errors] for [sent] belong in the form; undefined when it can't place one of them. */
export function problemsFrom(
  errors: readonly { field: string; code: string }[],
  sent: NewPayerReceipt,
): ReceiptProblems | undefined {
  if (errors.length === 0) return undefined;
  const fields: Record<string, FieldProblem> = {};
  const bills: Record<string, LineProblem> = {};
  for (const { field, code } of errors) {
    const line = LINE_FIELD.exec(field);
    if (line === null) {
      const format =
        sent.method === 'cheque'
          ? 'chequeFormat'
          : sent.method === 'bank-transfer'
            ? 'transferFormat'
            : 'referenceFormat';
      const problem = field === 'reference' && code === 'Format' ? format : FIELD_CODES[field]?.[code];
      if (problem === undefined) return undefined;
      fields[field] = problem;
    } else {
      const billId = sent.lines[Number(line[1])]?.billId;
      if (billId === undefined) return undefined;
      bills[billId] = LINE_CODES[code] ?? (line[2] === 'taxPaise' ? 'taxInvalid' : 'amountInvalid');
    }
  }
  return { ...fields, bills };
}
