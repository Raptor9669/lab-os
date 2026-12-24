import { type Device, useListLabDevices } from '@labos/api-client/connect';
import { useListFailedMessages } from '@labos/api-client/integration';
import { formatDateTime } from '@labos/i18n';
import {
  Alert,
  Badge,
  type BadgeProps,
  Card,
  CardContent,
  CardHeader,
  CardTitle,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { ServicePermissions } from './permissions';

const DEVICE_TONES: Record<Device['status'], BadgeProps['tone']> = {
  online: 'success',
  offline: 'warning',
  revoked: 'neutral',
};

/** How a lab's services are doing, none of it patient data: its Lab Connect devices and its failed messages (ADR-035). */
export function LabServices({ labId }: { labId: string }) {
  const canViewDevices = useCan(ServicePermissions.viewDevices);
  const canViewFailedMessages = useCan(ServicePermissions.viewFailedMessages);
  return (
    <>
      {canViewDevices ? <Devices labId={labId} /> : null}
      {canViewFailedMessages ? <FailedMessages labId={labId} /> : null}
    </>
  );
}

/** The lab's Lab Connect PCs, as its lab admin sees them: status, version, clock and printers. */
function Devices({ labId }: { labId: string }) {
  const { t } = useTranslation(['ops', 'common']);
  const headingId = useId();
  const devices = useListLabDevices(labId);
  return (
    <Card aria-labelledby={headingId}>
      <CardHeader>
        <CardTitle id={headingId}>{t('lab.devices.title')}</CardTitle>
      </CardHeader>
      <CardContent>
        {devices.isError ? (
          <ProblemAlert problem={devices.error} onRetry={() => void devices.refetch()} />
        ) : devices.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : devices.data.items.length === 0 ? (
          <p className="text-sm">{t('lab.devices.none')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('lab.devices.columns.device')}</TableHeader>
                <TableHeader>{t('lab.devices.columns.status')}</TableHeader>
                <TableHeader>{t('lab.devices.columns.version')}</TableHeader>
                <TableHeader>{t('lab.devices.columns.printers')}</TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {devices.data.items.map((device) => (
                <TableRow key={device.id}>
                  <TableCell>
                    <span className="flex flex-col">
                      <span>{device.name}</span>
                      <span className="text-sm text-muted-foreground">{device.site.name}</span>
                    </span>
                  </TableCell>
                  <TableCell>
                    <span className="flex flex-col items-start gap-1">
                      <Badge tone={DEVICE_TONES[device.status]}>{t(`lab.devices.statuses.${device.status}`)}</Badge>
                      <span className="text-sm text-muted-foreground">
                        {device.lastSeenAt === undefined
                          ? t('lab.devices.neverSeen')
                          : t('lab.devices.lastSeen', { time: formatDateTime(device.lastSeenAt, '24h') })}
                      </span>
                      {device.clockOffsetSeconds === undefined ? null : (
                        <span className="text-sm text-warning">
                          {t('lab.devices.clockOff', { seconds: device.clockOffsetSeconds })}
                        </span>
                      )}
                    </span>
                  </TableCell>
                  <TableCell>{device.agentVersion ?? t('lab.devices.noVersion')}</TableCell>
                  <TableCell>
                    {device.printers.length === 0
                      ? t('lab.devices.noPrinters')
                      : device.printers.map((printer) => printer.name).join(', ')}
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

/** The lab's messages that failed for good: the channel, template and kind of failure, never who to or what. */
function FailedMessages({ labId }: { labId: string }) {
  const { t } = useTranslation(['ops', 'common']);
  const headingId = useId();
  const messages = useListFailedMessages(labId);
  return (
    <Card aria-labelledby={headingId}>
      <CardHeader>
        <CardTitle id={headingId}>{t('lab.failedMessages.title')}</CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        <p className="text-sm text-muted-foreground">{t('lab.failedMessages.intro')}</p>
        {messages.data?.more === true ? <Alert tone="warning">{t('common:list.more')}</Alert> : null}
        {messages.isError ? (
          <ProblemAlert problem={messages.error} onRetry={() => void messages.refetch()} />
        ) : messages.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : messages.data.items.length === 0 ? (
          <p className="text-sm">{t('lab.failedMessages.none')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('lab.failedMessages.columns.failedAt')}</TableHeader>
                <TableHeader>{t('lab.failedMessages.columns.template')}</TableHeader>
                <TableHeader>{t('lab.failedMessages.columns.channel')}</TableHeader>
                <TableHeader className="text-right">{t('lab.failedMessages.columns.attempts')}</TableHeader>
                <TableHeader>{t('lab.failedMessages.columns.error')}</TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {messages.data.items.map((message) => (
                <TableRow key={message.id}>
                  <TableCell>{formatDateTime(message.failedAt, '24h')}</TableCell>
                  <TableCell className="font-mono text-sm">{message.template}</TableCell>
                  <TableCell>{t(`lab.failedMessages.channels.${message.channel}`)}</TableCell>
                  <TableCell className="text-right tabular-nums">{message.attempts}</TableCell>
                  <TableCell className="font-mono text-sm break-all">
                    {message.lastError ?? t('lab.failedMessages.noError')}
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
