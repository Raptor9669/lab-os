import {
  type Device,
  type DeviceList,
  getListDevicesQueryKey,
  type Printer,
  useListDevices,
  useRemovePrinter,
  useRevokeDevice,
} from '@labos/api-client/connect';
import { useOutcome } from '@labos/api-client/outcomes';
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
import { type ReactNode, useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { EnrolDevice } from './enrol-device';
import { OfflineAlertsSection } from './offline-alerts-section';
import { ConnectPermissions, DEVICES_FEATURE } from './permissions';
import { PrinterForm } from './printer-form';
import { SigningHelpersSection } from './signing-helpers-section';

/** How often the list asks again, so a PC that connects or drops shows without a reload. */
const REFRESH_MS = 30_000;

const STATUS_TONES: Record<Device['status'], NonNullable<BadgeProps['tone']>> = {
  online: 'success',
  offline: 'warning',
  revoked: 'neutral',
};

export function DevicesPage() {
  const { t } = useTranslation('connect');
  useDocumentTitle(t('devices.title'));
  return (
    <ScreenAccess feature={DEVICES_FEATURE} permission={ConnectPermissions.viewDevices}>
      <Devices />
    </ScreenAccess>
  );
}

/** The lab's Lab Connect PCs at the user's sites, each with its printers (ADR-042). */
function Devices() {
  const { t } = useTranslation(['connect', 'common']);
  const canEnrol = useCan(ConnectPermissions.enrol);
  const [enrolling, setEnrolling] = useState(false);
  const devices = useListDevices({ query: { refetchInterval: REFRESH_MS } });

  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex max-w-3xl flex-col gap-1">
          <h1 className="text-xl font-semibold">{t('devices.title')}</h1>
          <p className="text-muted-foreground">{t('devices.intro')}</p>
        </div>
        {canEnrol && !enrolling ? (
          <Button
            variant="secondary"
            onClick={() => {
              setEnrolling(true);
            }}
          >
            {t('devices.add')}
          </Button>
        ) : null}
      </header>
      {enrolling ? (
        <EnrolDevice
          onClose={() => {
            setEnrolling(false);
            void devices.refetch();
          }}
        />
      ) : null}
      {devices.isError ? (
        <ProblemAlert problem={devices.error} onRetry={() => void devices.refetch()} />
      ) : devices.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : devices.data.items.length === 0 ? (
        <p className="text-muted-foreground">{t('devices.empty')}</p>
      ) : (
        devices.data.items.map((device) => <DeviceCard key={device.id} device={device} />)
      )}
      <OfflineAlertsSection />
      <SigningHelpersSection />
    </div>
  );
}

