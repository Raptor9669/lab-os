import { newIdempotencyKey } from '@labos/api-client';
import {
  getGetLisVerificationQueryKey,
  getListLisVerificationsQueryKey,
  type LisVerification,
  type LisVerificationDetails,
  type LisVerificationDue,
  type LisVerificationOutcome,
  type LisVerificationValue,
  type LisVerificationValueOutcome,
  useGetLisVerification,
  useListLisVerifications,
  useReviewLisVerification,
  useRunLisVerification,
} from '@labos/api-client/quality';
import { formatDate, formatDateTime, parseDate, todayInIst } from '@labos/i18n';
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
  Textarea,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { LIS_VERIFICATION_FEATURE, QualityPermissions } from './permissions';

/** NABL 112A: at least 10 test types (server: VerificationRules.MIN_TEST_TYPES). */
const MIN_TEST_TYPES = 10;
/** A period is a year at most, both days included (server: VerificationRules.MAX_DAYS). */
const MAX_DAYS = 366;
const MAX_NOTE = 2000;
const DAY_MS = 86_400_000;

const OUTCOME_TONES = {
  passed: 'success',
  failed: 'danger',
  'too-few-tests': 'warning',
} as const satisfies Record<LisVerificationOutcome, 'success' | 'danger' | 'warning'>;

const VALUE_TONES = {
  match: 'success',
  mismatch: 'danger',
  'not-printed': 'neutral',
} as const satisfies Record<LisVerificationValueOutcome, 'success' | 'danger' | 'neutral'>;

/** [iso], a date, [months] earlier; the last day of the month when it has no such day. */
function monthsBefore(iso: string, months: number): string {
  const [year, month, day] = iso.split('-').map(Number) as [number, number, number];
  const target = new Date(Date.UTC(year, month - 1 - months, 1));
  const last = new Date(Date.UTC(target.getUTCFullYear(), target.getUTCMonth() + 1, 0)).getUTCDate();
  target.setUTCDate(Math.min(day, last));
  return target.toISOString().slice(0, 10);
}

function daysBetween(from: string, until: string): number {
  return Math.round((Date.parse(until) - Date.parse(from)) / DAY_MS);
}

/**
 * LIS verification (ADR-085): every six months the lab compares, for at least 10 test types, the
 * analyzer's value with the value stored and the value printed. The quality manager and the lab
 * admin run and review them; signatories see them.
 */
export function LisVerificationPage() {
  const { t } = useTranslation(['quality', 'common']);
  useDocumentTitle(t('verification.title'));
  const overview = useListLisVerifications();
  const canRun = useCan(QualityPermissions.runVerifications);
  return (
    <ScreenAccess feature={LIS_VERIFICATION_FEATURE} permission={QualityPermissions.viewVerifications}>
      <div className="flex max-w-5xl flex-col gap-6">
        <header className="flex flex-col gap-2">
          <h1 className="text-xl font-semibold">{t('verification.title')}</h1>
          <p className="max-w-prose text-muted-foreground">{t('verification.intro')}</p>
        </header>
        {overview.isError ? (
          <ProblemAlert problem={overview.error} onRetry={() => void overview.refetch()} />
        ) : overview.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : (
          <>
            <Due sites={overview.data.sites} />
            {canRun && overview.data.sites.length > 0 ? <RunForm sites={overview.data.sites} /> : null}
            <Runs items={overview.data.items} />
          </>
        )}
      </div>
    </ScreenAccess>
  );
}

function Due({ sites }: { sites: LisVerificationDue[] }) {
  const { t } = useTranslation('quality');
  const today = todayInIst();
  return (
    <section aria-label={t('verification.due.title')} className="flex flex-col gap-2">
      {sites.map((due) =>
        due.nextDue === undefined || due.lastPassed === undefined ? (
          <Alert key={due.site.id} tone="warning">
            {t('verification.due.never', { site: due.site.name })}
          </Alert>
        ) : (
          <Alert key={due.site.id} tone={due.nextDue < today ? 'danger' : 'info'}>
            {t(due.nextDue < today ? 'verification.due.overdue' : 'verification.due.next', {
              site: due.site.name,
              last: formatDate(due.lastPassed),
              next: formatDate(due.nextDue),
            })}
          </Alert>
        ),
      )}
    </section>
  );
}

type PeriodField = 'from' | 'until';

