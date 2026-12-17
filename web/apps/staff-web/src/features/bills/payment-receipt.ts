import type { Bill, Payment } from '@labos/api-client/billing';

/** A payment on its bill, with what had been paid on the bill, and was still due, once it was taken. */
export interface PaymentStanding {
  payment: Payment;
  paidPaise: number;
  duePaise: number;
}

/**
 * [paymentId] on [bill], with what was paid and due once it was taken; undefined when the bill has
 * no such payment. Payments count in the order they were received, so a receipt reads the same
 * however many follow it.
 */
export function paymentStanding(bill: Bill, paymentId: string): PaymentStanding | undefined {
  const ordered = [...bill.payments].sort((a, b) => Date.parse(a.receivedAt) - Date.parse(b.receivedAt));
  const index = ordered.findIndex((payment) => payment.id === paymentId);
  const payment = ordered[index];
  if (payment === undefined) return undefined;
  const paidPaise = ordered.slice(0, index + 1).reduce((sum, each) => sum + each.amountPaise, 0);
  return { payment, paidPaise, duePaise: Math.max(0, bill.totalPaise - paidPaise) };
}
