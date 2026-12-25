import {
  getListSigningHelpersQueryKey,
  type SigningHelper,
  type SigningHelperList,
  useListSigningHelpers,
  useRevokeSigningHelper,
} from '@labos/api-client/connect';
import { useOutcome } from '@labos/api-client/outcomes';
import { formatDateTime } from '@labos/i18n';
import { Alert, Badge, Button, Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { HELPER_STATUS_TONES } from '../signing-helper/helper-format';
import { ConnectPermissions } from './permissions';

/** How often the list asks again. */
const REFRESH_MS = 30_000;

/**
 * Every signatory's signing helpers, for the lab admin (ADR-049): which are connected, and revoking
 * one, as when a PC is lost. A signatory pairs their own on their Signing helper page.
 */
export function SigningHelpersSection() {
  const { t } = useTranslation(['connect', 'common']);
  const headingId = useId();
  const clock = useLabClock();
  const queryClient = useQueryClient();
  const canRevoke = useCan(ConnectPermissions.revoke);
  const [confirming, setConfirming] = useState<SigningHelper>();
  const [done, setDone] = useOutcome();
  const helpers = useListSigningHelpers({ query: { refetchInterval: REFRESH_MS } });
  const revoke = useRevokeSigningHelper({
    mutation: {
      onSuccess: (revoked) => {
        queryClient.setQueryData<SigningHelperList>(getListSigningHelpersQueryKey(), (list) =>
          list === undefined ? list : { items: list.items.map((each) => (each.id === revoked.id ? revoked : each)) },
        );
        setConfirming(undefined);
        setDone(t('helpers.revoked', { name: revoked.name, signatory: revoked.signatory.name }));
      },
    },
  });

  return (
    <section aria-labelledby={headingId} className="flex max-w-4xl flex-col gap-3">
      <div className="flex flex-col gap-1">
        <h2 id={headingId} className="text-lg font-semibold">
          {t('helpers.adminTitle')}
        </h2>
        <p className="text-muted-foreground">{t('helpers.adminIntro')}</p>
      </div>
      {done === undefined ? null : <Alert tone="success">{done}</Alert>}
      {revoke.error === null ? null : <ProblemAlert problem={revoke.error} />}
      {confirming === undefined ? null : (
        <div role="group" aria-labelledby={`${headingId}-revoke`} className="flex flex-col gap-3">
          <p id={`${headingId}-revoke`} className="font-medium">
            {t('helpers.adminRevokeQuestion', { name: confirming.name, signatory: confirming.signatory.name })}
          </p>
          <div className="flex gap-3">
            <Button
              variant="danger"
              disabled={revoke.isPending}
              onClick={() => {
                revoke.mutate({ deviceId: confirming.id });
              }}
            >
              {revoke.isPending ? t('devices.revoking') : t('helpers.revokeConfirm')}
            </Button>
            <Button
              variant="secondary"
              disabled={revoke.isPending}
              onClick={() => {
                setConfirming(undefined);
              }}
            >
              {t('common:actions.cancel')}
            </Button>
          </div>
        </div>
      )}
      {helpers.isError ? (
        <ProblemAlert problem={helpers.error} onRetry={() => void helpers.refetch()} />
      ) : helpers.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : helpers.data.items.length === 0 ? (
        <p className="text-muted-foreground">{t('helpers.adminEmpty')}</p>
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('helpers.columns.signatory')}</TableHeader>
              <TableHeader>{t('helpers.columns.name')}</TableHeader>
              <TableHeader>{t('helpers.columns.status')}</TableHeader>
              <TableHeader>{t('helpers.columns.lastSeen')}</TableHeader>
              {canRevoke ? (
                <TableHeader>
                  <span className="sr-only">{t('helpers.columns.actions')}</span>
                </TableHeader>
              ) : null}
            </tr>
          </TableHead>
          <TableBody>
            {helpers.data.items.map((helper) => (
              <TableRow key={helper.id}>
                <TableCell>{helper.signatory.name}</TableCell>
                <TableCell>{helper.name}</TableCell>
                <TableCell>
                  <Badge tone={HELPER_STATUS_TONES[helper.status]}>{t(`devices.status.${helper.status}`)}</Badge>
                </TableCell>
                <TableCell>
                  {helper.lastSeenAt === undefined
                    ? t('devices.details.neverSeen')
                    : formatDateTime(helper.lastSeenAt, clock)}
                </TableCell>
                {canRevoke ? (
                  <TableCell className="text-right">
                    {helper.status === 'revoked' ? null : (
                      <Button
                        variant="ghost"
                        size="sm"
                        className="text-danger"
                        aria-label={t('helpers.adminRevokeLabel', {
                          name: helper.name,
                          signatory: helper.signatory.name,
                        })}
                        onClick={() => {
                          setDone(undefined);
                          setConfirming(helper);
                        }}
                      >
                        {t('devices.revoke')}
                      </Button>
                    )}
                  </TableCell>
                ) : null}
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </section>
  );
}
