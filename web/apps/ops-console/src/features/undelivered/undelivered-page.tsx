import { useOutcome } from '@labos/api-client/outcomes';
import {
  getListUndeliveredEventsQueryKey,
  type UndeliveredEvent,
  useListUndeliveredEvents,
  useRetryUndeliveredEvent,
} from '@labos/api-client/platform';
import { formatDateTime } from '@labos/i18n';
import { Alert, Button, Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { UndeliveredPermissions } from './permissions';

export function UndeliveredPage() {
  return (
    <ScreenAccess permission={UndeliveredPermissions.recover}>
      <Undelivered />
    </ScreenAccess>
  );
}

/** Work the server gave up on after a day, in every lab, for an operator to run again once its cause is fixed (ADR-150). */
function Undelivered() {
  const { t } = useTranslation(['ops', 'common']);
  const queryClient = useQueryClient();
  const events = useListUndeliveredEvents();
  const [message, setMessage] = useOutcome();
  const retry = useRetryUndeliveredEvent({
    mutation: {
      onSuccess: () => {
        setMessage(t('undelivered.retried'));
      },
      onSettled: () => queryClient.invalidateQueries({ queryKey: getListUndeliveredEventsQueryKey() }),
    },
  });
  useDocumentTitle(t('undelivered.title'));

  const deliverAgain = (event: UndeliveredEvent) => {
    setMessage(undefined);
    retry.mutate({ eventId: event.id });
  };
  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-col gap-1">
        <h1 className="text-xl font-semibold">{t('undelivered.title')}</h1>
        <p className="text-muted-foreground">{t('undelivered.intro')}</p>
      </header>
      <div role="status">{message === undefined ? null : <Alert tone="success">{message}</Alert>}</div>
      {retry.error === null ? null : <ProblemAlert problem={retry.error} />}
      {events.isError ? (
        <ProblemAlert problem={events.error} onRetry={() => void events.refetch()} />
      ) : events.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : events.data.items.length === 0 ? (
        <p>{t('undelivered.none')}</p>
      ) : (
        <>
          {events.data.more === true ? <Alert tone="warning">{t('common:list.more')}</Alert> : null}
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('undelivered.columns.lab')}</TableHeader>
                <TableHeader>{t('undelivered.columns.event')}</TableHeader>
                <TableHeader>{t('undelivered.columns.publishedAt')}</TableHeader>
                <TableHeader>
                  <span className="sr-only">{t('undelivered.columns.action')}</span>
                </TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {events.data.items.map((event) => (
                <TableRow key={event.id}>
                  <TableCell>
                    <Link
                      to="/labs/$labId"
                      params={{ labId: event.labId }}
                      className="font-medium text-primary underline-offset-4 hover:underline"
                    >
                      {event.labName ?? event.labId}
                    </Link>
                  </TableCell>
                  <TableCell>
                    <span className="flex flex-col font-mono text-sm">
                      <span>{event.event}</span>
                      <span className="text-muted-foreground">{event.listener}</span>
                    </span>
                  </TableCell>
                  <TableCell>{formatDateTime(event.publishedAt, '24h')}</TableCell>
                  <TableCell>
                    <Button
                      variant="secondary"
                      disabled={retry.isPending}
                      onClick={() => {
                        deliverAgain(event);
                      }}
                    >
                      {t('undelivered.retry')}
                    </Button>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </>
      )}
    </div>
  );
}
