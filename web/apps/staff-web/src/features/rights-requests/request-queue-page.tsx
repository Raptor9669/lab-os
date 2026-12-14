import { ListRightsRequestsState, useListRightsRequests } from '@labos/api-client/consent';
import { formatDateTime } from '@labos/i18n';
import { ChoiceGroup, Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { ConsentPermissions } from '../privacy-notice/permissions';
import { RequestBadge } from './request-badge';

export function RightsRequestQueuePage() {
  return (
    <ScreenAccess permission={ConsentPermissions.manageRights}>
      <Queue />
    </ScreenAccess>
  );
}

/**
 * The lab admin's queue of rights requests (guide §19, 1a.3; ADR-033): the open ones, soonest due
 * first, each showing whether its deadline is near or past; or the ones closed last.
 */
function Queue() {
  const { t } = useTranslation(['consent', 'common']);
  const clock = useLabClock();
  const [state, setState] = useState<ListRightsRequestsState>(ListRightsRequestsState.open);
  const requests = useListRightsRequests({ state });
  useDocumentTitle(t('rights.queue.title'));

  return (
    <div className="flex flex-col gap-6">
      <h1 className="text-xl font-semibold">{t('rights.queue.title')}</h1>
      <ChoiceGroup
        name="state"
        legend={t('rights.queue.state')}
        choices={Object.values(ListRightsRequestsState).map((value) => ({
          value,
          label: t(`rights.queue.states.${value}`),
        }))}
        value={state}
        onChange={setState}
      />
      {requests.isError ? (
        <ProblemAlert problem={requests.error} onRetry={() => void requests.refetch()} />
      ) : requests.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : requests.data.items.length === 0 ? (
        <p className="text-muted-foreground">{t(`rights.queue.none.${state}`)}</p>
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('rights.queue.columns.type')}</TableHeader>
              <TableHeader>{t('rights.queue.columns.patient')}</TableHeader>
              <TableHeader>{t('rights.queue.columns.received')}</TableHeader>
              <TableHeader>{t('rights.queue.columns.due')}</TableHeader>
              <TableHeader>{t('rights.queue.columns.status')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {requests.data.items.map((request) => (
              <TableRow key={request.id}>
                <TableCell>
                  <Link
                    to="/rights-requests/$requestId"
                    params={{ requestId: request.id }}
                    className="font-medium text-primary underline-offset-4 hover:underline"
                  >
                    {t(`rights.types.${request.type}`)}
                  </Link>
                </TableCell>
                <TableCell>{request.patientInitials}</TableCell>
                <TableCell>{formatDateTime(request.receivedAt, clock)}</TableCell>
                <TableCell>{formatDateTime(request.dueAt, clock)}</TableCell>
                <TableCell>
                  <RequestBadge request={request} />
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </div>
  );
}
