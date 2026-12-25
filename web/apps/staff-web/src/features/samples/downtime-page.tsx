import { newIdempotencyKey } from '@labos/api-client';
import { type PrintJob, PrinterKind, useGetPrintJob, useListPrinters } from '@labos/api-client/connect';
import { useOutcome } from '@labos/api-client/outcomes';
import { type Site, useListSites } from '@labos/api-client/platform';
import {
  type DowntimeBlock,
  type DowntimeLabelPrint,
  getListDowntimeBlocksQueryKey,
  useListDowntimeBlocks,
  usePrintDowntimeLabels,
  useReserveDowntimeBlock,
} from '@labos/api-client/specimen';
import { formatDateTime, formatNumber } from '@labos/i18n';
import {
  Alert,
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
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan, useIncludes } from '../../app/session';
import { ConnectPermissions, DEVICES_FEATURE } from '../lab-connect/permissions';
import { SAMPLES_FEATURE, SamplePermissions } from './permissions';

/** The fewest and most sample IDs a block holds, and the most labels a print carries (server: DowntimeBlocks). */
const MIN_SIZE = 50;
const MAX_SIZE = 1000;
const MAX_RUN = 250;
/** How often a job's status is asked for while its device hasn't answered. */
const POLL_MS = 1_000;
/** A count as typed: digits only; the server checks the range. */
const COUNT = /^[0-9]{1,4}$/;
/** The tube rows the paper form prints. */
const PAPER_TUBES = 6;
/** What the paper form asks of each tube, for back-entry to take (ADR-092). */
const PAPER_COLUMNS = ['tube', 'label', 'collectedAt', 'receivedAt', 'collectedBy'] as const;

/**
 * The downtime kit (ADR-092): blocks of sample IDs kept for each site's pre-printed labels, which
 * the lab admin reserves and prints through Lab Connect, and the paper form the desk fills in while
 * the system is down. Only the paper form prints from the browser.
 */
export function DowntimePage() {
  const { t } = useTranslation('specimen');
  useDocumentTitle(t('downtime.title'));
  return (
    <ScreenAccess feature={SAMPLES_FEATURE} permission={SamplePermissions.manageDowntime}>
      <div className="flex max-w-5xl flex-col gap-6">
        <Blocks />
        <ReserveBlock />
        <PaperForm />
      </div>
    </ScreenAccess>
  );
}

