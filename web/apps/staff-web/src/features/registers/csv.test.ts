import { csvOf, plainRupees } from './csv';

describe('a register as a file', () => {
  it('quotes what a comma or a quote would break, and starts so that Excel reads it as UTF-8', () => {
    expect(csvOf(['बिल', 'Name'], [['1', 'Fixture, "One"']])).toBe('\uFEFFबिल,Name\r\n1,"Fixture, ""One"""\r\n');
  });

  it.each(['=1+1', '+1', '-1', '@SUM(A1)', '\t=1'])('never gives a spreadsheet %j to run', (text) => {
    expect(csvOf(['Reason'], [[text]])).toContain(`'${text}`);
  });

  it('writes money as plain rupees', () => {
    expect(plainRupees(45000)).toBe('450.00');
    expect(plainRupees(10000005)).toBe('100000.05');
    expect(plainRupees(0)).toBe('0.00');
    expect(csvOf(['Refunded'], [[-45050]])).toContain('\r\n-450.50\r\n');
  });
});
