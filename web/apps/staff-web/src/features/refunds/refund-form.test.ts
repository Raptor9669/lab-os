import { refundSchema, serverRefundError } from './refund-form';

function check(
  kind: 'cancel' | 'bill' | 'advance',
  returnable: number,
  values: { amount?: string; method?: 'cash' | 'upi'; reason: string },
) {
  const subject = kind === 'advance' ? { advanceId: 'a1' } : { billId: 'b1' };
  const result = refundSchema(kind, subject, returnable).safeParse({ amount: '', method: 'cash', ...values });
  return result.success
    ? { refund: result.data }
    : { errors: Object.fromEntries(result.error.issues.map((issue) => [issue.path.join('.'), issue.message])) };
}

describe('the refund form', () => {
  it('cancels a bill, giving back all that was paid, with a method only when something was', () => {
    expect(check('cancel', 10000, { amount: 'ignored', method: 'upi', reason: ' Called off ' })).toEqual({
      refund: { billId: 'b1', cancelBill: true, method: 'upi', reason: 'Called off' },
    });
    expect(check('cancel', 0, { reason: 'Wrong test' })).toEqual({
      refund: { billId: 'b1', cancelBill: true, reason: 'Wrong test' },
    });
  });

  it('gives back part of a bill or what is left of an advance, up to what may be', () => {
    expect(check('bill', 15050, { amount: '50', reason: 'Test not done' })).toEqual({
      refund: { billId: 'b1', amountPaise: 5000, method: 'cash', reason: 'Test not done' },
    });
    expect(check('advance', 30000, { amount: '300', method: 'upi', reason: 'Leaving' })).toEqual({
      refund: { advanceId: 'a1', amountPaise: 30000, method: 'upi', reason: 'Leaving' },
    });
  });

  it.each([
    [{ amount: '', reason: 'x' }, { amount: 'amountRequired' }],
    [{ amount: 'lots', reason: 'x' }, { amount: 'amountInvalid' }],
    [{ amount: '0', reason: 'x' }, { amount: 'amountZero' }],
    [{ amount: '300.01', reason: 'x' }, { amount: 'amountMoreThanRefundable' }],
    [{ amount: '1', reason: ' ' }, { reason: 'reasonRequired' }],
    [{ amount: '1', reason: 'x'.repeat(201) }, { reason: 'reasonTooLong' }],
  ] as const)('refuses %o', (values, errors) => {
    expect(check('advance', 30000, values)).toEqual({ errors });
  });

  it('places the errors the server names', () => {
    expect(serverRefundError('amountPaise', 'MoreThanRefundable')).toEqual({
      field: 'amount',
      message: 'amountMoreThanRefundable',
    });
    expect(serverRefundError('reason', 'Size')).toEqual({ field: 'reason', message: 'reasonTooLong' });
    expect(serverRefundError('method', 'Required')).toBeNull();
  });
});
