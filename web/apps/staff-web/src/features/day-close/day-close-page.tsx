import { newIdempotencyKey } from '@labos/api-client';
import {
  type DayClose,
  type DayCloseSummary,
  type GetDayCloseSummaryParams,
  getGetDayCloseSummaryQueryKey,
  useCreateDayClose,
  useGetDayCloseSummary,
  useListUnbilledVisits,
} from '@labos/api-client/billing';
import { useListSites } from '@labos/api-client/platform';
import { formatDateTime, formatRupees, todayInIst } from '@labos/i18n';
import { Alert, Button, Card, CardContent, CardHeader, Field, Input, Select } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { browser } from '../../app/browser';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { BILLS_FEATURE, BillPermissions } from '../bills/permissions';
import { CloseForm } from './close-form';
import { DayClosePermissions } from './permissions';
import { Detail, Difference, TakingsDetails, TillDetails } from './takings';

export function DayClosePage() {
  return (
    <ScreenAccess feature={BILLS_FEATURE} permission={DayClosePermissions.close}>
      <CloseMyDay />
    </ScreenAccess>
  );
}

/**
 * The staff member's close of their day at a site (REQ-BILL-013, ADR-056): what the records expect
 * from what they took and gave back, beside what they counted, with a reason for any difference.
 */
function CloseMyDay() {
  const { t } = useTranslation(['billing', 'common']);
  const id = useId();
  const [today] = useState(todayInIst);
  const [date, setDate] = useState(today);
  const [chosenSite, setChosenSite] = useState('');
  const sites = useListSites();
  const activeSites = sites.data?.items.filter((site) => site.status === 'active') ?? [];
  const siteId = chosenSite === '' ? (activeSites[0]?.id ?? '') : chosenSite;
  const summary = useGetDayCloseSummary({ siteId, date }, { query: { enabled: siteId !== '' && date !== '' } });
  useDocumentTitle(t('dayClose.title'));

  return (
    <div className="flex max-w-4xl flex-col gap-4">
      <Card aria-labelledby={`${id}-title`}>
        <CardHeader className="flex flex-col gap-3">
          <h1 id={`${id}-title`} className="text-xl font-semibold">
            {t('dayClose.title')}
          </h1>
          <div className="flex flex-wrap gap-4 print:hidden">
            {activeSites.length > 1 ? (
              <Field id={`${id}-site`} label={t('dayClose.site')} className="w-64">
                {(control) => (
                  <Select
                    {...control}
                    value={siteId}
                    onChange={(event) => {
                      setChosenSite(event.target.value);
                    }}
                  >
                    {activeSites.map((site) => (
                      <option key={site.id} value={site.id}>
                        {site.name}
                      </option>
                    ))}
                  </Select>
                )}
              </Field>
            ) : null}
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
          </div>
        </CardHeader>
        <CardContent>
          {sites.isError ? (
            <ProblemAlert problem={sites.error} onRetry={() => void sites.refetch()} />
          ) : summary.isError ? (
            <ProblemAlert problem={summary.error} onRetry={() => void summary.refetch()} />
          ) : summary.isPending ? (
            <p aria-busy className="text-muted-foreground">
              {t('common:status.loading')}
            </p>
          ) : (
            <div className="flex flex-col gap-4">
              <TakingsDetails takings={summary.data.takings} />
              <Unbilled siteId={siteId} date={date} />
            </div>
          )}
        </CardContent>
      </Card>
      {summary.data === undefined ? null : summary.data.close === undefined ? (
        <CloseMine key={`${siteId}/${date}`} params={{ siteId, date }} summary={summary.data} />
      ) : (
        <ClosedDay close={summary.data.close} />
      )}
    </div>
  );
}

/** The visits of the day with tests on no bill, to bill before the day is closed (ADR-139). */
function Unbilled({ siteId, date }: { siteId: string; date: string }) {
  const { t } = useTranslation('billing');
  const canBill = useCan(BillPermissions.create);
  const visits = useListUnbilledVisits({ siteId, from: date, until: date }, { query: { enabled: canBill } });
  const count = visits.data?.items.length ?? 0;
  if (count === 0) return null;
  return (
    <Alert tone="warning" className="print:hidden">
      {t('dayClose.unbilled', { count })}{' '}
      <Link to="/unbilled-visits" className="font-medium underline underline-offset-4">
        {t('dayClose.seeUnbilled')}
      </Link>
    </Alert>
  );
}

interface CloseMineProps {
  /** What the day's summary was asked for with. */
  params: GetDayCloseSummaryParams;
  summary: DayCloseSummary;
}

/** What the staff member counted, closed against what is expected; the till starts with what they last left in it. */
function CloseMine({ params, summary }: CloseMineProps) {
  const queryClient = useQueryClient();
  const [idempotencyKey] = useState(newIdempotencyKey);
  const close = useCreateDayClose({
    mutation: {
      onSuccess: (closed) => {
        const queryKey = getGetDayCloseSummaryQueryKey(params);
        queryClient.setQueryData<DayCloseSummary>(queryKey, { ...summary, close: closed });
        void queryClient.invalidateQueries({ queryKey });
      },
    },
  });
  return (
    <Card>
      <CardContent className="pt-6">
        <CloseForm
          siteId={summary.site.id}
          date={summary.date}
          takings={summary.takings}
          floatPaise={summary.lastLeftPaise}
          closing={close.isPending}
          problem={close.error}
          onClose={(data) => {
            close.mutate({ data, headers: { 'Idempotency-Key': idempotencyKey } });
          }}
        />
      </CardContent>
    </Card>
  );
}

/** The close as it was made, to read and print. */
function ClosedDay({ close }: { close: DayClose }) {
  const { t } = useTranslation('billing');
  const clock = useLabClock();
  return (
    <Card>
      <CardContent className="flex flex-col gap-4 pt-6">
        <Alert tone="success">{t('dayClose.closed', { time: formatDateTime(close.closedAt, clock) })}</Alert>
        <dl className="grid gap-x-6 gap-y-4 sm:grid-cols-2">
          <Detail term={t('dayClose.form.cash')}>
            <span className="tabular-nums">{formatRupees(close.countedCashPaise)}</span>{' '}
            <Difference paise={close.cashDifferencePaise} />
          </Detail>
          <Detail term={t('dayClose.form.upi')}>
            <span className="tabular-nums">{formatRupees(close.countedUpiPaise)}</span>{' '}
            <Difference paise={close.upiDifferencePaise} />
          </Detail>
          <Detail term={t('dayClose.form.card')}>
            <span className="tabular-nums">{formatRupees(close.countedCardPaise)}</span>{' '}
            <Difference paise={close.cardDifferencePaise} />
          </Detail>
          {close.reason === undefined ? null : <Detail term={t('dayClose.form.reason')}>{close.reason}</Detail>}
          {close.closedForThemBy === undefined ? null : (
            <Detail term={t('dayClose.closedForThemBy')}>{close.closedForThemBy}</Detail>
          )}
          <TillDetails close={close} />
        </dl>
        <Button
          variant="secondary"
          className="w-fit print:hidden"
          onClick={() => {
            browser.print();
          }}
        >
          {t('dayClose.print')}
        </Button>
      </CardContent>
    </Card>
  );
}
