import { formatNumber } from '@labos/i18n';

/** [minutes] as hours to a tenth, rounded down so that anything short of the hours needed never shows as all of them. */
export function hours(minutes: number): string {
  return formatNumber(Math.floor(minutes / 6) / 10);
}
