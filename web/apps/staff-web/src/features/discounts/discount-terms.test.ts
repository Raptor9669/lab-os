import { percentOf, serverDiscountProblem, toNewDiscount } from './discount-terms';

const VISIT = '9b8c7d6e-5f40-4a3b-9c2d-1e0f9a8b7c6d';

describe('a percent discount', () => {
  it('leaves a total in whole rupees, rounded up, as the server works it out [REQ-BILL-008]', () => {
    // 15% of ₹600.50 is ₹90.075: the total is rounded up to ₹511, so ₹89.50 comes off.
    expect(percentOf(60050, 15)).toBe(8950);
    expect(percentOf(29900, 5)).toBe(1400);
    expect(percentOf(60000, 10)).toBe(6000);
    expect(percentOf(60050, 100)).toBe(60050);
    expect(percentOf(50, 1)).toBe(0);
  });
});

describe('a discount as typed', () => {
  it('is a whole percent from 1 to 100, or rupees up to the total, with a reason', () => {
    expect(toNewDiscount(VISIT, { kind: 'percent', value: ' 10 ', reason: ' Senior citizen ' }, 45000)).toEqual({
      data: { visitId: VISIT, percent: 10, reason: 'Senior citizen' },
    });
    expect(toNewDiscount(VISIT, { kind: 'amount', value: '₹90.50', reason: 'Staff family' }, 45000)).toEqual({
      data: { visitId: VISIT, amountPaise: 9050, reason: 'Staff family' },
    });
    expect(toNewDiscount(VISIT, { kind: 'amount', value: '450', reason: 'Camp' }, 45000)).toEqual({
      data: { visitId: VISIT, amountPaise: 45000, reason: 'Camp' },
    });
  });

  it('names the first problem with each field', () => {
    expect(toNewDiscount(VISIT, { kind: 'percent', value: '', reason: '' }, 45000)).toEqual({
      problems: { value: 'percentRequired', reason: 'reasonRequired' },
    });
    expect(toNewDiscount(VISIT, { kind: 'percent', value: '101', reason: 'x' }, 45000)).toEqual({
      problems: { value: 'percentInvalid' },
    });
    expect(toNewDiscount(VISIT, { kind: 'percent', value: '0', reason: 'x' }, 45000)).toEqual({
      problems: { value: 'percentInvalid' },
    });
    expect(toNewDiscount(VISIT, { kind: 'percent', value: '12.5', reason: 'x' }, 45000)).toEqual({
      problems: { value: 'percentInvalid' },
    });
    expect(toNewDiscount(VISIT, { kind: 'percent', value: '1', reason: 'x' }, 50)).toEqual({
      problems: { value: 'tooSmall' },
    });
    expect(toNewDiscount(VISIT, { kind: 'amount', value: '450.01', reason: 'x' }, 45000)).toEqual({
      problems: { value: 'amountMoreThanTotal' },
    });
    expect(toNewDiscount(VISIT, { kind: 'amount', value: 'ten', reason: 'x' }, 45000)).toEqual({
      problems: { value: 'amountInvalid' },
    });
    expect(toNewDiscount(VISIT, { kind: 'amount', value: '0', reason: 'x' }, 45000)).toEqual({
      problems: { value: 'tooSmall' },
    });
    expect(toNewDiscount(VISIT, { kind: 'amount', value: '10', reason: 'x'.repeat(201) }, 45000)).toEqual({
      problems: { reason: 'reasonTooLong' },
    });
  });

  it("places the server's errors at their fields", () => {
    expect(serverDiscountProblem('amountPaise', 'MoreThanTotal')).toEqual({
      field: 'value',
      problem: 'amountMoreThanTotal',
    });
    expect(serverDiscountProblem('percent', 'TooSmall')).toEqual({ field: 'value', problem: 'tooSmall' });
    expect(serverDiscountProblem('reason', 'Required')).toEqual({ field: 'reason', problem: 'reasonRequired' });
    expect(serverDiscountProblem('percent', 'Required')).toBeNull();
  });
});
