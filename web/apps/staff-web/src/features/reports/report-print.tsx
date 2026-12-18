import { newIdempotencyKey } from '@labos/api-client';
import { type PrintJob, PrinterKind, useGetPrintJob, useListPrinters } from '@labos/api-client/connect';
import { type ReportPrint as Printed, Stationery, usePrintReport } from '@labos/api-client/reporting';
import { Alert, Button, ChoiceGroup, Field, Select } from '@labos/ui';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useRememberedState } from '../../app/screen-memory';
import { useCan, useIncludes } from '../../app/session';
import { ConnectPermissions, DEVICES_FEATURE } from '../lab-connect/permissions';
import { ReportPermissions } from './permissions';

/** How often a job's status is asked for while its device hasn't answered. */
const POLL_MS = 1_000;
/** How many copies a print may make (server: PrintReports). */
const COPIES = [1, 2, 3, 4, 5] as const;

interface ReportPrintProps {
  visitId: string;
  /** The report's site, whose report printers print it. */
  siteId: string;
  sensitive: boolean;
  /** Whether the lab gave its letterhead, so a print may be on it. */
  letterhead: boolean;
}

/**
 * Printing the signed report on a report printer at its site, through the site's Lab Connect PC
 * (REQ-REPT-024, ADR-082), on plain paper as signed or on the lab's letterhead, and following the
 * job until the printer has it. The user's printer is remembered for each site. Shown only to staff
 * whose plan has Lab Connect and who see printers; a report with a sensitive test prints only for
 * staff who may see sensitive results.
 */
export function ReportPrint({ visitId, siteId, sensitive, letterhead }: ReportPrintProps) {
  const { t } = useTranslation('reporting');
  const headingId = useId();
  const included = useIncludes(DEVICES_FEATURE);
  const seesPrinters = useCan(ConnectPermissions.viewPrinters);
  const seesSensitive = useCan(ReportPermissions.viewSensitive);
  if (!included || !seesPrinters) return null;
  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-3">
      <h3 id={headingId} className="font-medium">
        {t('print.title')}
      </h3>
      {sensitive && !seesSensitive ? (
        <Alert tone="info">{t('print.sensitive')}</Alert>
      ) : (
        <PrintForm visitId={visitId} siteId={siteId} letterhead={letterhead} />
      )}
    </section>
  );
}

function PrintForm({ visitId, siteId, letterhead }: Omit<ReportPrintProps, 'sensitive'>) {
  const { t } = useTranslation(['reporting', 'common']);
  const id = useId();
  const printers = useListPrinters({ siteId, kind: PrinterKind.report });
  const [preferred, prefer] = useRememberedState<string | undefined>(`reporting.reportPrinter.${siteId}`, undefined);
  const [copies, setCopies] = useState(1);
  const [stationery, setStationery] = useState<Stationery>(letterhead ? Stationery.letterhead : Stationery.plain);
  const send = usePrintReport();
  const sent = send.data;
  const job = useGetPrintJob(sent?.printJobId ?? '', {
    query: {
      enabled: sent !== undefined,
      refetchInterval: (query) => (query.state.status === 'error' ? false : pollWhileWaiting(query.state.data)),
    },
  });

  if (printers.isError) return <ProblemAlert problem={printers.error} onRetry={() => void printers.refetch()} />;
  if (printers.isPending) return <p className="text-muted-foreground">{t('common:status.loading')}</p>;
  const available = printers.data.items;
  const chosen =
    available.find((printer) => printer.id === preferred) ??
    available.find((printer) => printer.online) ??
    available[0];
  if (chosen === undefined) return <p className="text-muted-foreground">{t('print.noPrinter')}</p>;
  return (
    <form
      noValidate
      className="flex flex-col gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        // A key for each print: printing the report again is another print, not a retry.
        send.mutate({
          visitId,
          data: { printerId: chosen.id, copies, stationery: letterhead ? stationery : Stationery.plain },
          headers: { 'Idempotency-Key': newIdempotencyKey() },
        });
      }}
    >
      <div className="flex flex-wrap items-end gap-3">
        <Field id={`${id}-printer`} label={t('print.printer')}>
          {(control) => (
            <Select
              {...control}
              className="min-w-64"
              value={chosen.id}
              onChange={(event) => {
                prefer(event.target.value);
              }}
            >
              {available.map((printer) => (
                <option key={printer.id} value={printer.id}>
                  {printer.online ? printer.name : t('print.offline', { name: printer.name })}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <Field id={`${id}-copies`} label={t('print.copies')}>
          {(control) => (
            <Select
              {...control}
              className="w-24"
              value={String(copies)}
              onChange={(event) => {
                setCopies(Number(event.target.value));
              }}
            >
              {COPIES.map((count) => (
                <option key={count} value={count}>
                  {count}
                </option>
              ))}
            </Select>
          )}
        </Field>
      </div>
      {letterhead ? (
        <ChoiceGroup
          name={`${id}-stationery`}
          legend={t('print.stationery')}
          choices={Object.values(Stationery).map((value) => ({ value, label: t(`print.stationeries.${value}`) }))}
          value={stationery}
          onChange={setStationery}
        />
      ) : null}
      <div>
        <Button type="submit" variant="secondary" disabled={send.isPending}>
          {send.isPending ? t('print.sending') : t('print.submit')}
        </Button>
      </div>
      {send.error === null ? null : <ProblemAlert problem={send.error} />}
      {job.error === null ? null : <ProblemAlert problem={job.error} />}
      {sent === undefined ? null : (
        <PrintStatus sent={sent} job={job.data?.id === sent.printJobId ? job.data : undefined} />
      )}
    </form>
  );
}

/** Asks again until the device has answered; a failed ask shows its problem instead. */
function pollWhileWaiting(job: PrintJob | undefined): number | false {
  return job === undefined || job.status === 'waiting' ? POLL_MS : false;
}

/** How the job is going: waiting for the PC, printed, refused by the printer, or never taken. */
function PrintStatus({ sent, job }: { sent: Printed; job: PrintJob | undefined }) {
  const { t } = useTranslation('reporting');
  const printer = sent.printer.name;
  switch (job?.status) {
    case 'printed':
      return <Alert tone="success">{t('print.printed', { printer, number: sent.versionNumber })}</Alert>;
    case 'failed':
      return <Alert tone="danger">{t('print.failed', { printer, reason: job.reason ?? '' })}</Alert>;
    case 'expired':
      return <Alert tone="warning">{t('print.expired')}</Alert>;
    default:
      return <Alert tone="info">{t('print.waiting', { printer })}</Alert>;
  }
}
