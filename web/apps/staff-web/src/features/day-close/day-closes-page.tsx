import { newIdempotencyKey } from '@labos/api-client';
import {
  type DayClose,
  getListDayClosesQueryKey,
  type UnclosedDay,
  useCreateDayCloseFor,
  useListDayCloses,
} from '@labos/api-client/billing';
import { useListSites } from '@labos/api-client/platform';
import { formatDateTime, formatRupees, formatSignedRupees, todayInIst } from '@labos/i18n';
import {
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
import { Fragment, useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { BILLS_FEATURE } from '../bills/permissions';
import { CloseForm } from './close-form';
import { DayClosePermissions } from './permissions';
import { Difference, TillDetails } from './takings';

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
            <Unclosed date={date} days={closes.data.unclosed} />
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
              <TableHeader className="text-right">{t('dayCloses.columns.card')}</TableHeader>
              <TableHeader>{t('dayCloses.columns.till')}</TableHeader>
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
                <TableCell className="text-right tabular-nums">
                  {t('dayCloses.counted', {
                    counted: formatRupees(close.countedCardPaise),
                    expected: formatSignedRupees(close.takings.expectedCardPaise),
                  })}{' '}
                  <Difference paise={close.cardDifferencePaise} />
                </TableCell>
                <TableCell>
                  <dl className="flex flex-col gap-1">
                    <TillDetails close={close} />
                  </dl>
                </TableCell>
                <TableCell>{close.reason ?? '—'}</TableCell>
                <TableCell>
                  {formatDateTime(close.closedAt, clock)}
                  {close.closedForThemBy === undefined ? null : (
                    <>
                      {' '}
                      <span className="block text-sm text-muted-foreground">
                        {t('dayCloses.closedForThemBy', { name: close.closedForThemBy })}
                      </span>
                    </>
                  )}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </section>
  );
}

function Unclosed({ date, days }: { date: string; days: UnclosedDay[] }) {
  const { t } = useTranslation('billing');
  const titleId = useId();
  const canClose = useCan(DayClosePermissions.closeForOthers);
  const [closing, setClosing] = useState<string>();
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
              <TableHeader className="text-right">{t('dayClose.takings.expectedCard')}</TableHeader>
              <TableHeader className="text-right">{t('dayClose.takings.bills')}</TableHeader>
              <TableHeader>
                <span className="sr-only">{t('dayCloses.columns.actions')}</span>
              </TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {days.map((day) => {
              const key = `${day.site.id}/${day.userId}`;
              const name = day.name ?? '—';
              return (
                <Fragment key={key}>
                  <TableRow>
                    <TableCell className="font-medium">{name}</TableCell>
                    <TableCell>{day.site.name}</TableCell>
                    <TableCell className="text-right tabular-nums">
                      {formatSignedRupees(day.takings.expectedCashPaise)}
                    </TableCell>
                    <TableCell className="text-right tabular-nums">
                      {formatSignedRupees(day.takings.expectedUpiPaise)}
                    </TableCell>
                    <TableCell className="text-right tabular-nums">
                      {formatSignedRupees(day.takings.expectedCardPaise)}
                    </TableCell>
                    <TableCell className="text-right tabular-nums">{day.takings.billsCount}</TableCell>
                    <TableCell className="text-right">
                      {canClose && closing !== key ? (
                        <Button
                          size="sm"
                          variant="secondary"
                          aria-label={t('dayCloses.closeFor', { name })}
                          onClick={() => {
                            setClosing(key);
                          }}
                        >
                          {t('dayCloses.close')}
                        </Button>
                      ) : null}
                    </TableCell>
                  </TableRow>
                  {closing === key ? (
                    <TableRow>
                      <TableCell colSpan={7}>
                        <CloseTheirs date={date} day={day} name={name} />
                      </TableCell>
                    </TableRow>
                  ) : null}
                </Fragment>
              );
            })}
          </TableBody>
        </Table>
      )}
    </section>
  );
}

/** A supervisor's close of the day of someone who can't, as they count what was left (ADR-139). */
function CloseTheirs({ date, day, name }: { date: string; day: UnclosedDay; name: string }) {
  const queryClient = useQueryClient();
  const [idempotencyKey] = useState(newIdempotencyKey);
  const close = useCreateDayCloseFor({
    mutation: {
      onSuccess: () => void queryClient.invalidateQueries({ queryKey: getListDayClosesQueryKey() }),
    },
  });
  return (
    <CloseForm
      siteId={day.site.id}
      date={date}
      takings={day.takings}
      floatPaise={0}
      forName={name}
      closing={close.isPending}
      problem={close.error}
      onClose={(typed) => {
        close.mutate({
          data: { ...typed, userId: day.userId },
          headers: { 'Idempotency-Key': idempotencyKey },
        });
      }}
    />
  );
}
