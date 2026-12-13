import type { Clock } from '@labos/i18n';

/**
 * The clock the lab shows times in (guide §9.3). Labs will choose it in their settings; until
 * those exist, every lab shows the 12-hour clock.
 */
export function useLabClock(): Clock {
  return '12h';
}
