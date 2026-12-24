/** What a spreadsheet would run as a formula: a cell that starts with one of these is text to us. */
const FORMULA = /^[=+\-@\t\r]/;
/** Tells Excel the file is UTF-8, so names in Indian scripts open as written. */
const BYTE_ORDER_MARK = '\uFEFF';

/** One value of a row: text, or an amount in paise. */
export type CsvValue = string | number;

/** [rows] under [header] as a CSV file (RFC 4180) that opens in a spreadsheet as text and plain rupees, never as a formula. */
export function csvOf(header: readonly string[], rows: readonly (readonly CsvValue[])[]): string {
  return BYTE_ORDER_MARK + [header, ...rows].map((row) => `${row.map(cell).join(',')}\r\n`).join('');
}

function cell(value: CsvValue): string {
  if (typeof value === 'number') return plainRupees(value);
  const text = FORMULA.test(value) ? `'${value}` : value;
  return /[",\r\n]/.test(text) ? `"${text.replaceAll('"', '""')}"` : text;
}

/** Paise as a plain number of rupees for a spreadsheet: 45000 as 450.00, and money given back as -450.00. */
export function plainRupees(paise: number): string {
  const whole = Math.abs(paise);
  return `${paise < 0 ? '-' : ''}${String(Math.trunc(whole / 100))}.${String(whole % 100).padStart(2, '0')}`;
}
