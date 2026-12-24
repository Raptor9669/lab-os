import { readSharedPayment, type SharedPaymentValues, sharedTotal } from './shared-payment-form';

const line = { billId: 'b1', number: 'MAIN/2627/000001', patientName: 'Test Patient', duePaise: 45000, amount: '450' };
const values: SharedPaymentValues = {
  payerName: ' Test Payer ',
  method: 'upi',
  reference: ' 412345678901 ',
  lines: [line, { ...line, billId: 'b2', amount: '200.50' }],
};

describe('[REQ-BILL-026] one payment for several bills', () => {
  it('is split as typed, under one reference', () => {
    expect(sharedTotal(values.lines)).toBe(65050);
    expect(readSharedPayment(values)).toEqual({
      payment: {
        payerName: 'Test Payer',
        method: 'upi',
        reference: '412345678901',
        lines: [
          { billId: 'b1', amountPaise: 45000 },
          { billId: 'b2', amountPaise: 20050 },
        ],
      },
    });
  });

  it('needs two bills, a payer, a reference and an amount up to what each is due', () => {
    expect(
      readSharedPayment({ ...values, payerName: ' ', reference: '', lines: [{ ...line, amount: '450.01' }] }),
    ).toEqual({
      problems: {
        payerName: 'payerRequired',
        reference: 'referenceRequired',
        lines: 'tooFewBills',
        bills: { b1: 'amountMoreThanDue' },
      },
    });
  });
});