/** One PC: how it is, its printers, and the ways to change them or revoke it. */
function DeviceCard({ device }: { device: Device }) {
  const { t } = useTranslation(['connect', 'common']);
  const titleId = useId();
  const clock = useLabClock();
  const queryClient = useQueryClient();
  const canRevoke = useCan(ConnectPermissions.revoke);
  const canManage = useCan(ConnectPermissions.managePrinters);
  const [adding, setAdding] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [done, setDone] = useOutcome();
  const update = (change: (each: Device) => Device) => {
    queryClient.setQueryData<DeviceList>(getListDevicesQueryKey(), (list) =>
      list === undefined ? list : { items: list.items.map((each) => (each.id === device.id ? change(each) : each)) },
    );
  };
  const revoke = useRevokeDevice({
    mutation: {
      onSuccess: (revoked) => {
        update(() => revoked);
        setConfirming(false);
        setAdding(false);
        setDone(t('devices.revoked', { name: revoked.name }));
      },
    },
  });
  const remove = useRemovePrinter({
    mutation: {
      onSuccess: (removed) => {
        update((each) => ({ ...each, printers: each.printers.filter((printer) => printer.id !== removed.id) }));
        setDone(t('printers.removed', { name: removed.name }));
      },
    },
  });
  const active = device.status !== 'revoked';
  const offset = device.clockOffsetSeconds;

  return (
    <Card aria-labelledby={titleId} className="max-w-4xl">
      <CardHeader className="flex flex-row flex-wrap items-center gap-3">
        <h2 id={titleId} className="text-lg font-semibold">
          {device.name}
        </h2>
        <Badge tone={STATUS_TONES[device.status]}>{t(`devices.status.${device.status}`)}</Badge>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {revoke.error === null ? null : <ProblemAlert problem={revoke.error} />}
        {remove.error === null ? null : <ProblemAlert problem={remove.error} />}
        {active && device.offlineAlertedAt !== undefined ? (
          <Alert tone="warning">
            {t('devices.offlineAlerted', { time: formatDateTime(device.offlineAlertedAt, clock) })}
          </Alert>
        ) : null}
        {active && offset !== undefined && offset !== 0 ? (
          <Alert tone="warning">
            {t(offset > 0 ? 'devices.clockSlow' : 'devices.clockFast', { seconds: Math.abs(offset) })}
          </Alert>
        ) : null}
        <dl className="grid gap-x-6 gap-y-4 sm:grid-cols-3">
          <Detail term={t('devices.details.site')}>{device.site.name}</Detail>
          <Detail term={t('devices.details.lastSeen')}>
            {device.lastSeenAt === undefined
              ? t('devices.details.neverSeen')
              : formatDateTime(device.lastSeenAt, clock)}
          </Detail>
          <Detail term={t('devices.details.version')}>{device.agentVersion ?? '—'}</Detail>
          <Detail term={t('devices.details.enrolled')}>{formatDateTime(device.enrolledAt, clock)}</Detail>
          {active && device.certificateExpiresAt !== undefined ? (
            <Detail term={t('devices.details.certificate')}>
              {formatDateTime(device.certificateExpiresAt, clock)}
            </Detail>
          ) : null}
        </dl>
        <section aria-labelledby={`${titleId}-printers`} className="flex flex-col gap-3">
          <h3 id={`${titleId}-printers`} className="font-medium">
            {t('printers.title')}
          </h3>
          {device.printers.length === 0 ? (
            <p className="text-muted-foreground">{t('printers.none')}</p>
          ) : (
            <PrinterTable
              printers={device.printers}
              removing={remove.isPending ? remove.variables.printerId : undefined}
              onRemove={
                canManage && active
                  ? (printer) => {
                      setDone(undefined);
                      remove.mutate({ printerId: printer.id });
                    }
                  : undefined
              }
            />
          )}
          {!canManage || !active ? null : adding ? (
            <PrinterForm
              device={device}
              onCancel={() => {
                setAdding(false);
              }}
              onAdded={(printer) => {
                update((each) => ({ ...each, printers: [...each.printers, printer] }));
                setAdding(false);
                setDone(t('printers.added', { name: printer.name }));
              }}
            />
          ) : (
            <Button
              variant="secondary"
              className="w-fit"
              aria-label={t('printers.addLabel', { name: device.name })}
              onClick={() => {
                setDone(undefined);
                setAdding(true);
              }}
            >
              {t('printers.add')}
            </Button>
          )}
        </section>
        {!canRevoke || !active ? null : confirming ? (
          <div role="group" aria-labelledby={`${titleId}-revoke`} className="flex flex-col gap-3">
            <p id={`${titleId}-revoke`} className="font-medium">
              {t('devices.revokeQuestion', { name: device.name })}
            </p>
            <div className="flex gap-3">
              <Button
                variant="danger"
                disabled={revoke.isPending}
                onClick={() => {
                  revoke.mutate({ deviceId: device.id });
                }}
              >
                {revoke.isPending ? t('devices.revoking') : t('devices.revokeConfirm')}
              </Button>
              <Button
                variant="secondary"
                disabled={revoke.isPending}
                onClick={() => {
                  setConfirming(false);
                }}
              >
                {t('common:actions.cancel')}
              </Button>
            </div>
          </div>
        ) : (
          <Button
            variant="ghost"
            className="w-fit text-danger"
            aria-label={t('devices.revokeLabel', { name: device.name })}
            onClick={() => {
              setDone(undefined);
              setConfirming(true);
            }}
          >
            {t('devices.revoke')}
          </Button>
        )}
      </CardContent>
    </Card>
  );
}

interface PrinterTableProps {
  printers: Printer[];
  /** Removes a printer; absent for staff who don't manage printers, and on a revoked PC. */
  onRemove: ((printer: Printer) => void) | undefined;
  /** The printer being removed. */
  removing: string | undefined;
}

function PrinterTable({ printers, onRemove, removing }: PrinterTableProps) {
  const { t } = useTranslation('connect');
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('printers.columns.name')}</TableHeader>
          <TableHeader>{t('printers.columns.kind')}</TableHeader>
          <TableHeader>{t('printers.columns.address')}</TableHeader>
          {onRemove === undefined ? null : (
            <TableHeader>
              <span className="sr-only">{t('printers.columns.actions')}</span>
            </TableHeader>
          )}
        </tr>
      </TableHead>
      <TableBody>
        {printers.map((printer) => (
          <TableRow key={printer.id}>
            <TableCell>{printer.name}</TableCell>
            <TableCell>
              {printer.language === undefined
                ? t('printers.kinds.report')
                : t('printers.kindWithLanguage', { language: t(`printers.languages.${printer.language}`) })}
            </TableCell>
            <TableCell className="font-mono">
              {printer.queue === undefined
                ? `${printer.host ?? ''}:${String(printer.port ?? '')}`
                : printer.tray === undefined
                  ? printer.queue
                  : t('printers.queueAndTray', { queue: printer.queue, tray: printer.tray })}
            </TableCell>
            {onRemove === undefined ? null : (
              <TableCell className="text-right">
                <Button
                  variant="ghost"
                  size="sm"
                  disabled={removing !== undefined}
                  aria-label={t('printers.removeLabel', { name: printer.name })}
                  onClick={() => {
                    onRemove(printer);
                  }}
                >
                  {t('printers.remove')}
                </Button>
              </TableCell>
            )}
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}

function Detail({ term, children }: { term: string; children: ReactNode }) {
  return (
    <div className="flex flex-col gap-1">
      <dt className="text-sm text-muted-foreground">{term}</dt>
      <dd>{children}</dd>
    </div>
  );
}
