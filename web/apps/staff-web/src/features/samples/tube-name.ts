import type { CollectionTiming, Tube } from '@labos/api-client/specimen';
import { useTranslation } from 'react-i18next';
import { useTimingText } from '../../app/collection-timing';

/** A sample's tube, with when it is taken where that matters: "Fluoride (grey top), 2 h after a meal". */
export function useTubeName(): (sample: { tube: Tube; timing?: CollectionTiming }) => string {
  const { t } = useTranslation('specimen');
  const timingText = useTimingText();
  return ({ tube, timing }) =>
    timing === undefined
      ? t(`tubes.${tube}`)
      : t('timedTube', { tube: t(`tubes.${tube}`), timing: timingText(timing) });
}
