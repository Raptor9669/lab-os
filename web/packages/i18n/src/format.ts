/**
 * Indian formats (implementation guide §9.3): en-IN digit grouping (1,00,000), DD-MM-YYYY dates,
 * and 12- or 24-hour time as the tenant prefers. Times are shown in India Standard Time wherever
 * the browser is.
 */

const IST = 'Asia/Kolkata';
const ISO_DATE = /^(\d{4})-(\d{2})-(\d{2})$/;
const TYPED_DATE = /^(\d{1,2})[-/.](\d{1,2})[-/.](\d{4})$/;
const COMPACT_DATE = /^(\d{2})(\d{2})(\d{4})$/;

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
