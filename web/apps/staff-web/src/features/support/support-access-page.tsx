import { latestProblem, useOutcome } from '@labos/api-client/outcomes';
import {
  getListSupportSessionsQueryKey,
  type SupportSession,
  useApproveSupportSession,
  useEndSupportSession,
  useListSupportSessions,
  useRefuseSupportSession,
} from '@labos/api-client/saas';
import { formatDateTime } from '@labos/i18n';
import {
  Alert,
  Badge,
  type BadgeProps,
  Button,
  Card,
  CardContent,
  CardHeader,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { SupportPermissions } from './permissions';

export function SupportAccessPage() {
  const { t } = useTranslation('platform');
  useDocumentTitle(t('support.title'));
  return (
    <ScreenAccess permission={SupportPermissions.approve}>
      <SupportSessions />
    </ScreenAccess>
  );
}

const STATE_TONES: Record<SupportSession['state'], BadgeProps['tone']> = {
  requested: 'warning',
  active: 'info',
  lapsed: 'neutral',
  refused: 'neutral',
  withdrawn: 'neutral',
  ended: 'neutral',
};

/**
 * Our support team's requests to see the lab, newest first: the lab admin lets them in or refuses,
 * and ends a session at any time (ADR-089).
 */
function SupportSessions() {
  const { t } = useTranslation(['platform', 'common']);
  const clock = useLabClock();
  const queryClient = useQueryClient();
  const sessions = useListSupportSessions();
  const [message, setMessage] = useOutcome();
  const done = (key: 'approved' | 'refused' | 'ended') => ({
    mutation: {
      onSuccess: (session: SupportSession) => {
        setMessage(t(`support.${key}`, { name: session.operatorName }));
        void queryClient.invalidateQueries({ queryKey: getListSupportSessionsQueryKey() });
      },
    },
  });
  const approve = useApproveSupportSession(done('approved'));
  const refuse = useRefuseSupportSession(done('refused'));
  const end = useEndSupportSession(done('ended'));
  const busy = approve.isPending || refuse.isPending || end.isPending;
  const failure = latestProblem(approve, refuse, end);

  return (
    <Card className="max-w-5xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('support.title')}</h1>
        <p className="text-muted-foreground">{t('support.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {message === undefined ? null : <Alert tone="success">{message}</Alert>}
        {failure === null ? null : <ProblemAlert problem={failure} />}
        {sessions.isError ? (
          <ProblemAlert problem={sessions.error} onRetry={() => void sessions.refetch()} />
        ) : sessions.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : sessions.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('support.none')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('support.columns.asked')}</TableHeader>
                <TableHeader>{t('support.columns.reason')}</TableHeader>
                <TableHeader>{t('support.columns.access')}</TableHeader>
                <TableHeader>{t('support.columns.state')}</TableHeader>
                <TableHeader>
                  <span className="sr-only">{t('support.columns.actions')}</span>
                </TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {sessions.data.items.map((session) => (
                <TableRow key={session.id}>
                  <TableCell>
                    <span className="flex flex-col">
                      <span>{session.operatorName}</span>
                      <span className="text-sm text-muted-foreground">
                        {formatDateTime(session.requestedAt, clock)}
                      </span>
                    </span>
                  </TableCell>
                  <TableCell className="max-w-xs break-words">{session.reason}</TableCell>
                  <TableCell>
                    <span className="flex flex-col">
                      <span>{t(`support.scopes.${session.scope}`)}</span>
                      <span className="text-sm text-muted-foreground">
                        {t('support.minutes', { count: session.minutes })}
                      </span>
                    </span>
                  </TableCell>
                  <TableCell>
                    <span className="flex flex-col items-start gap-1">
                      <Badge tone={STATE_TONES[session.state]}>{t(`support.states.${session.state}`)}</Badge>
                      <StateDetail session={session} />
                    </span>
                  </TableCell>
                  <TableCell>
                    <span className="flex flex-wrap justify-end gap-2">
                      {session.state === 'requested' ? (
                        <>
                          <Button
                            size="sm"
                            disabled={busy}
                            aria-label={t('support.approveFrom', { name: session.operatorName })}
                            onClick={() => {
                              setMessage(undefined);
                              approve.mutate({ sessionId: session.id });
                            }}
                          >
                            {t('support.approve')}
                          </Button>
                          <Button
                            size="sm"
                            variant="ghost"
                            disabled={busy}
                            aria-label={t('support.refuseFrom', { name: session.operatorName })}
                            onClick={() => {
                              setMessage(undefined);
                              refuse.mutate({ sessionId: session.id });
                            }}
                          >
                            {t('support.refuse')}
                          </Button>
                        </>
                      ) : null}
                      {session.state === 'active' ? (
                        <Button
                          size="sm"
                          variant="secondary"
                          disabled={busy}
                          aria-label={t('support.endFor', { name: session.operatorName })}
                          onClick={() => {
                            setMessage(undefined);
                            end.mutate({ sessionId: session.id });
                          }}
                        >
                          {t('support.end')}
                        </Button>
                      ) : null}
                    </span>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  );
}

/** When an active session ends, or when and by whom an ended one ended. */
function StateDetail({ session }: { session: SupportSession }) {
  const { t } = useTranslation('platform');
  const clock = useLabClock();
  if (session.state === 'active' && session.endsAt !== undefined) {
    return (
      <span className="text-sm text-muted-foreground">
        {t('support.endsAt', { time: formatDateTime(session.endsAt, clock) })}
      </span>
    );
  }
  if (session.state === 'ended' && session.endedAt !== undefined && session.endedBy !== undefined) {
    return (
      <span className="text-sm text-muted-foreground">
        {t(`support.endedBy.${session.endedBy}`, { time: formatDateTime(session.endedAt, clock) })}
      </span>
    );
  }
  return null;
}
