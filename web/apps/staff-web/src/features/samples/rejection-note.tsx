import type { Specimen } from '@labos/api-client/specimen';
import { useTranslation } from 'react-i18next';

/** Why a sample was rejected and what became of its recollection, or which sample it recollects. */
export function RejectionNote({ sample }: { sample: Specimen }) {
  const { t } = useTranslation('specimen');
  const { rejection, recollectionOf } = sample;
  if (recollectionOf !== undefined) {
    return (
      <span className="block text-sm text-muted-foreground">
        {t('visitSamples.recollectionOf', { sampleId: recollectionOf.sampleId })}
      </span>
    );
  }
  if (rejection === undefined) return null;
  const { recollection } = rejection;
  return (
    <span className="block text-sm text-muted-foreground">
      {t(`reasons.${rejection.reason}`)}
      {rejection.note === undefined ? null : `: ${rejection.note}`}
      {recollection.status === 'recollected' && recollection.sample !== undefined ? (
        <span className="block"> {t('visitSamples.recollectedAs', { sampleId: recollection.sample.sampleId })}</span>
      ) : null}
      {recollection.status === 'closed' ? (
        <span className="block"> {t('visitSamples.closedWithout', { note: recollection.note ?? '' })}</span>
      ) : null}
    </span>
  );
}
