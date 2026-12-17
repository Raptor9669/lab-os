import { Card, CardContent, CardHeader } from '@labos/ui';
import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { ReportDelivery } from './report-delivery';

/** The visit's report on its record, for the desk: where its link has gone, and sending it (ADR-050). */
export function VisitReport({ visitId }: { visitId: string }) {
  const { t } = useTranslation('reporting');
  const titleId = useId();
  return (
    <Card aria-labelledby={titleId} className="max-w-4xl print:hidden">
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('delivery.visitTitle')}
        </h2>
      </CardHeader>
      <CardContent>
        <ReportDelivery visitId={visitId} />
      </CardContent>
    </Card>
  );
}
