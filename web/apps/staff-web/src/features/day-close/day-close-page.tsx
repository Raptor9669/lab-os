import { zodResolver } from '@hookform/resolvers/zod';
import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  type DayClose,
  type DayCloseSummary,
  type GetDayCloseSummaryParams,
  type NewDayClose,
  getGetDayCloseSummaryQueryKey,
  useCreateDayClose,
  useGetDayCloseSummary,
} from '@labos/api-client/billing';
import { useListSites } from '@labos/api-client/platform';
import { formatDateTime, formatRupees, todayInIst } from '@labos/i18n';
import { Alert, Button, Card, CardContent, CardHeader, Field, Input, Select, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { browser } from '../../app/browser';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { BILLS_FEATURE } from '../bills/permissions';
import {
  type DayCloseValues,
  MAX_CLOSE_REASON,
  dayCloseSchema,
  differences,
  isDayCloseValidationKey,
  serverDayCloseError,
} from './day-close-form';
import { DayClosePermissions } from './permissions';
import { Detail, Difference, TakingsDetails } from './takings';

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
            <TakingsDetails takings={summary.data.takings} />
          )}
        </CardContent>
      </Card>
      {summary.data === undefined ? null : summary.data.close === undefined ? (
        <CloseForm key={`${siteId}/${date}`} params={{ siteId, date }} summary={summary.data} />
      ) : (
        <ClosedDay close={summary.data.close} />
      )}
    </div>
  );
}

interface CloseFormProps {
  /** What the day's summary was asked for with. */
  params: GetDayCloseSummaryParams;
  summary: DayCloseSummary;
}

/** What the staff member counted, closed against what is expected. */
function CloseForm({ params, summary }: CloseFormProps) {
  const { t } = useTranslation(['billing', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [idempotencyKey] = useState(newIdempotencyKey);
  const { takings } = summary;
  const form = useForm<DayCloseValues, unknown, NewDayClose>({
    resolver: zodResolver(dayCloseSchema(summary.site.id, summary.date, takings)),
    defaultValues: { cash: '', upi: '', reason: '' },
    mode: 'onTouched',
  });
  const counted = useWatch({ control: form.control, name: ['cash', 'upi'] });
  const difference = differences({ cash: counted[0], upi: counted[1] }, takings);
  const needsReason = (difference.cash ?? 0) !== 0 || (difference.upi ?? 0) !== 0;
  const errors = form.formState.errors;
  const message = (key: string | undefined) =>
    key === undefined
      ? undefined
      : isDayCloseValidationKey(key)
        ? t(`dayClose.validation.${key}`)
        : t('common:errors.fallback');
  const close = useCreateDayClose({
    mutation: {
      onSuccess: (closed) => {
        const queryKey = getGetDayCloseSummaryQueryKey(params);
        queryClient.setQueryData<DayCloseSummary>(queryKey, { ...summary, close: closed });
        void queryClient.invalidateQueries({ queryKey });
      },
      onError: (problem) => {
        if (!(problem instanceof ApiProblem)) return;
        problem.errors.forEach((error) => {
          const placed = serverDayCloseError(error.field, error.code);
          if (placed !== null) form.setError(placed.field, { message: placed.message }, { shouldFocus: true });
        });
      },
    },
  });
  const placed =
    close.error instanceof ApiProblem &&
    close.error.errors.some((error) => serverDayCloseError(error.field, error.code));

  return (
    <Card>
      <CardContent className="pt-6">
        <form
          noValidate
          aria-labelledby={`${id}-title`}
          className="flex flex-col gap-4"
          onSubmit={(event) => {
            void form.handleSubmit((values) => {
              close.mutate({ data: values, headers: { 'Idempotency-Key': idempotencyKey } });
            })(event);
          }}
        >
          <h2 id={`${id}-title`} className="font-medium">
            {t('dayClose.form.title')}
          </h2>
          <p className="text-sm text-muted-foreground">{t('dayClose.form.hint')}</p>
          {close.error === null || placed ? null : <ProblemAlert problem={close.error} />}
          <div className="grid gap-4 sm:grid-cols-2">
            <Field
              id={`${id}-cash`}
              label={t('dayClose.form.cash')}
              hint={difference.cash === undefined ? undefined : <Difference paise={difference.cash} />}
              error={message(errors.cash?.message)}
              required
            >
              {(control) => <Input {...control} {...form.register('cash')} inputMode="decimal" className="max-w-40" />}
            </Field>
            <Field
              id={`${id}-upi`}
              label={t('dayClose.form.upi')}
              hint={difference.upi === undefined ? undefined : <Difference paise={difference.upi} />}
              error={message(errors.upi?.message)}
              required
            >
              {(control) => <Input {...control} {...form.register('upi')} inputMode="decimal" className="max-w-40" />}
            </Field>
          </div>
          {needsReason ? (
            <Field
              id={`${id}-reason`}
              label={t('dayClose.form.reason')}
              hint={t('dayClose.form.reasonHint')}
              error={message(errors.reason?.message)}
              required
            >
              {(control) => (
                <Textarea {...control} {...form.register('reason')} maxLength={MAX_CLOSE_REASON} rows={2} />
              )}
            </Field>
          ) : null}
          <Button type="submit" className="w-fit" disabled={close.isPending}>
            {close.isPending ? t('dayClose.form.closing') : t('dayClose.form.submit')}
          </Button>
        </form>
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
          {close.reason === undefined ? null : <Detail term={t('dayClose.form.reason')}>{close.reason}</Detail>}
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
