import { useGetWasteRegister, type WasteBag, type WasteRegister } from '@labos/api-client/statutory';
import { formatDate, formatDateTime } from '@labos/i18n';
import {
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
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { lastDays, type Period, PeriodForm } from '../../app/period-form';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useRememberedState } from '../../app/screen-memory';
import { SiteSelect } from '../analytics/site-select';
import { WastePermissions } from './permissions';
import { kilogramsOf } from './weight';

/** The longest period the register covers (server: RegisterPeriod.MAX_DAYS). */
const MAX_DAYS = 31;
const DEFAULT_DAYS = 7;

/** A site's biomedical-waste register over a period, as an inspector asks for it (ADR-109, REQ-STAT-003). */
export function WasteRegisterPage() {
  const { t } = useTranslation(['statutory', 'common']);
  useDocumentTitle(t('register.title'));
  const [siteId, setSiteId] = useRememberedState('statutory.waste.site', '');
  const [period, setPeriod] = useRememberedState<Period>('statutory.waste.period', lastDays(DEFAULT_DAYS));
  const register = useGetWasteRegister({ siteId, ...period }, { query: { enabled: siteId !== '' } });
  return (
    <ScreenAccess permission={WastePermissions.view}>
      <div className="flex max-w-5xl flex-col gap-6">
        <header className="flex flex-col gap-2">
          <h1 className="text-xl font-semibold">{t('register.title')}</h1>
          <p className="max-w-prose text-muted-foreground">{t('register.intro')}</p>
        </header>
        <div className="flex flex-wrap items-end gap-4">
          <SiteSelect siteId={siteId} onChange={setSiteId} />
          <PeriodForm period={period} onChange={setPeriod} maxDays={MAX_DAYS} />
        </div>
        {register.isError ? (
          <ProblemAlert problem={register.error} onRetry={() => void register.refetch()} />
        ) : register.data === undefined ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : register.data.bags.length === 0 && register.data.handovers.length === 0 ? (
          <p className="text-muted-foreground">{t('register.none')}</p>
        ) : (
          <Register register={register.data} />
        )}
      </div>
    </ScreenAccess>
  );
}

function Register({ register }: { register: WasteRegister }) {
  const { t } = useTranslation('statutory');
  const clock = useLabClock();
  const leftAt = new Map(register.handovers.map((handover) => [handover.id, handover.handedOverAt]));
  const status = (bag: WasteBag) => {
    if (bag.struckOut !== undefined) {
      const { reason, byName, at } = bag.struckOut;
      return t('register.struckOut', { reason, name: byName, date: formatDateTime(at, clock) });
    }
    const left = bag.handoverId === undefined ? undefined : leftAt.get(bag.handoverId);
    return left === undefined ? t('register.waiting') : t('register.handedOver', { date: formatDateTime(left, clock) });
  };
  return (
    <>
      <Section
        title={t('register.totals')}
        columns={[t('register.day'), t('bags.columns.category'), t('register.bags'), t('register.weight')]}
      >
        {register.totals.map((total) => (
          <TableRow key={`${total.day}-${total.category}`}>
            <TableCell className="tabular-nums">{formatDate(total.day)}</TableCell>
            <TableCell>{t(`categories.${total.category}`)}</TableCell>
            <TableCell className="tabular-nums">{total.bags}</TableCell>
            <TableCell className="tabular-nums">{t('weight', { kg: kilogramsOf(total.weightGrams) })}</TableCell>
          </TableRow>
        ))}
      </Section>
      <Section
        title={t('register.entries')}
        columns={[
          t('register.closed'),
          t('bags.columns.barcode'),
          t('bags.columns.category'),
          t('register.weight'),
          t('bags.columns.pretreatment'),
          t('register.by'),
          t('register.status'),
        ]}
      >
        {register.bags.map((bag) => (
          <TableRow key={bag.id}>
            <TableCell className="tabular-nums">{formatDateTime(bag.closedAt, clock)}</TableCell>
            <TableCell className={bag.struckOut === undefined ? 'font-mono' : 'font-mono line-through'}>
              {bag.barcode}
            </TableCell>
            <TableCell>{t(`categories.${bag.category}`)}</TableCell>
            <TableCell className="tabular-nums">{t('weight', { kg: kilogramsOf(bag.weightGrams) })}</TableCell>
            <TableCell>{t(`pretreatments.${bag.pretreatment}`)}</TableCell>
            <TableCell>{bag.closedByName}</TableCell>
            <TableCell>{status(bag)}</TableCell>
          </TableRow>
        ))}
      </Section>
      <Section
        title={t('register.handovers')}
        columns={[
          t('register.at'),
          t('register.facility'),
          t('register.vehicle'),
          t('register.collector'),
          t('register.receipt'),
          t('register.by'),
        ]}
      >
        {register.handovers.map((handover) => (
          <TableRow key={handover.id}>
            <TableCell className="tabular-nums">{formatDateTime(handover.handedOverAt, clock)}</TableCell>
            <TableCell>{handover.facility}</TableCell>
            <TableCell className="font-mono">{handover.vehicleNumber}</TableCell>
            <TableCell>{handover.collectorName}</TableCell>
            <TableCell className="font-mono">{handover.receiptNumber}</TableCell>
            <TableCell>{handover.handedOverByName}</TableCell>
          </TableRow>
        ))}
      </Section>
    </>
  );
}

function Section({ title, columns, children }: { title: string; columns: string[]; children: ReactNode }) {
  return (
    <Card aria-label={title}>
      <CardHeader>
        <h2 className="text-lg font-semibold">{title}</h2>
      </CardHeader>
      <CardContent>
        <Table>
          <TableHead>
            <tr>
              {columns.map((column) => (
                <TableHeader key={column}>{column}</TableHeader>
              ))}
            </tr>
          </TableHead>
          <TableBody>{children}</TableBody>
        </Table>
      </CardContent>
    </Card>
  );
}