/** Runs a verification of a site over a period, by default the six months to today (REQ-QUAL-009). */
function RunForm({ sites }: { sites: LisVerificationDue[] }) {
  const { t } = useTranslation(['quality', 'common']);
  const id = useId();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const today = todayInIst();
  const [key, setKey] = useState(newIdempotencyKey);
  const [siteId, setSiteId] = useState(sites[0]?.site.id ?? '');
  const [from, setFrom] = useState(formatDate(monthsBefore(today, 6)));
  const [until, setUntil] = useState(formatDate(today));
  const [problems, setProblems] = useState<Partial<Record<PeriodField, string>>>({});
  const run = useRunLisVerification({
    mutation: {
      onSuccess: (details) => {
        setKey(newIdempotencyKey());
        void queryClient.invalidateQueries({ queryKey: getListLisVerificationsQueryKey() });
        queryClient.setQueryData(getGetLisVerificationQueryKey(details.verification.id), details);
        void navigate({ to: '/lis-verification/$verificationId', params: { verificationId: details.verification.id } });
      },
    },
  });
  return (
    <form
      noValidate
      aria-label={t('verification.run.title')}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const start = parseDate(from);
        const end = parseDate(until);
        const found: Partial<Record<PeriodField, string>> = {};
        if (start === undefined) found.from = t('verification.run.problems.date');
        if (end === undefined) found.until = t('verification.run.problems.date');
        else if (end > today) found.until = t('verification.run.problems.future');
        else if (start !== undefined && end < start) found.until = t('verification.run.problems.order');
        else if (start !== undefined && daysBetween(start, end) >= MAX_DAYS)
          found.from = t('verification.run.problems.long');
        setProblems(found);
        if (Object.keys(found).length > 0 || start === undefined || end === undefined) return;
        run.mutate({ data: { siteId, from: start, until: end }, headers: { 'Idempotency-Key': key } });
      }}
    >
      <h2 className="text-lg font-semibold">{t('verification.run.title')}</h2>
      <p className="max-w-prose text-sm text-muted-foreground">{t('verification.run.intro')}</p>
      {run.error === null ? null : <ProblemAlert problem={run.error} />}
      <div className="flex flex-wrap gap-4">
        {sites.length > 1 ? (
          <Field id={`${id}-site`} label={t('verification.site')} className="w-64" required>
            {(control) => (
              <Select
                {...control}
                value={siteId}
                onChange={(event) => {
                  setSiteId(event.target.value);
                }}
              >
                {sites.map((due) => (
                  <option key={due.site.id} value={due.site.id}>
                    {due.site.name}
                  </option>
                ))}
              </Select>
            )}
          </Field>
        ) : null}
        <Field
          id={`${id}-from`}
          label={t('verification.from')}
          hint={t('common:period.dateHint')}
          error={problems.from}
          className="w-44"
          required
        >
          {(control) => (
            <Input
              {...control}
              value={from}
              inputMode="numeric"
              autoComplete="off"
              onChange={(event) => {
                setFrom(event.target.value);
              }}
            />
          )}
        </Field>
        <Field
          id={`${id}-until`}
          label={t('verification.until')}
          hint={t('common:period.dateHint')}
          error={problems.until}
          className="w-44"
          required
        >
          {(control) => (
            <Input
              {...control}
              value={until}
              inputMode="numeric"
              autoComplete="off"
              onChange={(event) => {
                setUntil(event.target.value);
              }}
            />
          )}
        </Field>
      </div>
      <div>
        <Button type="submit" disabled={run.isPending}>
          {run.isPending ? t('verification.run.running') : t('verification.run.submit')}
        </Button>
      </div>
    </form>
  );
}

