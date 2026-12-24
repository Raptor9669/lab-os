import { useTranslation } from 'react-i18next';

/** When a sample is taken, for a test where it matters (ADR-130), as the catalogue and the samples give it. */
export interface CollectionTiming {
  moment: 'fasting' | 'before-dose' | 'after-meal' | 'after-dose';
  /** With a moment counted from a meal or a dose, and always then. */
  minutesAfter?: number;
}

const MINUTES_IN_HOUR = 60;

/** A timing as it reads, such as "Fasting" or "2 h after a meal". */
export function useTimingText(): (timing: CollectionTiming) => string {
  const { t } = useTranslation('common');
  return ({ moment, minutesAfter = 0 }) => {
    const hours = Math.floor(minutesAfter / MINUTES_IN_HOUR);
    const minutes = minutesAfter % MINUTES_IN_HOUR;
    const parts = [
      ...(hours === 0 ? [] : [t('timing.hours', { count: hours })]),
      ...(minutes === 0 ? [] : [t('timing.minutes', { count: minutes })]),
    ];
    return t(`timing.${moment}`, { after: parts.join(' ') });
  };
}
