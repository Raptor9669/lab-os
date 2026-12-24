import { type PayableBill, problemsFrom, type ReceiptValues, readReceipt, totalsOf } from './receipt-form';

const TODAY = '2026-12-22';
const first: PayableBill = {
  id: 'b1c2d3e4-f5a6-4b7c-8d9e-0f1a2b3c4d5e',
  number: 'MAIN/2627/000001',
  patientName: 'Fixture One',
  issuedAt: '2026-12-14T04:35:00Z',
  duePaise: 45000,
};
const second: PayableBill = { ...first, id: 'c2d3e4f5-a6b7-4c8d-9e0f-1a2b3c4d5e6f', number: 'MAIN/2627/000002' };
const bills = [first, second];

const cheque: ReceiptValues = {
  payerName: ' Fixture Company ',
  method: 'cheque',
  reference: ' 012345 ',
  bankName: 'Fixture Bank',
  datedOn: '21-12-2026',
  lines: { [first.id]: { amount: '405', tax: '45' }, [second.id]: { amount: '450', tax: '' } },
};

describe("a payer's money", () => {
  it('is read with each bill, its money and the tax deducted [REQ-BILL-020]', () => {
    expect(readReceipt(cheque, bills, TODAY)).toEqual({
      receipt: {
        payerName: 'Fixture Company',
        method: 'cheque',
        reference: '012345',
        bankName: 'Fixture Bank',
        datedOn: '2026-12-21',
        lines: [
          { billId: first.id, amountPaise: 40500, taxPaise: 4500 },
          { billId: second.id, amountPaise: 45000 },
        ],
      },
    });
  });

  it('leaves the bank out of a transfer, and writes its UTR in capitals', () => {
    const read = readReceipt({ ...cheque, method: 'bank-transfer', reference: 'testn52026122201' }, bills, TODAY);

    expect(read).toHaveProperty('receipt.reference', 'TESTN52026122201');
    expect(read).not.toHaveProperty('receipt.bankName');
  });

  it('is refused at each field that needs another look', () => {
    const empty = { payerName: ' ', reference: '12345', bankName: '', datedOn: '23-12-2026', lines: {} };

    expect(readReceipt({ ...cheque, ...empty }, bills, TODAY)).toEqual({
      problems: {
        payerName: 'payerRequired',
        reference: 'chequeFormat',
        bankName: 'bankRequired',
        datedOn: 'dateFuture',
        lines: 'linesRequired',
        bills: {},
      },
    });
    expect(readReceipt({ ...cheque, datedOn: '31-02-2026' }, bills, TODAY)).toHaveProperty(
      'problems.datedOn',
      'dateInvalid',
    );
  });

  it('is refused at each bill it asks too much of, or nothing', () => {
    const lines = { [first.id]: { amount: '450', tax: '1' }, [second.id]: { amount: '0', tax: '' } };

    expect(readReceipt({ ...cheque, lines }, bills, TODAY)).toEqual({
      problems: { bills: { [first.id]: 'moreThanDue', [second.id]: 'amountInvalid' } },
    });
    expect(readReceipt({ ...cheque, lines: { [first.id]: { amount: '1', tax: 'x' } } }, bills, TODAY)).toEqual({
      problems: { bills: { [first.id]: 'taxInvalid' } },
    });
  });

  it('[REQ-BILL-020] is tax alone only when it says so, with no money and no reference', () => {
    const lines = { [first.id]: { amount: '', tax: '45' } };
    expect(readReceipt({ ...cheque, lines }, bills, TODAY)).toEqual({ problems: { lines: 'noMoney', bills: {} } });
    expect(readReceipt({ ...cheque, method: 'tax-deducted', reference: '', lines }, bills, TODAY)).toEqual({
      receipt: {
        payerName: 'Fixture Company',
        method: 'tax-deducted',
        datedOn: '2026-12-21',
        lines: [{ billId: first.id, amountPaise: 0, taxPaise: 4500 }],
      },
    });
  });

  it('adds up as it is typed, leaving out what is not an amount yet', () => {
    expect(totalsOf({ ...cheque.lines, other: { amount: '1x', tax: '' } })).toEqual({
      bills: 3,
      moneyPaise: 85500,
      taxPaise: 4500,
    });
  });
});

describe("the server's reasons", () => {
  const read = readReceipt(cheque, bills, TODAY);
  if ('problems' in read) throw new Error('The receipt is complete');

  it('go to their fields and their bills', () => {
    const errors = [
      { field: 'reference', code: 'Used' },
      { field: 'lines[1].billId', code: 'UpiWaiting' },
      { field: 'lines[0].amountPaise', code: 'MoreThanDue' },
    ];

    expect(problemsFrom(errors, read.receipt)).toEqual({
      reference: 'referenceUsed',
      bills: { [second.id]: 'upiWaiting', [first.id]: 'moreThanDue' },
    });
  });

  it("aren't placed when the form has nowhere for one", () => {
    expect(problemsFrom([{ field: 'method', code: 'Required' }], read.receipt)).toBeUndefined();
    expect(problemsFrom([{ field: 'lines[7].billId', code: 'Unknown' }], read.receipt)).toBeUndefined();
    expect(problemsFrom([], read.receipt)).toBeUndefined();
  });
});
