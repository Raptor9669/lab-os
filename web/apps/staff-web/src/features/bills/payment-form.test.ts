import { paymentDefaults, paymentSchema, serverFieldError } from './payment-form';

const ADVANCES = [
  { id: 'a1', leftPaise: 30000 },
  { id: 'a2', leftPaise: 500 },
];

function check(
  due: number,
  values: { method: 'cash' | 'upi' | 'advance'; amount: string; reference?: string; advanceId?: string },
) {
  const result = paymentSchema(due, ADVANCES).safeParse({ reference: '', advanceId: '', ...values });
  return result.success
    ? { payment: result.data }
    : { errors: Object.fromEntries(result.error.issues.map((issue) => [issue.path.join('.'), issue.message])) };
}

describe('the payment form', () => {
  it('starts at the whole of what is due, in cash', () => {
    expect(paymentDefaults(60050)).toEqual({ method: 'cash', amount: '600.50', reference: '', advanceId: '' });
    expect(paymentDefaults(45000)).toEqual({ method: 'cash', amount: '450', reference: '', advanceId: '' });
    expect(paymentDefaults(5)).toEqual({ method: 'cash', amount: '0.05', reference: '', advanceId: '' });
  });

  it("chooses the patient's advance when they have only one", () => {
    expect(paymentDefaults(100, [{ id: 'a1', leftPaise: 1 }]).advanceId).toBe('a1');
    expect(paymentDefaults(100, ADVANCES).advanceId).toBe('');
  });

  it('pays from an advance, up to what is left of it', () => {
    expect(check(45000, { method: 'advance', amount: '300', advanceId: 'a1', reference: 'ignored' })).toEqual({
      payment: { method: 'advance', amountPaise: 30000, advanceId: 'a1' },
    });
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
    [{ method: 'advance', amount: '1' }, { advanceId: 'advanceRequired' }],
    [{ method: 'advance', amount: '1', advanceId: 'elsewhere' }, { advanceId: 'advanceRequired' }],
    [{ method: 'advance', amount: '5.01', advanceId: 'a2' }, { amount: 'amountMoreThanLeft' }],
    [{ method: 'advance', amount: '450.01', advanceId: 'a1' }, { amount: 'amountMoreThanDue' }],
  ] as const)('refuses %o', (values, errors) => {
    expect(check(45000, values)).toEqual({ errors });
  });

  it('places the errors the server names at their fields', () => {
    expect(serverFieldError('reference', 'Used')).toEqual({ field: 'reference', message: 'referenceUsed' });
    expect(serverFieldError('amountPaise', 'MoreThanDue')).toEqual({ field: 'amount', message: 'amountMoreThanDue' });
    expect(serverFieldError('amountPaise', 'MoreThanLeft')).toEqual({ field: 'amount', message: 'amountMoreThanLeft' });
    expect(serverFieldError('advanceId', 'Unknown')).toEqual({ field: 'advanceId', message: 'advanceRequired' });
    expect(serverFieldError('reference', 'NotAllowed')).toBeNull();
  });
});
