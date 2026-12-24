import { describe, expect, it } from 'vitest';
import { referenceProblem, takesReference, typedReference } from './payment-reference';

describe('[REQ-BILL-018] the reference of a payment', () => {
  it('is asked for UPI, a card and a bank transfer only', () => {
    expect(takesReference('upi')).toBe(true);
    expect(takesReference('card')).toBe(true);
    expect(takesReference('bank-transfer')).toBe(true);
    expect(takesReference('cash')).toBe(false);
    expect(takesReference('advance')).toBe(false);
  });

  it.each([
    ['card', '700000000001', undefined],
    ['card', ' ', 'referenceRequired'],
    ['card', '4111111111111111', 'referenceFormat'],
    ['card', 'A12345', 'referenceFormat'],
    ['bank-transfer', '700000000001', undefined],
    ['bank-transfer', 'testn52026122200', undefined],
    ['bank-transfer', '4111111111111111', 'referenceFormat'],
    ['bank-transfer', 'SBIN1', 'referenceFormat'],
    ['upi', 'upi123', undefined],
  ] as const)('for %s, %s: %s', (method, typed, problem) => {
    expect(referenceProblem(method, typed)).toBe(problem);
  });

  it('is recorded trimmed and in capitals', () => {
    expect(typedReference(' testn5 ')).toBe('TESTN5');
  });
});
