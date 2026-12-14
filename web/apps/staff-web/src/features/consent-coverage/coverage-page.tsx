import {
  type ConsentCoverage,
  getListPatientsWithoutConsentQueryKey,
  listPatientsWithoutConsent,
  useGetConsentCoverage,
} from '@labos/api-client/consent';
import { formatDate, formatDateTime, formatNumber, formatShare, parseDate, todayInIst } from '@labos/i18n';
import {
  Button,
  Card,
  CardContent,
  CardHeader,
  Field,
  Input,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useInfiniteQuery } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useRememberedState } from '../../app/screen-memory';
import { ConsentPermissions } from '../privacy-notice/permissions';

/** The period shown first: the last 30 days, today included. */
const DEFAULT_DAYS = 30;
/** The longest period the server reports on: a year, leap day included. */
const MAX_DAYS = 366;
const PAGE_SIZE = 50;
const DAY_MS = 24 * 60 * 60 * 1000;

interface Period {
  from: string;
  until: string;
}

export function ConsentCoveragePage() {
  return (
    <ScreenAccess permission={ConsentPermissions.viewCoverage}>
      <Coverage />
    </ScreenAccess>
  );
}

/**
 * How many of the patients registered each day have consent, by the channel it came through, and
 * who has none (REQ-CONS-011): for the lab admin and the quality manager to see that consent is
 * taken for every registration, and to follow up those it wasn't.
 */
function Coverage() {
  const { t } = useTranslation(['consent', 'common']);
  const [period, setPeriod] = useRememberedState<Period>('consent.coverage.period', lastDays(DEFAULT_DAYS));
  const coverage = useGetConsentCoverage(period);
  useDocumentTitle(t('coverage.title'));

  return (
    <div className="flex flex-col gap-6">
      <div className="flex max-w-prose flex-col gap-1">
        <h1 className="text-xl font-semibold">{t('coverage.title')}</h1>
        <p className="text-muted-foreground">{t('coverage.intro')}</p>
      </div>
      <PeriodForm period={period} onChange={setPeriod} />
      <section aria-live="polite" aria-busy={coverage.isFetching} className="flex flex-col gap-6">
        {coverage.isError ? (
          <ProblemAlert problem={coverage.error} onRetry={() => void coverage.refetch()} />
        ) : coverage.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : (
          <>
            <Totals coverage={coverage.data} />
            <Days coverage={coverage.data} />
          </>
        )}
      </section>
      <WithoutConsent period={period} />
    </div>
  );
}

interface PeriodProblems {
  from?: string;
  until?: string;
}

function PeriodForm({ period, onChange }: { period: Period; onChange: (period: Period) => void }) {
  const { t } = useTranslation('consent');
  const [from, setFrom] = useState(formatDate(period.from));
  const [until, setUntil] = useState(formatDate(period.until));
  const [problems, setProblems] = useState<PeriodProblems>({});
  const fromInput = useRef<HTMLInputElement>(null);
  const untilInput = useRef<HTMLInputElement>(null);

  const submit = () => {
    const fromDate = parseDate(from);
    const untilDate = parseDate(until);
    const found: PeriodProblems = {
      ...(fromDate === undefined ? { from: t('coverage.period.dateInvalid') } : {}),
      ...(untilDate === undefined
        ? { until: t('coverage.period.dateInvalid') }
        : fromDate === undefined
          ? {}
          : untilDate < fromDate
            ? { until: t('coverage.period.untilBeforeFrom') }
            : daysIn({ from: fromDate, until: untilDate }) > MAX_DAYS
              ? { until: t('coverage.period.tooLong') }
              : {}),
    };
    setProblems(found);
    if (found.from !== undefined) fromInput.current?.focus();
    else if (found.until !== undefined) untilInput.current?.focus();
    else if (fromDate !== undefined && untilDate !== undefined) onChange({ from: fromDate, until: untilDate });
  };

  return (
    <form
      noValidate
      aria-label={t('coverage.period.label')}
      className="flex flex-wrap items-end gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      <Field
        id="coverageFrom"
        label={t('coverage.period.from')}
        hint={t('coverage.period.dateHint')}
        error={problems.from}
      >
        {(control) => (
          <Input
            {...control}
            ref={fromInput}
            inputMode="numeric"
            className="max-w-40"
            value={from}
            onChange={(event) => {
              setFrom(event.target.value);
            }}
          />
        )}
      </Field>
      <Field
        id="coverageUntil"
        label={t('coverage.period.until')}
        hint={t('coverage.period.dateHint')}
        error={problems.until}
      >
        {(control) => (
          <Input
            {...control}
            ref={untilInput}
            inputMode="numeric"
            className="max-w-40"
            value={until}
            onChange={(event) => {
              setUntil(event.target.value);
            }}
          />
        )}
      </Field>
      <Button type="submit" variant="secondary">
        {t('coverage.period.show')}
      </Button>
    </form>
  );
}

function Totals({ coverage }: { coverage: ConsentCoverage }) {
  const { t } = useTranslation('consent');
  const share = formatShare(coverage.consented, coverage.registered);
  return (
    <dl className="grid gap-4 sm:grid-cols-3">
      <Total label={t('coverage.totals.registered')} value={formatNumber(coverage.registered)} />
      <Total label={t('coverage.totals.consented')} value={formatNumber(coverage.consented)} />
      <Total label={t('coverage.totals.share')} value={share ?? t('coverage.totals.noShare')} />
    </dl>
  );
}

