import { advanceSchema, serverReferenceError } from './advance-form';

function check(values: { method: 'cash' | 'upi'; amount: string; reference?: string }) {
  const result = advanceSchema('p1', 's1').safeParse({ reference: '', ...values });
  return result.success
    ? { advance: result.data }
    : { errors: Object.fromEntries(result.error.issues.map((issue) => [issue.path.join('.'), issue.message])) };
}

describe('the advance form', () => {
  it('takes cash in whole paise, for the patient at the site', () => {
    expect(check({ method: 'cash', amount: '₹ 500.5', reference: 'ignored' })).toEqual({
      advance: { patientId: 'p1', siteId: 's1', method: 'cash', amountPaise: 50050 },
    });
  });

  it('takes UPI with its reference in capitals', () => {
    expect(check({ method: 'upi', amount: '10000', reference: ' upi123456 ' })).toEqual({
      advance: { patientId: 'p1', siteId: 's1', method: 'upi', amountPaise: 1000000, reference: 'UPI123456' },
    });
  });

  it.each([
    [{ method: 'cash', amount: '' }, { amount: 'amountRequired' }],
    [{ method: 'cash', amount: 'five' }, { amount: 'amountInvalid' }],
    [{ method: 'cash', amount: '0' }, { amount: 'amountZero' }],
    [{ method: 'cash', amount: '1000000.01' }, { amount: 'amountTooMuch' }],
    [{ method: 'upi', amount: '1', reference: '' }, { reference: 'referenceRequired' }],
    [{ method: 'upi', amount: '1', reference: 'UPI-1' }, { reference: 'referenceFormat' }],
  ] as const)('refuses %o', (values, errors) => {
    expect(check(values)).toEqual({ errors });
  });

  it('places the reference errors the server names', () => {
    expect(serverReferenceError('reference', 'Used')).toBe('referenceUsed');
    expect(serverReferenceError('reference', 'NotAllowed')).toBeNull();
    expect(serverReferenceError('amountPaise', 'Used')).toBeNull();
  });
});
