import { useTranslation } from 'react-i18next';

const MINUTES_AN_HOUR = 60;
const MINUTES_A_DAY = 24 * MINUTES_AN_HOUR;

/** Formats minutes, not below nothing, as days and hours, hours and minutes, or minutes: 95 as 1 h 35 min. */
export function useFormatDuration(): (minutes: number) => string {
  const { t } = useTranslation('analytics');
  return (minutes) => {
    const whole = Math.max(0, Math.round(minutes));
    if (whole >= MINUTES_A_DAY) {
      return t('duration.days', {
        days: Math.floor(whole / MINUTES_A_DAY),
        hours: Math.floor((whole % MINUTES_A_DAY) / MINUTES_AN_HOUR),
      });
    }
    if (whole >= MINUTES_AN_HOUR) {
      return t('duration.hours', { hours: Math.floor(whole / MINUTES_AN_HOUR), minutes: whole % MINUTES_AN_HOUR });
    }
    return t('duration.minutes', { minutes: whole });
  };
}
