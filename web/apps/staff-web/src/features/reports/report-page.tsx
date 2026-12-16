import { getGetReportPreviewUrl, type ReportDetails, type ReportTest, useGetReport } from '@labos/api-client/reporting';
import { formatDateTime, todayInIst } from '@labos/i18n';
import {
  Alert,
  Badge,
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
import { Link, useParams } from '@tanstack/react-router';
import { type ReactNode, useId } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { usePatientFormat } from '../patients/format';
import { FLAG_TONES, formatRange } from '../results/result-format';
import { SitePermissions } from '../sites/permissions';
import { VisitPermissions } from '../visits/permissions';
import { ageOn } from '../visits/visit-format';
import { REPORTS_FEATURE, ReportPermissions } from './permissions';
import { REPORT_STATUS_TONES } from './report-format';

/** How often the screen asks again while the report is a draft, so tests show as the bench validates them. */
const REFRESH_MS = 30_000;

export function ReportPage() {
  const { t } = useTranslation('reporting');
  useDocumentTitle(t('report.title'));
  return (
    <ScreenAccess feature={REPORTS_FEATURE} permission={ReportPermissions.view}>
      <ReportScreen />
    </ScreenAccess>
  );
}

function ReportScreen() {
  const { t } = useTranslation(['reporting', 'common']);
  const { reportId } = useParams({ from: '/reports/$reportId' });
  const report = useGetReport(reportId, {
    query: { refetchInterval: (query) => (query.state.data?.status === 'draft' ? REFRESH_MS : false) },
  });
  if (report.isError) return <ProblemAlert problem={report.error} onRetry={() => void report.refetch()} />;
  if (report.isPending)
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  return <ReportCard report={report.data} />;
}

/**
 * A visit's report as it stands (ADR-046): its patient, each validated test with its values, the tests
 * still at the bench, what the site has yet to give for it, and a watermarked preview of the PDF.
 */
function ReportCard({ report }: { report: ReportDetails }) {
  const { t } = useTranslation('reporting');
  const titleId = useId();
  const clock = useLabClock();
  const format = usePatientFormat();
  const canViewVisit = useCan(VisitPermissions.view);
  const firstCollected = report.tests
    .flatMap((test) => (test.collectedAt === undefined ? [] : [test.collectedAt]))
    .sort()
    .at(0);
  const age = ageOn(
    report.patient.birthDate,
    todayInIst(firstCollected === undefined ? new Date() : new Date(firstCollected)),
  );

  return (
    <Card aria-labelledby={titleId} className="max-w-5xl">
      <CardHeader className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center gap-3">
          <h1 id={titleId} className="text-xl font-semibold">
            {t('report.heading', { patient: report.patient.name })}
          </h1>
          <Badge tone={REPORT_STATUS_TONES[report.status]}>{t(`status.${report.status}`)}</Badge>
        </div>
        <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-3">
          <Detail term={t('report.details.patient')}>
            {report.patient.name}{' '}
            <span className="font-mono text-sm text-muted-foreground">{report.patient.number}</span>
          </Detail>
          <Detail term={t('report.details.sexAndAge')}>{format.sexAndAge(report.patient.sex, age)}</Detail>
          <Detail term={t('report.details.visit')}>
            {canViewVisit ? (
              <Link to="/visits/$visitId" params={{ visitId: report.visitId }} className="text-primary hover:underline">
                {report.visitNumber}
              </Link>
            ) : (
              report.visitNumber
            )}
          </Detail>
          <Detail term={t('report.details.site')}>{report.lab.siteName}</Detail>
          {report.readyAt === undefined ? null : (
            <Detail term={t('report.details.readyAt')}>{formatDateTime(report.readyAt, clock)}</Detail>
          )}
        </dl>
      </CardHeader>
      <CardContent className="flex flex-col gap-5">
        <MissingDetails report={report} />
        <div className="flex flex-col gap-1">
          <Button asChild variant="secondary" className="w-fit">
            <a href={getGetReportPreviewUrl(report.id)} target="_blank" rel="noopener noreferrer">
              {t('report.preview')}
            </a>
          </Button>
          <p className="text-sm text-muted-foreground">{t('report.previewHint')}</p>
        </div>
        {report.tests.map((test) => (
          <TestSection key={test.orderItemId} test={test} />
        ))}
      </CardContent>
    </Card>
  );
}

/** What the site's documents must print and it hasn't given yet, with the way to give it for those who can. */
function MissingDetails({ report }: { report: ReportDetails }) {
  const { t } = useTranslation('reporting');
  const canManageSites = useCan(SitePermissions.manage);
  if (report.missing.length === 0) return null;
  const label = report.lab.registration?.label ?? '';
  return (
    <Alert tone="warning" className="flex flex-col gap-2">
      <p className="font-medium">{t('report.missing.title')}</p>
      <ul className="list-disc pl-5">
        {report.missing.map((detail) => (
          <li key={detail}>
            {detail === 'registration-number'
              ? t('report.missing.registration-number', { label })
              : t('report.missing.site-address')}
          </li>
        ))}
      </ul>
      {canManageSites ? (
        <Link to="/sites/$siteId" params={{ siteId: report.siteId }} className="w-fit text-primary hover:underline">
          {t('report.missing.fix')}
        </Link>
      ) : (
        <p>{t('report.missing.ask')}</p>
      )}
    </Alert>
  );
}

function TestSection({ test }: { test: ReportTest }) {
  const { t } = useTranslation(['reporting', 'results']);
  const clock = useLabClock();
  const headingId = useId();
  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-2">
      <div className="flex flex-wrap items-center gap-3">
        <h2 id={headingId} className="text-lg font-medium">
          {test.name} <span className="font-mono text-sm text-muted-foreground">{test.testCode}</span>
        </h2>
        <Badge tone={test.validated ? 'success' : 'neutral'}>
          {test.validated ? t('report.validated') : t('report.pending')}
        </Badge>
      </div>
      {!test.validated ? (
        <p className="text-muted-foreground">{t('report.pendingBody')}</p>
      ) : (
        <>
          {test.sampleId === undefined || test.collectedAt === undefined || test.receivedAt === undefined ? null : (
            <p className="text-sm text-muted-foreground">
              {t('report.sample', {
                sampleId: test.sampleId,
                collected: formatDateTime(test.collectedAt, clock),
                received: formatDateTime(test.receivedAt, clock),
              })}
            </p>
          )}
          {test.method === undefined ? null : (
            <p className="text-sm text-muted-foreground">{t('report.method', { method: test.method })}</p>
          )}
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('report.columns.parameter')}</TableHeader>
                <TableHeader>{t('report.columns.result')}</TableHeader>
                <TableHeader>{t('report.columns.flag')}</TableHeader>
                <TableHeader>{t('report.columns.unit')}</TableHeader>
                <TableHeader>{t('report.columns.range')}</TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {test.values.map((value) => (
                <TableRow key={value.parameterCode}>
                  <TableCell>{value.name}</TableCell>
                  <TableCell className="font-medium tabular-nums">{value.value}</TableCell>
                  <TableCell>
                    {value.flag === undefined || value.flag === 'normal' ? null : (
                      <Badge tone={FLAG_TONES[value.flag]}>{t(`results:flags.${value.flag}`)}</Badge>
                    )}
                  </TableCell>
                  <TableCell>{value.unit ?? ''}</TableCell>
                  <TableCell className="tabular-nums">{formatRange(value.range) ?? ''}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </>
      )}
    </section>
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
