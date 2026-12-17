import { newIdempotencyKey } from '@labos/api-client';
import {
  getGetThisDeviceQueryKey,
  getListSharedDevicesQueryKey,
  type SharedDevice,
  type Site,
  useEnrolSharedDevice,
  useListSharedDevices,
  useListSites,
  useRetireSharedDevice,
} from '@labos/api-client/platform';
import { formatDateTime } from '@labos/i18n';
import {
  Alert,
  Badge,
  Button,
  Card,
  CardContent,
  CardHeader,
  Field,
  Input,
  Select,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { type SyntheticEvent, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useThisDevice } from '../../app/shared-pc';
import { SharedPcPermissions } from './permissions';

/** As the server allows: a PC's name is at most 60 characters. */
const MAX_NAME = 60;

export function SharedPcsPage() {
  const { t } = useTranslation('platform');
  useDocumentTitle(t('sharedPcs.title'));
  return (
    <ScreenAccess permission={SharedPcPermissions.manage}>
      <SharedPcs />
    </ScreenAccess>
  );
}

/** The lab's shared PCs (ADR-060): enrolling the PC the admin is at, and retiring one. */
function SharedPcs() {
  const { t } = useTranslation(['platform', 'common']);
  const devices = useListSharedDevices();
  const sites = useListSites();
  const thisDevice = useThisDevice();
  const openSites = sites.data?.items.filter((site) => site.status === 'active') ?? [];
  const thisId = thisDevice.data?.id;

  return (
    <div className="flex max-w-4xl flex-col gap-6">
      <Card>
        <CardHeader className="flex flex-col gap-2">
          <h1 className="text-xl font-semibold">{t('sharedPcs.title')}</h1>
          <p className="text-muted-foreground">{t('sharedPcs.intro')}</p>
        </CardHeader>
        <CardContent className="flex flex-col gap-4">
          {thisDevice.data === undefined ? null : (
            <Alert tone="info">{t('sharedPcs.thisPcIs', { name: thisDevice.data.name })}</Alert>
          )}
          {devices.isError ? (
            <ProblemAlert problem={devices.error} onRetry={() => void devices.refetch()} />
          ) : devices.isPending ? (
            <p aria-busy className="text-muted-foreground">
              {t('common:status.loading')}
            </p>
          ) : devices.data.items.length === 0 ? (
            <p className="text-muted-foreground">{t('sharedPcs.empty')}</p>
          ) : (
            <DeviceTable devices={devices.data.items} sites={sites.data?.items ?? []} thisId={thisId} />
          )}
        </CardContent>
      </Card>
      {thisId === undefined && !thisDevice.isPending ? <EnrolThisPc sites={openSites} /> : null}
    </div>
  );
}

interface DeviceTableProps {
  devices: readonly SharedDevice[];
  sites: readonly Site[];
  thisId: string | undefined;
}

function DeviceTable({ devices, sites, thisId }: DeviceTableProps) {
  const { t } = useTranslation('platform');
  const clock = useLabClock();
  const siteName = (id: string) => sites.find((site) => site.id === id)?.name ?? '';
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('sharedPcs.columns.pc')}</TableHeader>
          <TableHeader>{t('sharedPcs.columns.site')}</TableHeader>
          <TableHeader>{t('sharedPcs.columns.enrolled')}</TableHeader>
          <TableHeader>{t('sharedPcs.columns.onShift')}</TableHeader>
          <TableHeader>
            <span className="sr-only">{t('sharedPcs.columns.actions')}</span>
          </TableHeader>
        </tr>
      </TableHead>
      <TableBody>
        {devices.map((device) => (
          <TableRow key={device.id}>
            <TableCell>
              {device.name}
              {device.id === thisId ? (
                <>
                  {' '}
                  <Badge tone="info">{t('sharedPcs.thisPc')}</Badge>
                </>
              ) : null}
            </TableCell>
            <TableCell>{siteName(device.siteId)}</TableCell>
            <TableCell>{formatDateTime(device.enrolledAt, clock)}</TableCell>
            <TableCell>{device.openShifts}</TableCell>
            <TableCell>
              <Retire device={device} />
            </TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}

/** Retiring takes a second press, since everyone on shift at the PC must then sign in fully. */
function Retire({ device }: { device: SharedDevice }) {
  const { t } = useTranslation(['platform', 'common']);
  const queryClient = useQueryClient();
  const [confirming, setConfirming] = useState(false);
  const retire = useRetireSharedDevice({
    mutation: {
      onSuccess: () => {
        void queryClient.invalidateQueries({ queryKey: getListSharedDevicesQueryKey() });
        void queryClient.invalidateQueries({ queryKey: getGetThisDeviceQueryKey() });
      },
    },
  });
  if (!confirming) {
    return (
      <Button
        variant="secondary"
        size="sm"
        onClick={() => {
          setConfirming(true);
        }}
      >
        <span className="sr-only">{device.name}: </span>
        {t('sharedPcs.retire.start')}
      </Button>
    );
  }
  return (
    <div className="flex flex-col gap-2">
      <p className="text-sm">{t('sharedPcs.retire.confirm', { count: device.openShifts })}</p>
      <div className="flex gap-2">
        <Button
          variant="primary"
          size="sm"
          disabled={retire.isPending}
          onClick={() => {
            retire.mutate({ deviceId: device.id });
          }}
        >
          {t('sharedPcs.retire.submit', { name: device.name })}
        </Button>
        <Button
          variant="ghost"
          size="sm"
          onClick={() => {
            setConfirming(false);
          }}
        >
          {t('common:actions.cancel')}
        </Button>
      </div>
      {retire.error === null ? null : <ProblemAlert problem={retire.error} />}
    </div>
  );
}

/** Enrols the PC the admin is at: the server gives this browser the PC's cookie. */
function EnrolThisPc({ sites }: { sites: readonly Site[] }) {
  const { t } = useTranslation('platform');
  const queryClient = useQueryClient();
  const [name, setName] = useState('');
  const [siteId, setSiteId] = useState(sites.length === 1 ? (sites[0]?.id ?? '') : '');
  const [idempotencyKey, setIdempotencyKey] = useState(newIdempotencyKey);
  const enrol = useEnrolSharedDevice({
    mutation: {
      onSuccess: () => {
        setName('');
        setIdempotencyKey(newIdempotencyKey());
        void queryClient.invalidateQueries({ queryKey: getListSharedDevicesQueryKey() });
        void queryClient.invalidateQueries({ queryKey: getGetThisDeviceQueryKey() });
      },
    },
  });
  const nameError = enrol.error?.errorFor('name');
  const siteError = enrol.error?.errorFor('siteId');

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    enrol.mutate({ data: { name: name.trim(), siteId }, headers: { 'Idempotency-Key': idempotencyKey } });
  };

  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h2 className="text-lg font-semibold">{t('sharedPcs.enrol.title')}</h2>
        <p className="text-muted-foreground">{t('sharedPcs.enrol.body')}</p>
      </CardHeader>
      <CardContent>
        <form className="flex flex-col gap-4" onSubmit={submit}>
          <Field
            id="shared-pc-name"
            label={t('sharedPcs.enrol.name')}
            hint={t('sharedPcs.enrol.nameHint')}
            error={nameError === undefined ? undefined : t('sharedPcs.enrol.nameRequired', { max: MAX_NAME })}
            required
            className="max-w-md"
          >
            {(control) => (
              <Input
                {...control}
                value={name}
                maxLength={MAX_NAME}
                autoComplete="off"
                onChange={(event) => {
                  setName(event.target.value);
                }}
              />
            )}
          </Field>
          <Field
            id="shared-pc-site"
            label={t('sharedPcs.enrol.site')}
            error={siteError === undefined ? undefined : t('sharedPcs.enrol.siteClosed')}
            required
            className="max-w-md"
          >
            {(control) => (
              <Select
                {...control}
                value={siteId}
                onChange={(event) => {
                  setSiteId(event.target.value);
                }}
              >
                <option value="">{t('sharedPcs.enrol.chooseSite')}</option>
                {sites.map((site) => (
                  <option key={site.id} value={site.id}>
                    {site.name}
                  </option>
                ))}
              </Select>
            )}
          </Field>
          {enrol.error === null || nameError !== undefined || siteError !== undefined ? null : (
            <ProblemAlert problem={enrol.error} />
          )}
          <div>
            <Button type="submit" variant="primary" disabled={name.trim() === '' || siteId === '' || enrol.isPending}>
              {t('sharedPcs.enrol.submit')}
            </Button>
          </div>
        </form>
      </CardContent>
    </Card>
  );
}
