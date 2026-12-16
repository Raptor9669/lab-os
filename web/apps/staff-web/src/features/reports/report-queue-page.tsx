import { type ReportStatus, type ReportSummary, useListReports } from '@labos/api-client/reporting';
import { formatDateTime } from '@labos/i18n';
import {
  Badge,
  Card,
  CardContent,
  CardHeader,
  ChoiceGroup,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { REPORTS_FEATURE, ReportPermissions } from './permissions';
import { REPORT_STATUS_TONES } from './report-format';

/** How often the queue asks again, so a report shows once the bench validates its last test. */
const REFRESH_MS = 30_000;

const VIEWS: readonly ReportStatus[] = ['ready', 'draft', 'authorised'];

export function ReportQueuePage() {
  const { t } = useTranslation('reporting');
  useDocumentTitle(t('queue.title'));
  return (
    <ScreenAccess feature={REPORTS_FEATURE} permission={ReportPermissions.view}>
      <ReportQueue />
    </ScreenAccess>
  );
}

/** The reports at the user's sites (ADR-046): those ready for a signatory, or the drafts still waiting for tests. */
function ReportQueue() {
  const { t } = useTranslation(['reporting', 'common']);
  const id = useId();
  const [view, setView] = useState<ReportStatus>('ready');
  const queue = useListReports({ status: view }, { query: { refetchInterval: REFRESH_MS } });
  const reports = queue.data?.items ?? [];

  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('queue.title')}</h1>
        <p className="max-w-3xl text-muted-foreground">{t('queue.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <ChoiceGroup
          name={`${id}-view`}
          legend={t('queue.show')}
          choices={VIEWS.map((each) => ({ value: each, label: t(`queue.views.${each}`) }))}
          value={view}
          onChange={setView}
        />
        {queue.isError ? (
          <ProblemAlert problem={queue.error} onRetry={() => void queue.refetch()} />
        ) : queue.isPending ? (
          <p aria-busy className="text-muted-foreground">
            {t('common:status.loading')}
          </p>
        ) : reports.length === 0 ? (
          <p className="text-muted-foreground">{t(`queue.empty.${view}`)}</p>
        ) : (
          <QueueTable reports={reports} />
        )}
      </CardContent>
    </Card>
  );
}

function QueueTable({ reports }: { reports: ReportSummary[] }) {
  const { t } = useTranslation('reporting');
  const clock = useLabClock();
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('queue.columns.patient')}</TableHeader>
          <TableHeader>{t('queue.columns.visit')}</TableHeader>
          <TableHeader>{t('queue.columns.tests')}</TableHeader>
          <TableHeader>{t('queue.columns.status')}</TableHeader>
          <TableHeader>{t('queue.columns.updated')}</TableHeader>
        </tr>
      </TableHead>
      <TableBody>
        {reports.map((report) => (
          <TableRow key={report.id}>
            <TableCell>
              <Link to="/reports/$reportId" params={{ reportId: report.id }} className="text-primary hover:underline">
                {report.patientName}
              </Link>{' '}
              <span className="font-mono text-sm text-muted-foreground">{report.patientNumber}</span>
            </TableCell>
            <TableCell className="font-mono">{report.visitNumber}</TableCell>
            <TableCell className="tabular-nums">
              {t('queue.validatedOf', { validated: report.validatedCount, tests: report.testCount })}{' '}
              {report.flaggedCount === 0 ? null : (
                <Badge tone="danger">{t('queue.flagged', { count: report.flaggedCount })}</Badge>
              )}
            </TableCell>
            <TableCell>
              <Badge tone={REPORT_STATUS_TONES[report.status]}>{t(`status.${report.status}`)}</Badge>
            </TableCell>
            <TableCell>{formatDateTime(report.updatedAt, clock)}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}
