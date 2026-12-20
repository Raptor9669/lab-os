/**
 * Indian formats (implementation guide §9.3): en-IN digit grouping (1,00,000), DD-MM-YYYY dates,
 * and 12- or 24-hour time as the tenant prefers. Times are shown in India Standard Time wherever
 * the browser is.
 */

const IST = 'Asia/Kolkata';
const ISO_DATE = /^(\d{4})-(\d{2})-(\d{2})$/;
const TYPED_DATE = /^(\d{1,2})[-/.](\d{1,2})[-/.](\d{4})$/;
const COMPACT_DATE = /^(\d{2})(\d{2})(\d{4})$/;
const TYPED_TIME = /^(\d{1,2})[:.](\d{2})\s*([ap]\.?m\.?)?$/i;
const TYPED_RUPEES = /^(\d{1,12})(?:\.(\d{1,2}))?$/;

export type Clock = '12h' | '24h';

const numberFormat = new Intl.NumberFormat('en-IN');
const isoDateInIst = new Intl.DateTimeFormat('en-CA', {
  timeZone: IST,
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
});
const dateTimeFormats: Record<Clock, Intl.DateTimeFormat> = {
  '12h': dateTimeFormat('h12'),
  '24h': dateTimeFormat('h23'),
};

function dateTimeFormat(hourCycle: 'h12' | 'h23'): Intl.DateTimeFormat {
  return new Intl.DateTimeFormat('en-IN', {
    timeZone: IST,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle,
  });
}

/** 100000 as 1,00,000. */
export function formatNumber(value: number): string {
  return numberFormat.format(value);
}

/**
 * [part] of [whole] as a whole percentage, such as 91%. It rounds down, so that anything short of
 * all never shows as 100%. Undefined when [whole] is 0, which has no share.
 */
export function formatShare(part: number, whole: number): string | undefined {
  if (whole === 0) return undefined;
  return `${formatNumber(Math.floor((part * 100) / whole))}%`;
}

/** An amount in paise as rupees, with Indian digit grouping: 45000 as ₹450, 10000050 as ₹1,00,000.50. */
export function formatRupees(paise: number): string {
  if (!Number.isSafeInteger(paise) || paise < 0) throw new RangeError(`Not an amount in paise: ${String(paise)}`);
  const rest = paise % 100;
  return `₹${formatNumber(Math.floor(paise / 100))}${rest === 0 ? '' : `.${String(rest).padStart(2, '0')}`}`;
}

/**
 * An amount in paise that may be below nothing, such as a shortfall, as rupees: -5000 as −₹50, with
 * the minus sign, and 5000 as ₹50.
 */
export function formatSignedRupees(paise: number): string {
  return paise < 0 ? `\u2212${formatRupees(-paise)}` : formatRupees(paise);
}

/**
 * Rupees typed as 450, 450.5, 1,00,000 or ₹450.50, as paise. Undefined unless it is a whole number
 * of paise.
 */
export function parseRupees(text: string): number | undefined {
  const match = TYPED_RUPEES.exec(text.trim().replace(/^₹\s*/, '').replaceAll(',', ''));
  if (match === null) return undefined;
  const [, rupees = '', paise = ''] = match;
  return Number(rupees) * 100 + Number(paise.padEnd(2, '0'));
}

/** An ISO date, such as 2026-12-14, as 14-12-2026. */
export function formatDate(isoDate: string): string {
  const match = ISO_DATE.exec(isoDate);
  if (match === null) throw new RangeError(`Not an ISO date: ${isoDate}`);
  const [, year, month, day] = match;
  return `${day ?? ''}-${month ?? ''}-${year ?? ''}`;
}

/** An instant as its date and time in India, such as 14-12-2026 01:35 PM or 14-12-2026 13:35. */
export function formatDateTime(instant: string | Date, clock: Clock): string {
  const parts = dateTimeFormats[clock].formatToParts(new Date(instant));
  const part = (type: Intl.DateTimeFormatPartTypes) => parts.find((entry) => entry.type === type)?.value ?? '';
  const time = `${part('hour')}:${part('minute')}`;
  const period = clock === '12h' ? ` ${part('dayPeriod').toUpperCase()}` : '';
  return `${part('day')}-${part('month')}-${part('year')} ${time}${period}`;
}

/**
 * A date typed as DD-MM-YYYY, with hyphens, slashes or dots, or as eight digits, as an ISO date.
 * Undefined unless it is a real calendar date.
 */
export function parseDate(text: string): string | undefined {
  const match = TYPED_DATE.exec(text.trim()) ?? COMPACT_DATE.exec(text.trim());
  if (match === null) return undefined;
  const [day, month, year] = match.slice(1).map(Number) as [number, number, number];
  const date = new Date(Date.UTC(year, month - 1, day));
  const isReal = date.getUTCFullYear() === year && date.getUTCMonth() === month - 1 && date.getUTCDate() === day;
  return isReal ? date.toISOString().slice(0, 10) : undefined;
}

/** Today's date in India, as an ISO date. */
export function todayInIst(now: Date = new Date()): string {
  return isoDateInIst.format(now);
}

/**
 * A time in India typed as DD-MM-YYYY HH:MM, on the 24-hour clock or with AM or PM, as an instant
 * (an ISO timestamp with India's offset). Undefined unless both the date and the time are real.
 */
export function parseDateTime(text: string): string | undefined {
  const trimmed = text.trim();
  const space = trimmed.search(/\s/);
  if (space < 0) return undefined;
  const date = parseDate(trimmed.slice(0, space));
  const time = TYPED_TIME.exec(trimmed.slice(space).trim());
  if (date === undefined || time === null) return undefined;
  const [, typedHour, minute = '', period] = time;
  const hour = Number(typedHour);
  const afternoon = period?.toLowerCase().startsWith('p') === true;
  if (Number(minute) > 59 || (period === undefined ? hour > 23 : hour < 1 || hour > 12)) return undefined;
  const hour24 = period === undefined ? hour : (hour % 12) + (afternoon ? 12 : 0);
  return `${date}T${String(hour24).padStart(2, '0')}:${minute}:00+05:30`;
}

/** An instant as its date and time in India, as [parseDateTime] reads it back: 14-12-2026 13:35. */
export function formatDateTimeInput(instant: string | Date): string {
  return formatDateTime(instant, '24h');
}

const POWER_OF_TEN = /10\*([0-9]+)/g;
/** UCUM's micro prefix: a lower-case u that starts a unit symbol, never the U of enzyme units. */
const MICRO = /(?<![A-Za-z])u(?=[A-Za-z[])/g;
const SUPERSCRIPTS = '⁰¹²³⁴⁵⁶⁷⁸⁹';

/**
 * A UCUM unit as the report prints it (server: ReportFormat.unit), so staff read what the patient
 * reads: `10*3/uL` as `10³/µL`, `u[IU]/mL` as `µIU/mL`, `{cells}/uL` as `cells/µL`.
 */
export function formatUnit(ucum: string): string {
  return ucum
    .replace(
      POWER_OF_TEN,
      (_, digits: string) => `10${digits.replace(/[0-9]/g, (digit) => SUPERSCRIPTS.charAt(Number(digit)))}`,
    )
    .replace(MICRO, 'µ')
    .replace(/[[\]{}]/g, '')
    .replaceAll('_', ' ');
}
