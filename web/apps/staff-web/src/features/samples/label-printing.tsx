import { newIdempotencyKey } from '@labos/api-client';
import { type PrintJob, PrinterKind, useGetPrintJob, useListPrinters } from '@labos/api-client/connect';
import { type LabelPrint, usePrintLabels } from '@labos/api-client/specimen';
import { Alert, Button, Field, Select } from '@labos/ui';
import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useRememberedState } from '../../app/screen-memory';
import { useCan, useIncludes } from '../../app/session';
import { ConnectPermissions, DEVICES_FEATURE } from '../lab-connect/permissions';
import { SamplePermissions } from './permissions';

/** How often a job's status is asked for while its device hasn't answered. */
const POLL_MS = 1_000;

/** Whether the user may print labels here: the plan has Lab Connect and they make labels and see printers. */
export function useCanPrintLabels(): boolean {
  const included = useIncludes(DEVICES_FEATURE);
  const makesLabels = useCan(SamplePermissions.makeLabels);
  const seesPrinters = useCan(ConnectPermissions.viewPrinters);
  return included && makesLabels && seesPrinters;
}

/**
 * Printing a visit's labels on a printer at its site, through its Lab Connect PC (ADR-042), and
 * following the job until the printer has it. The user's printer is remembered for each site.
 * Asks for nothing unless [enabled].
 */
export function useLabelPrinting(visitId: string, siteId: string, enabled: boolean) {
  const printers = useListPrinters({ siteId, kind: PrinterKind.label }, { query: { enabled } });
  const [preferred, prefer] = useRememberedState<string | undefined>(`specimen.labelPrinter.${siteId}`, undefined);
  const available = printers.data?.items ?? [];
  const chosen =
    available.find((printer) => printer.id === preferred) ??
    available.find((printer) => printer.online) ??
    available[0];
  const send = usePrintLabels();
  const sent = send.data;
  const job = useGetPrintJob(sent?.printJobId ?? '', {
    query: {
      enabled: sent !== undefined,
      refetchInterval: (query) => (query.state.status === 'error' ? false : pollWhileWaiting(query.state.data)),
    },
  });

  return {
    printers,
    available,
    chosen,
    choose: prefer,
    /** Prints the labels of [specimenIds], or of every sample of the visit. */
    print: (specimenIds?: string[]) => {
      if (chosen === undefined) return;
      // A key for each print: printing the same labels again is a reprint, not a retry.
      send.mutate({
        data: { visitId, printerId: chosen.id, ...(specimenIds === undefined ? {} : { specimenIds }) },
        headers: { 'Idempotency-Key': newIdempotencyKey() },
      });
    },
    sending: send.isPending,
    error: send.error ?? job.error,
    sent,
    job: job.data?.id === sent?.printJobId ? job.data : undefined,
  };
}

/** Asks again until the device has answered; a failed ask shows its problem instead. */
function pollWhileWaiting(job: PrintJob | undefined): number | false {
  return job === undefined || job.status === 'waiting' ? POLL_MS : false;
}

export type LabelPrinting = ReturnType<typeof useLabelPrinting>;

/** The printer to use, the button that prints every label, and how the last print went. */
export function LabelPrinter({ printing }: { printing: LabelPrinting }) {
  const { t } = useTranslation(['specimen', 'common']);
  const id = useId();
  const { printers, available, chosen } = printing;

  if (printers.isError) return <ProblemAlert problem={printers.error} onRetry={() => void printers.refetch()} />;
  if (printers.isPending) return <p className="text-muted-foreground">{t('common:status.loading')}</p>;
  if (chosen === undefined) return <p className="text-muted-foreground">{t('visitSamples.print.noPrinter')}</p>;
  return (
    <div className="flex flex-col gap-3">
      <div className="flex flex-wrap items-end gap-3">
        <Field id={`${id}-printer`} label={t('visitSamples.print.printer')}>
          {(control) => (
            <Select
              {...control}
              className="min-w-64"
              value={chosen.id}
              onChange={(event) => {
                printing.choose(event.target.value);
              }}
            >
              {available.map((printer) => (
                <option key={printer.id} value={printer.id}>
                  {printer.online ? printer.name : t('visitSamples.print.offline', { name: printer.name })}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <Button
          variant="secondary"
          disabled={printing.sending}
          onClick={() => {
            printing.print();
          }}
        >
          {printing.sending ? t('visitSamples.print.sending') : t('visitSamples.print.all')}
        </Button>
      </div>
      {printing.error === null ? null : <ProblemAlert problem={printing.error} />}
      {printing.sent === undefined ? null : <PrintStatus sent={printing.sent} job={printing.job} />}
    </div>
  );
}

/** How the job is going: waiting for the PC, printed, refused by the printer, or never taken. */
function PrintStatus({ sent, job }: { sent: LabelPrint; job: PrintJob | undefined }) {
  const { t } = useTranslation('specimen');
  const printer = sent.printer.name;
  const count = sent.sampleIds.length;
  switch (job?.status) {
    case 'printed':
      return <Alert tone="success">{t('visitSamples.print.printed', { count, printer })}</Alert>;
    case 'failed':
      return <Alert tone="danger">{t('visitSamples.print.failed', { printer, reason: job.reason ?? '' })}</Alert>;
    case 'expired':
      return <Alert tone="warning">{t('visitSamples.print.expired')}</Alert>;
    default:
      return <Alert tone="info">{t('visitSamples.print.waiting', { count, printer })}</Alert>;
  }
}