function Total({ label, value }: { label: string; value: string }) {
  return (
    <div className="flex flex-col gap-1 rounded-lg border border-border bg-surface p-4">
      <dt className="text-sm text-muted-foreground">{label}</dt>
      <dd className="text-2xl font-semibold tabular-nums">{value}</dd>
    </div>
  );
}

/** The days with registrations, newest first. */
function Days({ coverage }: { coverage: ConsentCoverage }) {
  const { t } = useTranslation('consent');
  const days = coverage.days.filter((day) => day.registered > 0).reverse();
  const heading = useId();
  return (
    <Card>
      <CardHeader>
        <h2 id={heading} className="text-lg font-semibold">
          {t('coverage.days.title')}
        </h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        {days.length === 0 ? (
          <p className="text-muted-foreground">{t('coverage.days.none')}</p>
        ) : (
          <>
            <p className="text-sm text-muted-foreground">{t('coverage.days.hint')}</p>
            <Table aria-labelledby={heading}>
              <TableHead>
                <tr>
                  <TableHeader>{t('coverage.days.day')}</TableHeader>
                  <TableHeader className="text-right">{t('coverage.days.registered')}</TableHeader>
                  <TableHeader className="text-right">{t('coverage.days.consented')}</TableHeader>
                  <TableHeader className="text-right">{t('coverage.days.desk')}</TableHeader>
                  <TableHeader className="text-right">{t('coverage.days.qr')}</TableHeader>
                  <TableHeader className="text-right">{t('coverage.days.web')}</TableHeader>
                  <TableHeader className="text-right">{t('coverage.days.share')}</TableHeader>
                </tr>
              </TableHead>
              <TableBody>
                {days.map((day) => (
                  <TableRow key={day.day}>
                    <TableCell>{formatDate(day.day)}</TableCell>
                    <Count value={day.registered} />
                    <Count value={day.consented} />
                    <Count value={day.desk} />
                    <Count value={day.qr} />
                    <Count value={day.web} />
                    <TableCell className="text-right tabular-nums">
                      {formatShare(day.consented, day.registered)}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </>
        )}
      </CardContent>
    </Card>
  );
}

function Count({ value }: { value: number }) {
  return <TableCell className="text-right tabular-nums">{formatNumber(value)}</TableCell>;
}

/** The patients registered in the period without consent, newest first, to follow up. */
function WithoutConsent({ period }: { period: Period }) {
  const { t } = useTranslation(['consent', 'common']);
  const clock = useLabClock();
  const patients = useInfiniteQuery({
    queryKey: [...getListPatientsWithoutConsentQueryKey(period), 'pages'],
    queryFn: ({ pageParam, signal }) =>
      listPatientsWithoutConsent(
        { ...period, limit: PAGE_SIZE, ...(pageParam === undefined ? {} : { cursor: pageParam }) },
        { signal },
      ),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (page) => page.nextCursor,
  });
  const items = patients.data?.pages.flatMap((page) => page.items) ?? [];
  // Only labs that find patients by their LIS ID have one to show (ADR-036).
  const showLabReference = items.some((patient) => patient.labReference !== undefined);
  const heading = useId();

  return (
    <Card>
      <CardHeader>
        <h2 id={heading} className="text-lg font-semibold">
          {t('coverage.missing.title')}
        </h2>
      </CardHeader>
      <CardContent aria-live="polite" aria-busy={patients.isFetching} className="flex flex-col gap-3">
        {patients.isError ? (
          <ProblemAlert problem={patients.error} onRetry={() => void patients.refetch()} />
        ) : patients.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : items.length === 0 ? (
          <p className="text-muted-foreground">{t('coverage.missing.none')}</p>
        ) : (
          <>
            <p className="text-sm text-muted-foreground">{t('coverage.missing.intro')}</p>
            <Table aria-labelledby={heading}>
              <TableHead>
                <tr>
                  <TableHeader>{t('coverage.missing.patientNumber')}</TableHeader>
                  {showLabReference ? <TableHeader>{t('coverage.missing.labReference')}</TableHeader> : null}
                  <TableHeader>{t('coverage.missing.name')}</TableHeader>
                  <TableHeader>{t('coverage.missing.registeredAt')}</TableHeader>
                </tr>
              </TableHead>
              <TableBody>
                {items.map((patient) => (
                  <TableRow key={patient.patientId}>
                    <TableCell>
                      <Link
                        to="/patients/$patientId"
                        params={{ patientId: patient.patientId }}
                        className="font-mono font-medium text-primary hover:underline"
                      >
                        {patient.patientNumber}
                      </Link>
                    </TableCell>
                    {showLabReference ? (
                      <TableCell className="font-mono">{patient.labReference ?? ''}</TableCell>
                    ) : null}
                    <TableCell>{patient.fullName}</TableCell>
                    <TableCell>{formatDateTime(patient.registeredAt, clock)}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
            {patients.hasNextPage ? (
              <Button
                variant="secondary"
                className="w-fit"
                disabled={patients.isFetchingNextPage}
                onClick={() => void patients.fetchNextPage()}
              >
                {patients.isFetchingNextPage ? t('common:status.loading') : t('common:actions.showMore')}
              </Button>
            ) : null}
          </>
        )}
      </CardContent>
    </Card>
  );
}

/** The last [count] days in India, today included. */
function lastDays(count: number): Period {
  const until = todayInIst();
  return { from: addDays(until, 1 - count), until };
}

/** The days in [period], both ends included. */
function daysIn(period: Period): number {
  return Math.round((Date.parse(period.until) - Date.parse(period.from)) / DAY_MS) + 1;
}

function addDays(isoDate: string, days: number): string {
  return new Date(Date.parse(isoDate) + days * DAY_MS).toISOString().slice(0, 10);
}
