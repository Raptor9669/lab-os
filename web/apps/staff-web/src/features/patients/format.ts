import type { Age, BirthDate, Sex } from '@labos/api-client/identity';
import { formatDate } from '@labos/i18n';
import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';

type AgeUnit = 'years' | 'months' | 'days';

/** The unit a lab writes an age in: years from one year old, months from one month, days before. */
function largestUnit(age: Age): { unit: AgeUnit; count: number } {
  if (age.years > 0) return { unit: 'years', count: age.years };
  if (age.months > 0) return { unit: 'months', count: age.months };
  return { unit: 'days', count: age.days };
}

/** An ABHA number the way its card prints it: 12345678901234 as 12-3456-7890-1234. */
export function formatAbha(digits: string): string {
  return digits.replace(/^(\d{2})(\d{4})(\d{4})(\d{4})$/, '$1-$2-$3-$4');
}

/** 9876543210 as 98765 43210, the way people read mobile numbers aloud. */
export function formatMobile(mobile: string): string {
  return /^\d{10}$/.test(mobile) ? `${mobile.slice(0, 5)} ${mobile.slice(5)}` : mobile;
}

/** Patients' details as staff read them, in the user's language. */
export function usePatientFormat() {
  const { t } = useTranslation('identity');
  return useMemo(() => {
    const age = (value: Age, style: 'short' | 'long' = 'short') => {
      const { unit, count } = largestUnit(value);
      return style === 'short' ? t(`ageShort.${unit}`, { count }) : t(`age.${unit}`, { count });
    };
    return {
      age,
      sex: (sex: Sex) => t(`sex.${sex}`),
      sexAndAge: (sex: Sex, value: Age) => `${t(`sexShort.${sex}`)} / ${age(value)}`,
      birth: (birthDate: BirthDate) => {
        const year = birthDate.date.slice(0, 4);
        switch (birthDate.precision) {
          case 'exact':
            return t('birthPrecision.exact', { date: formatDate(birthDate.date) });
          case 'year':
            return t('birthPrecision.year', { year });
          case 'estimated':
            return t('birthPrecision.estimated', { year });
        }
      },
    };
  }, [t]);
}

/** The language a name is written in, for screen readers to pronounce it. */
export function languageOfScript(script: string): string | undefined {
  return script === 'Deva' ? 'hi' : undefined;
}
