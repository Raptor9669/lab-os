import { useGetPatientRightsRequests } from '@labos/api-client/consent';
import { formatDateTime } from '@labos/i18n';
import { Button, Card, CardContent, CardHeader } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { formatMobile } from '../patients/format';
import { ConsentPermissions } from '../privacy-notice/permissions';
import { RequestBadge } from './request-badge';

/**
 * The patient's rights requests, newest first, their nominee, and the way to record a new request
 * (ADR-033). Whoever works requests opens each from here.
 */
export function PatientRightsRequests({ patientId }: { patientId: string }) {
  const { t } = useTranslation(['consent', 'common']);
  const titleId = useId();
  const clock = useLabClock();
  const requests = useGetPatientRightsRequests(patientId);
  const canManage = useCan(ConsentPermissions.manageRights);

  return (
    <Card aria-labelledby={titleId}>
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('rights.card.title')}
        </h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {requests.isError ? (
          <ProblemAlert problem={requests.error} />
        ) : requests.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : (
          <>
            {requests.data.items.length === 0 ? (
              <p className="text-muted-foreground">{t('rights.card.none')}</p>
            ) : (
              <ul className="flex flex-col divide-y divide-border">
                {requests.data.items.map((request) => (
                  <li key={request.id} className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1 py-2">
                    <span>
                      {canManage ? (
                        <Link
                          to="/rights-requests/$requestId"
                          params={{ requestId: request.id }}
                          className="font-medium text-primary underline-offset-4 hover:underline"
                        >
                          {t(`rights.types.${request.type}`)}
                        </Link>
                      ) : (
                        t(`rights.types.${request.type}`)
                      )}{' '}
                      <span className="text-sm text-muted-foreground">
                        {t('rights.card.item', {
                          received: formatDateTime(request.receivedAt, clock),
                          due: formatDateTime(request.dueAt, clock),
                        })}
                      </span>
                    </span>
                    <RequestBadge request={request} />
                  </li>
                ))}
              </ul>
            )}
            {requests.data.nominee === undefined ? null : (
              <p className="text-sm">
                {t('rights.nominee', {
                  name: requests.data.nominee.name,
                  relationship: t(`rights.relationships.${requests.data.nominee.relationship}`),
                  mobile: formatMobile(requests.data.nominee.mobile),
                })}
              </p>
            )}
            <Button asChild variant="secondary" className="w-fit">
              <Link to="/patients/$patientId/rights-requests/new" params={{ patientId }}>
                {t('rights.card.record')}
              </Link>
            </Button>
          </>
        )}
      </CardContent>
    </Card>
  );
}
