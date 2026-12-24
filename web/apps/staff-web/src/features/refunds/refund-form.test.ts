import { type RefundAction, refundSchema, serverRefundError } from './refund-form';

function check(action: RefundAction, values: { amount?: string; method?: 'cash' | 'upi'; reason: string }) {
  const subject = action.kind === 'advance' ? { advanceId: 'a1' } : { billId: 'b1' };
  const result = refundSchema(action, subject).safeParse({ amount: '', method: 'cash', ...values });
  return result.success
    ? { refund: result.data }
    : { errors: Object.fromEntries(result.error.issues.map((issue) => [issue.path.join('.'), issue.message])) };
}

describe('the refund form', () => {
  it('cancels a bill, giving back all that was paid, with a method only when something was', () => {
    expect(
      check({ kind: 'cancellation', upToPaise: 10000 }, { amount: 'ignored', method: 'upi', reason: ' Called off ' }),
    ).toEqual({
      refund: { billId: 'b1', kind: 'cancellation', method: 'upi', reason: 'Called off' },
    });
    expect(check({ kind: 'cancellation', upToPaise: 0 }, { reason: 'Wrong test' })).toEqual({
      refund: { billId: 'b1', kind: 'cancellation', reason: 'Wrong test' },
    });
  });

  it('gives back part of a bill or what is left of an advance, up to what may be', () => {
    expect(check({ kind: 'refund', upToPaise: 15050 }, { amount: '50', reason: 'Test not done' })).toEqual({
      refund: { billId: 'b1', kind: 'refund', amountPaise: 5000, method: 'cash', reason: 'Test not done' },
    });
    expect(check({ kind: 'advance', upToPaise: 30000 }, { amount: '300', method: 'upi', reason: 'Leaving' })).toEqual({
      refund: { advanceId: 'a1', kind: 'refund', amountPaise: 30000, method: 'upi', reason: 'Leaving' },
    });
  });

  it('[REQ-BILL-023] [REQ-BILL-024] [REQ-BILL-025] sends only what each correction takes', () => {
    const payment = { id: 'p1', method: 'cash' as const, amountPaise: 45000 };
    expect(check({ kind: 'reversal', payment }, { amount: '1', reason: 'Typed wrong' })).toEqual({
      refund: { billId: 'b1', kind: 'reversal', paymentId: 'p1', reason: 'Typed wrong' },
    });
    expect(check({ kind: 'rebill', upToPaise: 0 }, { reason: 'Wrong rate card' })).toEqual({
      refund: { billId: 'b1', kind: 'rebill', reason: 'Wrong rate card' },
    });
    const credit = { kind: 'credit', upToPaise: 5000 } as const;
    expect(check(credit, { amount: '50', reason: "Won't be paid" })).toEqual({
      refund: { billId: 'b1', kind: 'credit', amountPaise: 5000, reason: "Won't be paid" },
    });
    expect(check(credit, { amount: '50.01', reason: 'x' })).toEqual({ errors: { amount: 'amountMoreThanDue' } });
  });

  it.each([
    [{ amount: '', reason: 'x' }, { amount: 'amountRequired' }],
    [{ amount: 'lots', reason: 'x' }, { amount: 'amountInvalid' }],
    [{ amount: '0', reason: 'x' }, { amount: 'amountZero' }],
    [{ amount: '300.01', reason: 'x' }, { amount: 'amountMoreThanRefundable' }],
    [{ amount: '1', reason: ' ' }, { reason: 'reasonRequired' }],
    [{ amount: '1', reason: 'x'.repeat(201) }, { reason: 'reasonTooLong' }],
  ] as const)('refuses %o', (values, errors) => {
    expect(check({ kind: 'advance', upToPaise: 30000 }, values)).toEqual({ errors });
  });

  it('places the errors the server names', () => {
    expect(serverRefundError('amountPaise', 'MoreThanRefundable')).toEqual({
      field: 'amount',
      message: 'amountMoreThanRefundable',
    });
    expect(serverRefundError('reason', 'Size')).toEqual({ field: 'reason', message: 'reasonTooLong' });
    expect(serverRefundError('paymentId', 'Refunded')).toEqual({ field: 'root', message: 'paymentRefunded' });
    expect(serverRefundError('method', 'Required')).toBeNull();
  });
});
