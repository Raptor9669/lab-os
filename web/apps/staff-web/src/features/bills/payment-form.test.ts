import { paymentDefaults, paymentSchema, serverFieldError } from './payment-form';

function check(due: number, values: { method: 'cash' | 'upi'; amount: string; reference?: string }) {
  const result = paymentSchema(due).safeParse({ reference: '', ...values });
  return result.success
    ? { payment: result.data }
    : { errors: Object.fromEntries(result.error.issues.map((issue) => [issue.path.join('.'), issue.message])) };
}

describe('the payment form', () => {
  it('starts at the whole of what is due, in cash', () => {
    expect(paymentDefaults(60050)).toEqual({ method: 'cash', amount: '600.50', reference: '' });
    expect(paymentDefaults(45000)).toEqual({ method: 'cash', amount: '450', reference: '' });
    expect(paymentDefaults(5)).toEqual({ method: 'cash', amount: '0.05', reference: '' });
  });

  it('takes cash in whole paise, up to what is due, with no reference', () => {
    expect(check(45000, { method: 'cash', amount: '₹ 200.5', reference: 'ignored' })).toEqual({
      payment: { method: 'cash', amountPaise: 20050 },
    });
    expect(check(45000, { method: 'cash', amount: '450' })).toEqual({
      payment: { method: 'cash', amountPaise: 45000 },
    });
  });

  it('takes UPI with its reference in capitals', () => {
    expect(check(45000, { method: 'upi', amount: '100', reference: ' 61234567890a ' })).toEqual({
      payment: { method: 'upi', amountPaise: 10000, reference: '61234567890A' },
    });
  });

  it.each([
    [{ method: 'cash', amount: ' ' }, { amount: 'amountRequired' }],
    [{ method: 'cash', amount: '4.5.0' }, { amount: 'amountInvalid' }],
    [{ method: 'cash', amount: '0' }, { amount: 'amountZero' }],
    [{ method: 'cash', amount: '450.01' }, { amount: 'amountMoreThanDue' }],
    [{ method: 'upi', amount: '1', reference: '' }, { reference: 'referenceRequired' }],
    [{ method: 'upi', amount: '1', reference: '61-23-45' }, { reference: 'referenceFormat' }],
    [{ method: 'upi', amount: '1', reference: '12345' }, { reference: 'referenceFormat' }],
  ] as const)('refuses %o', (values, errors) => {
    expect(check(45000, values)).toEqual({ errors });
  });

  it('places the errors the server names at their fields', () => {
    expect(serverFieldError('reference', 'Used')).toEqual({ field: 'reference', message: 'referenceUsed' });
    expect(serverFieldError('amountPaise', 'MoreThanDue')).toEqual({ field: 'amount', message: 'amountMoreThanDue' });
    expect(serverFieldError('reference', 'NotAllowed')).toBeNull();
  });
});