function Runs({ items }: { items: LisVerification[] }) {
  const { t } = useTranslation('quality');
  const clock = useLabClock();
  return (
    <Card>
      <CardHeader>
        <h2 className="text-lg font-semibold">{t('verification.runs.title')}</h2>
      </CardHeader>
      <CardContent>
        {items.length === 0 ? (
          <p className="text-muted-foreground">{t('verification.runs.empty')}</p>
        ) : (
          <Table>
            <TableHead>
              <TableRow>
                <TableHeader>{t('verification.runs.run')}</TableHeader>
                <TableHeader>{t('verification.site')}</TableHeader>
                <TableHeader>{t('verification.period')}</TableHeader>
                <TableHeader>{t('verification.outcome')}</TableHeader>
                <TableHeader>{t('verification.testTypes')}</TableHeader>
                <TableHeader>{t('verification.review.status')}</TableHeader>
              </TableRow>
            </TableHead>
            <TableBody>
              {items.map((run) => (
                <TableRow key={run.id}>
                  <TableCell>
                    <Link
                      to="/lis-verification/$verificationId"
                      params={{ verificationId: run.id }}
                      className="text-primary underline"
                    >
                      {formatDateTime(run.createdAt, clock)}
                    </Link>
                  </TableCell>
                  <TableCell>{run.site.name}</TableCell>
                  <TableCell className="tabular-nums">
                    {t('verification.periodValue', { from: formatDate(run.from), until: formatDate(run.until) })}
                  </TableCell>
                  <TableCell>
                    <Badge tone={OUTCOME_TONES[run.outcome]}>{t(`verification.outcomes.${run.outcome}`)}</Badge>
                  </TableCell>
                  <TableCell className="tabular-nums">
                    {t('verification.testTypesValue', { count: run.testTypes, minimum: MIN_TEST_TYPES })}
                  </TableCell>
                  <TableCell>
                    {run.reviewedAt === undefined
                      ? t('verification.review.pending')
                      : formatDateTime(run.reviewedAt, clock)}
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

/** A verification with every value it compared, side by side, and its review (REQ-QUAL-009, REQ-QUAL-010). */
export function LisVerificationDetailsPage() {
  const { t } = useTranslation(['quality', 'common']);
  const { verificationId } = useParams({ from: '/lis-verification/$verificationId' });
  const details = useGetLisVerification(verificationId);
  useDocumentTitle(t('verification.details.title'));
  return (
    <ScreenAccess feature={LIS_VERIFICATION_FEATURE} permission={QualityPermissions.viewVerifications}>
      <div className="flex flex-col gap-6">
        <p className="print:hidden">
          <Link to="/lis-verification" className="text-primary underline">
            {t('verification.details.back')}
          </Link>
        </p>
        {details.isError ? (
          <ProblemAlert problem={details.error} onRetry={() => void details.refetch()} />
        ) : details.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : (
          <Details details={details.data} />
        )}
      </div>
    </ScreenAccess>
  );
}

function Details({ details }: { details: LisVerificationDetails }) {
  const { t } = useTranslation('quality');
  const clock = useLabClock();
  const canRun = useCan(QualityPermissions.runVerifications);
  const run = details.verification;
  return (
    <>
      <header className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">
          {t('verification.details.heading', {
            site: run.site.name,
            from: formatDate(run.from),
            until: formatDate(run.until),
          })}
        </h1>
        <p className="flex flex-wrap items-center gap-2">
          <Badge tone={OUTCOME_TONES[run.outcome]}>{t(`verification.outcomes.${run.outcome}`)}</Badge>
          <span>{t(`verification.outcomeHints.${run.outcome}`, { minimum: MIN_TEST_TYPES })}</span>
        </p>
        <p className="text-sm text-muted-foreground">
          {t('verification.details.counts', {
            at: formatDateTime(run.createdAt, clock),
            testTypes: run.testTypes,
            compared: run.compared,
            mismatched: run.mismatched,
            notPrinted: run.notPrinted,
          })}
        </p>
        <div className="print:hidden">
          <Button
            variant="secondary"
            onClick={() => {
              window.print();
            }}
          >
            {t('verification.details.print')}
          </Button>
        </div>
      </header>
      {run.reviewedAt === undefined ? (
        canRun ? (
          <ReviewForm verification={run} />
        ) : (
          <Alert tone="info">{t('verification.review.pending')}</Alert>
        )
      ) : (
        <Alert tone="success">
          {run.reviewNote === undefined
            ? t('verification.review.done', { at: formatDateTime(run.reviewedAt, clock) })
            : t('verification.review.doneWithNote', {
                at: formatDateTime(run.reviewedAt, clock),
                note: run.reviewNote,
              })}
        </Alert>
      )}
      <Values values={details.values} />
    </>
  );
}

function Values({ values }: { values: LisVerificationValue[] }) {
  const { t } = useTranslation('quality');
  if (values.length === 0) return <p className="text-muted-foreground">{t('verification.details.empty')}</p>;
  const unit = (value: string | undefined, units: string | undefined) =>
    value === undefined ? '—' : [value, units].filter((part) => part !== undefined && part !== '').join(' ');
  return (
    <Table>
      <TableHead>
        <TableRow>
          <TableHeader>{t('verification.columns.test')}</TableHeader>
          <TableHeader>{t('verification.columns.sample')}</TableHeader>
          <TableHeader>{t('verification.columns.parameter')}</TableHeader>
          <TableHeader>{t('verification.columns.analyzer')}</TableHeader>
          <TableHeader>{t('verification.columns.stored')}</TableHeader>
          <TableHeader>{t('verification.columns.printed')}</TableHeader>
          <TableHeader>{t('verification.outcome')}</TableHeader>
        </TableRow>
      </TableHead>
      <TableBody>
        {values.map((value) => (
          <TableRow key={`${value.sampleId}-${value.test.id}-${value.parameterCode}`}>
            <TableCell>
              {value.test.name} <span className="font-mono text-sm text-muted-foreground">{value.test.code}</span>
            </TableCell>
            <TableCell className="font-mono">{value.sampleId}</TableCell>
            <TableCell>{value.parameterName}</TableCell>
            <TableCell>
              <span className="font-mono">{unit(value.analyzerValue, value.analyzerUnits)}</span>
              <span className="block text-sm text-muted-foreground">{value.analyzer.name}</span>
            </TableCell>
            <TableCell className="font-mono">
              {unit(value.storedValue, value.storedUnit)}
              {value.reportedValue === value.storedValue ? null : (
                <span className="block text-sm text-muted-foreground">
                  {t('verification.reported', { value: value.reportedValue })}
                </span>
              )}
            </TableCell>
            <TableCell>
              <span className="font-mono">
                {value.reportVersion === undefined ? '—' : unit(value.printedValue, value.printedUnit)}
              </span>
              {value.reportVersion === undefined ? null : (
                <span className="block text-sm text-muted-foreground">
                  {t('verification.version', { version: value.reportVersion })}
                </span>
              )}
            </TableCell>
            <TableCell>
              <Badge tone={VALUE_TONES[value.outcome]}>{t(`verification.valueOutcomes.${value.outcome}`)}</Badge>
            </TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}

/** Reviews the verification once, with a note of what was found and done: a failed one must have it. */
function ReviewForm({ verification }: { verification: LisVerification }) {
  const { t } = useTranslation('quality');
  const id = useId();
  const queryClient = useQueryClient();
  const [note, setNote] = useState('');
  const [problem, setProblem] = useState<string>();
  const review = useReviewLisVerification({
    mutation: {
      onSuccess: (details) => {
        queryClient.setQueryData(getGetLisVerificationQueryKey(verification.id), details);
        void queryClient.invalidateQueries({ queryKey: getListLisVerificationsQueryKey() });
      },
    },
  });
  const required = verification.outcome === 'failed';
  return (
    <form
      noValidate
      aria-label={t('verification.review.title')}
      className="flex flex-col gap-4 rounded-lg border border-border p-4 print:hidden"
      onSubmit={(event) => {
        event.preventDefault();
        const given = note.trim();
        const refusal = required && given === '' ? t('verification.review.problems.required') : undefined;
        setProblem(refusal);
        if (refusal !== undefined) return;
        review.mutate({
          verificationId: verification.id,
          data: given === '' ? {} : { note: given },
          headers: { 'If-Match': `"${String(verification.version)}"` },
        });
      }}
    >
      <h2 className="text-lg font-semibold">{t('verification.review.title')}</h2>
      {review.error === null ? null : <ProblemAlert problem={review.error} />}
      <Field
        id={`${id}-note`}
        label={t('verification.review.note')}
        hint={required ? t('verification.review.noteRequired') : t('verification.review.noteHint')}
        error={problem}
        required={required}
      >
        {(control) => (
          <Textarea
            {...control}
            value={note}
            maxLength={MAX_NOTE}
            rows={3}
            onChange={(event) => {
              setNote(event.target.value);
            }}
          />
        )}
      </Field>
      <div>
        <Button type="submit" disabled={review.isPending}>
          {review.isPending ? t('verification.review.saving') : t('verification.review.submit')}
        </Button>
      </div>
    </form>
  );
}
