import { type DayClose, type UnclosedDay, useListDayCloses } from '@labos/api-client/billing';
import { useListSites } from '@labos/api-client/platform';
import { formatDateTime, formatRupees, formatSignedRupees, todayInIst } from '@labos/i18n';
import {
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
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { BILLS_FEATURE } from '../bills/permissions';
import { DayClosePermissions } from './permissions';
import { Difference } from './takings';

export function DayClosesPage() {
  return (
    <ScreenAccess feature={BILLS_FEATURE} permission={DayClosePermissions.view}>
      <DayCloses />
    </ScreenAccess>
  );
}

/** A day's closes at the supervisor's sites, with their differences, and who took money without closing (ADR-056). */
function DayCloses() {
  const { t } = useTranslation(['billing', 'common']);
  const id = useId();
  const [today] = useState(todayInIst);
  const [date, setDate] = useState(today);
  const [siteId, setSiteId] = useState('');
  const sites = useListSites();
  const activeSites = sites.data?.items.filter((site) => site.status === 'active') ?? [];
  const closes = useListDayCloses(siteId === '' ? { date } : { date, siteId }, { query: { enabled: date !== '' } });
  useDocumentTitle(t('dayCloses.title'));

  return (
    <Card aria-labelledby={`${id}-title`}>
      <CardHeader className="flex flex-col gap-3">
        <h1 id={`${id}-title`} className="text-xl font-semibold">
          {t('dayCloses.title')}
        </h1>
        <div className="flex flex-wrap gap-4">
          <Field id={`${id}-date`} label={t('dayClose.date')} className="w-48">
            {(control) => (
              <Input
                {...control}
                type="date"
                value={date}
                max={today}
                onChange={(event) => {
                  setDate(event.target.value);
                }}
              />
            )}
          </Field>
          {activeSites.length > 1 ? (
            <Field id={`${id}-site`} label={t('dayClose.site')} className="w-64">
              {(control) => (
                <Select
                  {...control}
                  value={siteId}
                  onChange={(event) => {
                    setSiteId(event.target.value);
                  }}
                >
                  <option value="">{t('dues.allSites')}</option>
                  {activeSites.map((site) => (
                    <option key={site.id} value={site.id}>
                      {site.name}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
          ) : null}
        </div>
      </CardHeader>
      <CardContent className="flex flex-col gap-6">
        {closes.isError ? (
          <ProblemAlert problem={closes.error} onRetry={() => void closes.refetch()} />
        ) : closes.isPending ? (
          <p aria-busy className="text-muted-foreground">
            {t('common:status.loading')}
          </p>
        ) : (
          <>
            <Closed closes={closes.data.closes} />
            <Unclosed days={closes.data.unclosed} />
          </>
        )}
      </CardContent>
    </Card>
  );
}

function Closed({ closes }: { closes: DayClose[] }) {
  const { t } = useTranslation('billing');
  const clock = useLabClock();
  const titleId = useId();
  return (
    <section aria-labelledby={titleId} className="flex flex-col gap-2">
      <h2 id={titleId} className="font-medium">
        {t('dayCloses.closed')}
      </h2>
      {closes.length === 0 ? (
        <p className="text-sm text-muted-foreground">{t('dayCloses.noneClosed')}</p>
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('dayCloses.columns.person')}</TableHeader>
              <TableHeader>{t('dayCloses.columns.site')}</TableHeader>
              <TableHeader className="text-right">{t('dayCloses.columns.cash')}</TableHeader>
              <TableHeader className="text-right">{t('dayCloses.columns.upi')}</TableHeader>
              <TableHeader>{t('dayCloses.columns.reason')}</TableHeader>
              <TableHeader>{t('dayCloses.columns.closedAt')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {closes.map((close) => (
              <TableRow key={close.id}>
                <TableCell className="font-medium">{close.closedBy ?? '—'}</TableCell>
                <TableCell>{close.site.name}</TableCell>
                <TableCell className="text-right tabular-nums">
                  {t('dayCloses.counted', {
                    counted: formatRupees(close.countedCashPaise),
                    expected: formatSignedRupees(close.takings.expectedCashPaise),
                  })}{' '}
                  <Difference paise={close.cashDifferencePaise} />
                </TableCell>
                <TableCell className="text-right tabular-nums">
                  {t('dayCloses.counted', {
                    counted: formatRupees(close.countedUpiPaise),
                    expected: formatSignedRupees(close.takings.expectedUpiPaise),
                  })}{' '}
                  <Difference paise={close.upiDifferencePaise} />
                </TableCell>
                <TableCell>{close.reason ?? '—'}</TableCell>
                <TableCell>{formatDateTime(close.closedAt, clock)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </section>
  );
}

function Unclosed({ days }: { days: UnclosedDay[] }) {
  const { t } = useTranslation('billing');
  const titleId = useId();
  return (
    <section aria-labelledby={titleId} className="flex flex-col gap-2">
      <h2 id={titleId} className="font-medium">
        {t('dayCloses.unclosed')}
      </h2>
      {days.length === 0 ? (
        <p className="text-sm text-muted-foreground">{t('dayCloses.allClosed')}</p>
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('dayCloses.columns.person')}</TableHeader>
              <TableHeader>{t('dayCloses.columns.site')}</TableHeader>
              <TableHeader className="text-right">{t('dayClose.takings.expectedCash')}</TableHeader>
              <TableHeader className="text-right">{t('dayClose.takings.expectedUpi')}</TableHeader>
              <TableHeader className="text-right">{t('dayClose.takings.bills')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {days.map((day) => (
              <TableRow key={`${day.site.id}/${day.userId}`}>
                <TableCell className="font-medium">{day.name ?? '—'}</TableCell>
                <TableCell>{day.site.name}</TableCell>
                <TableCell className="text-right tabular-nums">
                  {formatSignedRupees(day.takings.expectedCashPaise)}
                </TableCell>
                <TableCell className="text-right tabular-nums">
                  {formatSignedRupees(day.takings.expectedUpiPaise)}
                </TableCell>
                <TableCell className="text-right tabular-nums">{day.takings.billsCount}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </section>
  );
}
