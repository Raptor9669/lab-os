import { useListLegalHolds } from '@labos/api-client/platform';
import { Button, Card, CardContent, CardHeader } from '@labos/ui';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { HoldForm } from './hold-form';
import { HoldList } from './hold-list';

/** The legal holds on this patient's records, and placing one (ADR-115). */
export function PatientHolds({ patientId }: { patientId: string }) {
  const { t } = useTranslation('platform');
  const titleId = useId();
  const [placing, setPlacing] = useState(false);
  const holds = useListLegalHolds();
  if (holds.isPending) return null;
  const mine = holds.data?.items.filter((hold) => hold.patientId === patientId) ?? [];
  return (
    <Card aria-labelledby={titleId}>
      <CardHeader className="flex flex-col gap-2">
        <h2 id={titleId} className="text-lg font-semibold">
          {t('legalHolds.patient.title')}
        </h2>
        <p className="text-muted-foreground">{t('legalHolds.patient.body')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {holds.isError ? <ProblemAlert problem={holds.error} onRetry={() => void holds.refetch()} /> : null}
        {mine.length === 0 ? null : <HoldList holds={mine} recordName={(key) => key} />}
        {placing ? (
          <HoldForm
            on={{ patientId }}
            onPlaced={() => {
              setPlacing(false);
            }}
          />
        ) : (
          <Button
            variant="secondary"
            className="w-fit"
            onClick={() => {
              setPlacing(true);
            }}
          >
            {t('legalHolds.place.title')}
          </Button>
        )}
      </CardContent>
    </Card>
  );
}
