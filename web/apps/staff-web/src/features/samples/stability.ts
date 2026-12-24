import type { Specimen, StabilityWarning } from '@labos/api-client/specimen';
import { useTranslation } from 'react-i18next';

const MINUTES = 60;

/** One line for each test whose stability limits a sample was past when the lab received it (ADR-111). */
export function useStabilityLines(): (sample: Specimen) => string[] {
  const { t } = useTranslation('specimen');
  const line = ({ testCode, elapsedMinutes, temperature, limitHours }: StabilityWarning): string => {
    const values = {
      test: testCode,
      elapsed: t('stability.elapsed', {
        hours: Math.floor(elapsedMinutes / MINUTES),
        minutes: elapsedMinutes % MINUTES,
      }),
      temperature: temperature === undefined ? '' : t(`temperatures.${temperature}`),
    };
    if (limitHours === undefined) return t('stability.wrongTemperature', values);
    return temperature === undefined
      ? t('stability.tooLate', { ...values, count: limitHours })
      : t('stability.tooLateAt', { ...values, count: limitHours });
  };
  return (sample) => (sample.stabilityWarnings ?? []).map(line);
}
