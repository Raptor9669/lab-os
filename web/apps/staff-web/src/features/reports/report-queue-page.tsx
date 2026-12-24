import { type ReportStatus, type ReportSummary, useListReports } from '@labos/api-client/reporting';
import { formatDateTime } from '@labos/i18n';
import {
  Alert,
  Badge,
  Button,
  Card,
  CardContent,
  CardHeader,
  ChoiceGroup,
  Field,
  Input,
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
import { CoSignatoryChooser } from './co-signing';
import { REPORTS_FEATURE, ReportPermissions } from './permissions';
import { REPORT_STATUS_TONES } from './report-format';

/** How often the queue asks again, so a report shows once the bench validates its last test. */
const REFRESH_MS = 30_000;

/** A cancelled report waits for no one, so it has no view: its visit's number still finds it. */
type StatusView = Exclude<ReportStatus, 'cancelled'>;
const STATUS_VIEWS: readonly StatusView[] = ['ready', 'draft', 'authorised'];
/** The reports waiting for the signatory's own co-signature (ADR-106): a view of the queue, for signatories. */
const CO_SIGN_VIEW = 'coSign';
type QueueView = StatusView | typeof CO_SIGN_VIEW;

/** Whether a signatory may choose [report] to sign from the queue: ready, or waiting for their co-signature, and unflagged. */
function choosable(report: ReportSummary): boolean {
  if (report.flaggedCount > 0) return false;
  return report.coSigning === undefined ? report.status === 'ready' : report.coSigning.mine;
}

/** A visit's number as its slip prints it (server: the visit's number format), in either case. */
const VISIT_NUMBER = /^[A-Za-z][A-Za-z0-9]{1,5}-[0-9]{6}-[0-9]{4,}$/;

export function ReportQueuePage() {
  const { t } = useTranslation('reporting');
  useDocumentTitle(t('queue.title'));
  return (
    <ScreenAccess feature={REPORTS_FEATURE} readable permission={ReportPermissions.view}>
      <ReportQueue />
    </ScreenAccess>
  );
}

/**
 * The reports at the user's sites (ADR-046): those ready for a signatory, or the drafts still waiting
 * for tests. A signatory chooses ready reports to authorise together through their signing helper
 * (ADR-049); one with flagged results is authorised on its own, from its page (plan §3.5). Urgent
 * visits' reports come first, and any report is found by its visit's number, however many wait
 * (REQ-REPT-031).
 */
function ReportQueue() {
  const { t } = useTranslation(['reporting', 'common']);
  const id = useId();
  const [view, setView] = useState<QueueView>('ready');
  const [chosen, setChosen] = useState<ReadonlySet<string>>(new Set());
  const [coSignatories, setCoSignatories] = useState<string[]>([]);
  const canAuthorise = useCan(ReportPermissions.authorise);
  const [visitNumber, setVisitNumber] = useState<string>();
  const queue = useListReports(
    visitNumber !== undefined ? { visitNumber } : view === CO_SIGN_VIEW ? { forMyCoSignature: true } : { status: view },
    { query: { refetchInterval: REFRESH_MS } },
  );
  const reports = queue.data?.items ?? [];
  const views: readonly QueueView[] = canAuthorise ? [...STATUS_VIEWS, CO_SIGN_VIEW] : STATUS_VIEWS;
  const choosing = canAuthorise && reports.some(choosable);
  const stillChosen = reports.filter((report) => chosen.has(report.id)).map((report) => report.id);

  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('queue.title')}</h1>
        <p className="max-w-3xl text-muted-foreground">{t('queue.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {visitNumber === undefined ? (
          <ChoiceGroup
            name={`${id}-view`}
            legend={t('queue.show')}
            choices={views.map((each) => ({ value: each, label: t(`queue.views.${each}`) }))}
            value={view}
            onChange={(next) => {
              setView(next);
              setChosen(new Set());
            }}
          />
        ) : null}
        <VisitSearch
          applied={visitNumber}
          onApply={(next) => {
            setVisitNumber(next);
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
          <p className="text-muted-foreground">
            {visitNumber === undefined ? t(`queue.empty.${view}`) : t('queue.search.none', { visitNumber })}
          </p>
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
        {queue.data?.more === true ? <Alert tone="warning">{t('queue.more', { count: reports.length })}</Alert> : null}
        {choosing && reports.length > 0 ? (
          <div className="flex flex-col gap-2">
            <p className="text-sm text-muted-foreground">{t('queue.authoriseHint')}</p>
            {view === CO_SIGN_VIEW ? null : <CoSignatoryChooser value={coSignatories} onChange={setCoSignatories} />}
            <Authorise
              reports={stillChosen}
              coSignatories={view === CO_SIGN_VIEW ? [] : coSignatories}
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

/**
 * Finds a visit's report by the visit's number, whatever its status and however many reports wait
 * (REQ-REPT-031); [applied] is the visit shown, until the user shows the queue again.
 */
function VisitSearch({
  applied,
  onApply,
}: {
  applied: string | undefined;
  onApply: (visitNumber: string | undefined) => void;
}) {
  const { t } = useTranslation('reporting');
  const id = useId();
  const [typed, setTyped] = useState('');
  const [invalid, setInvalid] = useState(false);
  return (
    <form
      role="search"
      aria-label={t('queue.search.label')}
      noValidate
      className="flex flex-wrap items-end gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        const visitNumber = typed.trim().toUpperCase();
        const valid = VISIT_NUMBER.test(visitNumber);
        setInvalid(!valid);
        if (valid) onApply(visitNumber);
      }}
    >
      <Field
        id={`${id}-visit`}
        label={t('queue.search.visitNumber')}
        hint={t('queue.search.hint')}
        error={invalid ? t('queue.search.invalid') : undefined}
      >
        {(control) => (
          <Input
            {...control}
            className="w-56 font-mono"
            autoComplete="off"
            maxLength={40}
            value={typed}
            onChange={(event) => {
              setTyped(event.target.value);
            }}
          />
        )}
      </Field>
      <Button type="submit" variant="secondary">
        {t('queue.search.find')}
      </Button>
      {applied === undefined ? null : (
        <Button
          variant="ghost"
          onClick={() => {
            setTyped('');
            setInvalid(false);
            onApply(undefined);
          }}
        >
          {t('queue.search.showAll')}
        </Button>
      )}
    </form>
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
                {choosable(report) ? (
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
              {report.urgent === true ? <Badge tone="danger">{t('queue.urgent')}</Badge> : null}{' '}
              {report.amendment === undefined ? null : <Badge tone="warning">{t('queue.amendment')}</Badge>}
              {report.interimVersion === undefined ? null : <Badge tone="info">{t('queue.interim')}</Badge>}{' '}
              {report.coSigning === undefined ? null : (
                <Badge tone={report.coSigning.mine ? 'warning' : 'info'}>
                  {report.coSigning.mine ? t('queue.coSignMine') : t('queue.coSignWaiting')}
                </Badge>
              )}
            </TableCell>
            <TableCell>{formatDateTime(report.updatedAt, clock)}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}