function Blocks() {
  const { t } = useTranslation(['specimen', 'common']);
  const clock = useLabClock();
  const blocks = useListDowntimeBlocks();
  const sites = useListSites();
  const devicesIncluded = useIncludes(DEVICES_FEATURE);
  const seesPrinters = useCan(ConnectPermissions.viewPrinters);
  const canPrint = devicesIncluded && seesPrinters;
  const [open, setOpen] = useState<string>();
  const siteName = (id: string) => sites.data?.items.find((site) => site.id === id)?.name ?? '';
  const chosen = blocks.data?.items.find((block) => block.id === open);
  return (
    <Card className="print:hidden">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('downtime.title')}</h1>
        <p className="max-w-prose text-muted-foreground">{t('downtime.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {blocks.isError ? (
          <ProblemAlert problem={blocks.error} onRetry={() => void blocks.refetch()} />
        ) : blocks.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : blocks.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('downtime.empty')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('downtime.columns.site')}</TableHeader>
                <TableHeader>{t('downtime.columns.ids')}</TableHeader>
                <TableHeader>{t('downtime.columns.used')}</TableHeader>
                <TableHeader>{t('downtime.columns.reserved')}</TableHeader>
                <TableHeader>
                  <span className="sr-only">{t('downtime.columns.actions')}</span>
                </TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {blocks.data.items.map((block) => (
                <TableRow key={block.id}>
                  <TableCell>{siteName(block.siteId)}</TableCell>
                  <TableCell className="font-mono tabular-nums">
                    {t('downtime.range', { first: block.firstSampleId, last: block.lastSampleId })}
                  </TableCell>
                  <TableCell className="tabular-nums">
                    {t('downtime.usedOf', { used: formatNumber(block.used), size: formatNumber(block.size) })}
                  </TableCell>
                  <TableCell>{formatDateTime(block.createdAt, clock)}</TableCell>
                  <TableCell>
                    {canPrint ? (
                      <div className="flex justify-end">
                        <Button
                          size="sm"
                          variant="secondary"
                          aria-label={t('downtime.print.openLabel', { first: block.firstSampleId })}
                          onClick={() => {
                            setOpen(block.id);
                          }}
                        >
                          {t('downtime.print.open')}
                        </Button>
                      </div>
                    ) : null}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
        {chosen === undefined ? null : <PrintRun key={chosen.id} block={chosen} siteName={siteName(chosen.siteId)} />}
      </CardContent>
    </Card>
  );
}

/** Prints a run of [block]'s labels, at most [MAX_RUN], on a label printer at its site. Each print is its own job. */
function PrintRun({ block, siteName }: { block: DowntimeBlock; siteName: string }) {
  const { t } = useTranslation(['specimen', 'common']);
  const id = useId();
  const printers = useListPrinters({ siteId: block.siteId, kind: PrinterKind.label });
  const [printerId, setPrinterId] = useState('');
  const [from, setFrom] = useState('1');
  const [to, setTo] = useState(String(Math.min(block.size, MAX_RUN)));
  const [problem, setProblem] = useState<'from' | 'to'>();
  const send = usePrintDowntimeLabels();
  const job = useGetPrintJob(send.data?.printJobId ?? '', {
    query: {
      enabled: send.data !== undefined,
      refetchInterval: (query) =>
        query.state.status === 'error' || (query.state.data !== undefined && query.state.data.status !== 'waiting')
          ? false
          : POLL_MS,
    },
  });
  const available = printers.data?.items ?? [];
  const chosen =
    available.find((printer) => printer.id === printerId) ??
    available.find((printer) => printer.online) ??
    available[0];
  const serverError = (field: 'from' | 'to') =>
    send.error?.errorFor(field) === undefined ? undefined : t('downtime.print.problems.range', { max: MAX_RUN });

  if (printers.isError) return <ProblemAlert problem={printers.error} onRetry={() => void printers.refetch()} />;
  if (printers.isPending) return <p className="text-muted-foreground">{t('common:status.loading')}</p>;
  return (
    <section aria-labelledby={`${id}-title`} className="flex flex-col gap-3 rounded-md border border-border p-4">
      <h2 id={`${id}-title`} className="font-medium">
        {t('downtime.print.title', { first: block.firstSampleId, site: siteName })}
      </h2>
      {chosen === undefined ? (
        <p className="text-muted-foreground">{t('downtime.print.noPrinter')}</p>
      ) : (
        <form
          noValidate
          className="flex flex-wrap items-end gap-3"
          onSubmit={(event) => {
            event.preventDefault();
            const first = COUNT.test(from) ? Number(from) : 0;
            const last = COUNT.test(to) ? Number(to) : 0;
            const found =
              first < 1 || first > block.size
                ? 'from'
                : last < first || last > block.size || last - first + 1 > MAX_RUN
                  ? 'to'
                  : undefined;
            setProblem(found);
            if (found !== undefined) return;
            // A key for each print: printing the same run again is a reprint, not a retry.
            send.mutate({
              blockId: block.id,
              data: { printerId: chosen.id, from: first, to: last },
              headers: { 'Idempotency-Key': newIdempotencyKey() },
            });
          }}
        >
          <Field id={`${id}-printer`} label={t('downtime.print.printer')}>
            {(control) => (
              <Select
                {...control}
                className="min-w-64"
                value={chosen.id}
                onChange={(event) => {
                  setPrinterId(event.target.value);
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
          <Field
            id={`${id}-from`}
            label={t('downtime.print.from')}
            error={problem === 'from' ? t('downtime.print.problems.range', { max: MAX_RUN }) : serverError('from')}
            className="w-28"
          >
            {(control) => (
              <Input
                {...control}
                inputMode="numeric"
                value={from}
                onChange={(event) => {
                  setFrom(event.target.value);
                }}
              />
            )}
          </Field>
          <Field
            id={`${id}-to`}
            label={t('downtime.print.to')}
            error={problem === 'to' ? t('downtime.print.problems.range', { max: MAX_RUN }) : serverError('to')}
            className="w-28"
          >
            {(control) => (
              <Input
                {...control}
                inputMode="numeric"
                value={to}
                onChange={(event) => {
                  setTo(event.target.value);
                }}
              />
            )}
          </Field>
          <Button type="submit" disabled={send.isPending}>
            {send.isPending ? t('downtime.print.sending') : t('downtime.print.submit')}
          </Button>
        </form>
      )}
      {send.error === null || send.error.errors.length > 0 ? null : <ProblemAlert problem={send.error} />}
      {job.error === null ? null : <ProblemAlert problem={job.error} />}
      {send.data === undefined ? null : (
        <RunStatus sent={send.data} job={job.data?.id === send.data.printJobId ? job.data : undefined} />
      )}
    </section>
  );
}

/** How the print is going: waiting for the PC, printed, refused by the printer, or never taken. */
function RunStatus({ sent, job }: { sent: DowntimeLabelPrint; job: PrintJob | undefined }) {
  const { t } = useTranslation('specimen');
  const values = { first: sent.firstSampleId, last: sent.lastSampleId, printer: sent.printer.name };
  switch (job?.status) {
    case 'printed':
      return <Alert tone="success">{t('downtime.print.printed', values)}</Alert>;
    case 'failed':
      return (
        <Alert tone="danger">
          {t('visitSamples.print.failed', { printer: sent.printer.name, reason: job.reason ?? '' })}
        </Alert>
      );
    case 'expired':
      return <Alert tone="warning">{t('visitSamples.print.expired')}</Alert>;
    default:
      return <Alert tone="info">{t('downtime.print.waiting', values)}</Alert>;
  }
}

/** The lab admin's form for a site's new downtime block. Each block has its own idempotency key, so a retry never reserves two. */
function ReserveBlock() {
  const { t } = useTranslation(['specimen', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const sites = useListSites();
  const open: Site[] = sites.data?.items.filter((site) => site.status === 'active') ?? [];
  const [key, setKey] = useState(newIdempotencyKey);
  const [site, setSite] = useState('');
  const [size, setSize] = useState('200');
  const [sizeProblem, setSizeProblem] = useState(false);
  const [done, setDone] = useOutcome();
  const siteId = site === '' ? (open[0]?.id ?? '') : site;
  const reserve = useReserveDowntimeBlock({
    mutation: {
      onSuccess: (block) => {
        void queryClient.invalidateQueries({ queryKey: getListDowntimeBlocksQueryKey() });
        setKey(newIdempotencyKey());
        setDone(t('downtime.reserve.reserved', { first: block.firstSampleId, last: block.lastSampleId }));
      },
    },
  });
  const sizeError =
    sizeProblem || reserve.error?.errorFor('size') !== undefined
      ? t('downtime.reserve.problems.size', { min: MIN_SIZE, max: MAX_SIZE })
      : undefined;
  const siteError = reserve.error?.errorFor('siteId') === undefined ? undefined : t('downtime.reserve.problems.site');

  return (
    <Card className="print:hidden">
      <CardHeader>
        <h2 className="text-lg font-semibold">{t('downtime.reserve.title')}</h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {reserve.error === null || reserve.error.errors.length > 0 ? null : <ProblemAlert problem={reserve.error} />}
        <form
          noValidate
          className="flex flex-wrap items-end gap-4"
          onSubmit={(event) => {
            event.preventDefault();
            setDone(undefined);
            const count = COUNT.test(size.trim()) ? Number(size.trim()) : 0;
            const problem = count < MIN_SIZE || count > MAX_SIZE;
            setSizeProblem(problem);
            if (problem || siteId === '') return;
            reserve.mutate({ data: { siteId, size: count }, headers: { 'Idempotency-Key': key } });
          }}
        >
          {open.length > 1 ? (
            <Field id={`${id}-site`} label={t('downtime.reserve.site')} error={siteError} className="w-64">
              {(control) => (
                <Select
                  {...control}
                  value={siteId}
                  onChange={(event) => {
                    setSite(event.target.value);
                  }}
                >
                  {open.map((each) => (
                    <option key={each.id} value={each.id}>
                      {each.name}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
          ) : null}
          <Field
            id={`${id}-size`}
            label={t('downtime.reserve.size')}
            hint={t('downtime.reserve.sizeHint', { min: MIN_SIZE, max: MAX_SIZE })}
            error={sizeError}
            className="w-48"
          >
            {(control) => (
              <Input
                {...control}
                inputMode="numeric"
                value={size}
                onChange={(event) => {
                  setSize(event.target.value);
                }}
              />
            )}
          </Field>
          <Button type="submit" disabled={reserve.isPending || siteId === ''}>
            {reserve.isPending ? t('downtime.reserve.submitting') : t('downtime.reserve.submit')}
          </Button>
        </form>
      </CardContent>
    </Card>
  );
}

/** The paper form the desk fills in for each patient while the system is down; it prints from the browser. */
function PaperForm() {
  const { t } = useTranslation('specimen');
  return (
    <>
      <Card className="print:hidden">
        <CardHeader className="flex flex-col gap-2">
          <h2 className="text-lg font-semibold">{t('downtime.paper.title')}</h2>
          <p className="max-w-prose text-muted-foreground">{t('downtime.paper.intro')}</p>
        </CardHeader>
        <CardContent>
          <Button
            variant="secondary"
            onClick={() => {
              window.print();
            }}
          >
            {t('downtime.paper.print')}
          </Button>
        </CardContent>
      </Card>
      <section aria-hidden className="hidden text-black print:block">
        <h1 className="mb-4 text-xl font-semibold">{t('downtime.paper.heading')}</h1>
        <dl className="grid grid-cols-2 gap-x-8 gap-y-6">
          {(['visitAt', 'billNumber', 'patient', 'sexAge', 'mobile', 'referredBy'] as const).map((field) => (
            <div key={field} className="border-b border-black pb-1">
              <dt className="text-sm">{t(`downtime.paper.fields.${field}`)}</dt>
              <dd className="h-6" />
            </div>
          ))}
        </dl>
        <div className="mt-6 border-b border-black pb-1">
          <p className="text-sm">{t('downtime.paper.fields.tests')}</p>
          <div className="h-16" />
        </div>
        <table className="mt-6 w-full border-collapse text-sm">
          <thead>
            <tr>
              {PAPER_COLUMNS.map((column) => (
                <th key={column} className="border border-black p-2 text-left font-medium">
                  {t(`downtime.paper.columns.${column}`)}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {Array.from({ length: PAPER_TUBES }, (_, row) => (
              <tr key={row}>
                {PAPER_COLUMNS.map((column) => (
                  <td key={column} className="h-12 border border-black p-2" />
                ))}
              </tr>
            ))}
          </tbody>
        </table>
        <p className="mt-6 text-sm">{t('downtime.paper.footer')}</p>
      </section>
    </>
  );
}
