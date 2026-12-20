import {
  formatDate,
  formatDateTime,
  formatDateTimeInput,
  formatNumber,
  formatRupees,
  formatSignedRupees,
  formatShare,
  formatUnit,
  parseDate,
  parseDateTime,
  parseRupees,
  todayInIst,
} from './format';

describe('formats', () => {
  it('groups digits the Indian way', () => {
    expect(formatNumber(100000)).toBe('1,00,000');
    expect(formatNumber(12345678.5)).toBe('1,23,45,678.5');
  });

  it('writes a share as a whole percentage, never 100% short of all', () => {
    expect(formatShare(1, 4)).toBe('25%');
    expect(formatShare(999, 1000)).toBe('99%');
    expect(formatShare(7, 7)).toBe('100%');
    expect(formatShare(0, 0)).toBeUndefined();
  });

  it('writes paise as rupees, with paise only when there are some', () => {
    expect(formatRupees(45000)).toBe('₹450');
    expect(formatRupees(15050)).toBe('₹150.50');
    expect(formatRupees(10000005)).toBe('₹1,00,000.05');
    expect(formatRupees(0)).toBe('₹0');
    expect(() => formatRupees(-1)).toThrow(RangeError);
    expect(() => formatRupees(1.5)).toThrow(RangeError);
  });

  it('writes an amount below nothing with the minus sign', () => {
    expect(formatSignedRupees(-5050)).toBe('\u2212₹50.50');
    expect(formatSignedRupees(5000)).toBe('₹50');
    expect(formatSignedRupees(0)).toBe('₹0');
  });

  it.each([
    ['450', 45000],
    ['450.5', 45050],
    ['₹ 150.05', 15005],
    ['1,00,000', 10000000],
    ['0', 0],
  ])('reads %s as %d paise', (typed, paise) => {
    expect(parseRupees(typed)).toBe(paise);
  });

  it.each(['', '4.505', '-450', '45 0', 'abc', '1e5'])('refuses %j as rupees', (typed) => {
    expect(parseRupees(typed)).toBeUndefined();
  });

  it('writes dates as DD-MM-YYYY', () => {
    expect(formatDate('2026-12-04')).toBe('04-12-2026');
    expect(() => formatDate('04-12-2026')).toThrow(RangeError);
  });

  it('writes times in India in the tenant clock', () => {
    expect(formatDateTime('2026-12-14T08:05:00Z', '12h')).toBe('14-12-2026 01:35 PM');
    expect(formatDateTime('2026-12-14T08:05:00Z', '24h')).toBe('14-12-2026 13:35');
    expect(formatDateTime('2026-12-14T19:00:00Z', '24h')).toBe('15-12-2026 00:30');
  });

  it.each([
    ['14-12-2026', '2026-12-14'],
    ['4/2/1990', '1990-02-04'],
    ['04.02.1990', '1990-02-04'],
    ['04021990', '1990-02-04'],
    [' 29-02-2024 ', '2024-02-29'],
  ])('reads %s as %s', (typed, iso) => {
    expect(parseDate(typed)).toBe(iso);
  });

  it.each(['29-02-2026', '31-04-2026', '00-01-2026', '12-13-2026', '2026-12-14', '1-1-26', 'yesterday', ''])(
    'refuses %s',
    (typed) => {
      expect(parseDate(typed)).toBeUndefined();
    },
  );

  it('knows the date in India when it differs from UTC', () => {
    expect(todayInIst(new Date('2026-12-14T19:00:00Z'))).toBe('2026-12-15');
  });

  it.each([
    ['14-12-2026 13:35', '2026-12-14T13:35:00+05:30'],
    ['14/12/2026 1:35 PM', '2026-12-14T13:35:00+05:30'],
    ['14-12-2026 12:05 am', '2026-12-14T00:05:00+05:30'],
    ['14-12-2026 12:05 p.m.', '2026-12-14T12:05:00+05:30'],
    [' 14-12-2026  09.05 ', '2026-12-14T09:05:00+05:30'],
  ])('reads the time %s as %s', (typed, instant) => {
    expect(parseDateTime(typed)).toBe(instant);
  });

  it.each([
    '14-12-2026',
    '14-12-2026 24:00',
    '14-12-2026 13:35 PM',
    '14-12-2026 0:10 am',
    '14-12-2026 10:60',
    '31-04-2026 10:00',
  ])('refuses the time %s', (typed) => {
    expect(parseDateTime(typed)).toBeUndefined();
  });

  it('writes a time in India as it is typed', () => {
    expect(formatDateTimeInput('2026-12-14T08:05:00Z')).toBe('14-12-2026 13:35');
    expect(parseDateTime(formatDateTimeInput('2026-12-14T19:00:00Z'))).toBe('2026-12-15T00:30:00+05:30');
  });
});

describe('units', () => {
  it.each([
    ['g/dL', 'g/dL'],
    ['10*3/uL', '10³/µL'],
    ['10*12/L', '10¹²/L'],
    ['fL', 'fL'],
    ['umol/L', 'µmol/L'],
    ['U/L', 'U/L'],
    ['u[IU]/mL', 'µIU/mL'],
    ['{cells}/uL', 'cells/µL'],
    ['mm/h', 'mm/h'],
    ['%', '%'],
  ])('writes %s as the report prints it', (ucum, printed) => {
    expect(formatUnit(ucum)).toBe(printed);
  });
});
