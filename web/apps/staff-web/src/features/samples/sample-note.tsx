import type { Specimen } from '@labos/api-client/specimen';
import { useTranslation } from 'react-i18next';

/**
 * What a sample's status leaves unsaid: which sample it recollects or was poured from, its
 * aliquots, why it was rejected and what became of its recollection, where it is stored, or where
 * it was disposed of.
 */
export function SampleNote({ sample }: { sample: Specimen }) {
  const { t } = useTranslation('specimen');
  const { rejection, recollectionOf, storage, disposal, aliquotOf, aliquots } = sample;
  const recollection = rejection?.recollection;
  const lines = [
    recollectionOf === undefined ? undefined : t('visitSamples.recollectionOf', { sampleId: recollectionOf.sampleId }),
    aliquotOf === undefined ? undefined : t('where.aliquotOf', { sampleId: aliquotOf.sampleId }),
    aliquots.length === 0
      ? undefined
      : t('where.aliquots', { sampleIds: aliquots.map((each) => each.sampleId).join(', ') }),
    rejection === undefined
      ? undefined
      : `${t(`reasons.${rejection.reason}`)}${rejection.note === undefined ? '' : `: ${rejection.note}`}`,
    recollection?.status === 'recollected' && recollection.sample !== undefined
      ? t('visitSamples.recollectedAs', { sampleId: recollection.sample.sampleId })
      : undefined,
    recollection?.status === 'closed' ? t('visitSamples.closedWithout', { note: recollection.note ?? '' }) : undefined,
    storage === undefined ? undefined : t('where.stored', { rack: storage.rack.name, position: storage.position }),
    disposal === undefined ? undefined : t('where.disposed', { category: t(`categories.${disposal.category}`) }),
  ].filter((line) => line !== undefined);
  if (lines.length === 0) return null;
  return (
    <span className="block text-sm text-muted-foreground">
      {lines.map((line, index) => (
        <span key={line} className="block">
          {index === 0 ? '' : ' '}
          {line}
        </span>
      ))}
    </span>
  );
}
