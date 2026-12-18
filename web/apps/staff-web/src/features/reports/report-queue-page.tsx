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
import { useCan } from '../../app/session';
import { Authorise } from './authorise';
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

/**
 * The reports at the user's sites (ADR-046): those ready for a signatory, or the drafts still waiting
 * for tests. A signatory chooses ready reports to authorise together through their signing helper
 * (ADR-049); one with flagged results is authorised on its own, from its page (plan §3.5).
 */
function ReportQueue() {
  const { t } = useTranslation(['reporting', 'common']);
  const id = useId();
  const [view, setView] = useState<ReportStatus>('ready');
  const [chosen, setChosen] = useState<ReadonlySet<string>>(new Set());
  const canAuthorise = useCan(ReportPermissions.authorise);
  const queue = useListReports({ status: view }, { query: { refetchInterval: REFRESH_MS } });
  const reports = queue.data?.items ?? [];
  const choosing = canAuthorise && view === 'ready';
  const stillChosen = reports.filter((report) => chosen.has(report.id)).map((report) => report.id);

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
          onChange={(next) => {
            setView(next);
            setChosen(new Set());
          }}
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
          <QueueTable
            reports={reports}
            chosen={choosing ? chosen : undefined}
            onChoose={(report, ticked) => {
              setChosen((before) => {
                const after = new Set(before);
                if (ticked) after.add(report.id);
                else after.delete(report.id);
                return after;
              });
            }}
          />
        )}
        {choosing && reports.length > 0 ? (
          <div className="flex flex-col gap-2">
            <p className="text-sm text-muted-foreground">{t('queue.authoriseHint')}</p>
            <Authorise
              reports={stillChosen}
              onClosed={() => {
                setChosen(new Set());
                void queue.refetch();
              }}
            />
          </div>
        ) : null}
      </CardContent>
    </Card>
  );
}

interface QueueTableProps {
  reports: ReportSummary[];
  /** The reports chosen to authorise; absent when none can be chosen. */
  chosen: ReadonlySet<string> | undefined;
  onChoose: (report: ReportSummary, ticked: boolean) => void;
}

function QueueTable({ reports, chosen, onChoose }: QueueTableProps) {
  const { t } = useTranslation('reporting');
  const clock = useLabClock();
  return (
    <Table>
      <TableHead>
        <tr>
          {chosen === undefined ? null : (
            <TableHeader>
              <span className="sr-only">{t('queue.columns.choose')}</span>
            </TableHeader>
          )}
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
            {chosen === undefined ? null : (
              <TableCell>
                {report.flaggedCount === 0 ? (
                  <input
                    type="checkbox"
                    className="size-5 accent-primary"
                    checked={chosen.has(report.id)}
                    aria-label={t('queue.chooseLabel', { patient: report.patientName, visit: report.visitNumber })}
                    onChange={(event) => {
                      onChoose(report, event.target.checked);
                    }}
                  />
                ) : null}
              </TableCell>
            )}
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
              <Badge tone={REPORT_STATUS_TONES[report.status]}>{t(`status.${report.status}`)}</Badge>{' '}
              {report.amendment === undefined ? null : <Badge tone="warning">{t('queue.amendment')}</Badge>}
              {report.interimVersion === undefined ? null : <Badge tone="info">{t('queue.interim')}</Badge>}
            </TableCell>
            <TableCell>{formatDateTime(report.updatedAt, clock)}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}
