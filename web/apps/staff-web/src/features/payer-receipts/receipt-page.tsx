import { ApiProblem } from '@labos/api-client';
import {
  getGetBillQueryKey,
  getGetPayerReceiptQueryKey,
  getListDuesQueryKey,
  getListPayerDuesQueryKey,
  getListPayerReceiptsQueryKey,
  type PayerReceipt,
  useClearCheque,
  useGetPayerReceipt,
  useRecordTaxCertificate,
  useReturnCheque,
  useReversePayerReceipt,
} from '@labos/api-client/billing';
import { latestProblem, useOutcome } from '@labos/api-client/outcomes';
import { formatDate, formatDateTime, formatRupees } from '@labos/i18n';
import {
  Alert,
  Badge,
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
import { useQueryClient } from '@tanstack/react-query';
import { Link, useParams, useRouterState } from '@tanstack/react-router';
import { type ReactNode, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { BILLS_FEATURE } from '../bills/permissions';
import { RefundPermissions } from '../refunds/permissions';
import { PayerReceiptPermissions } from './permissions';

/** The longest reason and certificate number the server takes (server: PayerReceiptTerms). */
const MAX_REASON = 200;
const MAX_CERTIFICATE = 50;

export function PayerReceiptPage() {
  const { payerReceiptId } = useParams({ from: '/payer-receipts/$payerReceiptId' });
  return (
    <ScreenAccess feature={BILLS_FEATURE} permission={PayerReceiptPermissions.manage}>
      <ReceiptScreen id={payerReceiptId} />
    </ScreenAccess>
  );
}

function ReceiptScreen({ id }: { id: string }) {
  const { t } = useTranslation(['billing', 'common']);
  const receipt = useGetPayerReceipt(id);
  const made = useRouterState({ select: (state) => state.location.state.payerReceiptMade });
  const [done, setDone] = useOutcome();
  // Taking the money off its bills is approved like a refund, in one step (ADR-139).
  const canReverse = useCan(RefundPermissions.approve);
  useDocumentTitle(receipt.data?.payerName ?? t('common:status.loading'));
  if (receipt.isError) return <ProblemAlert problem={receipt.error} onRetry={() => void receipt.refetch()} />;
  if (receipt.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  const message = done ?? (made === true ? t(`payerReceipts.made.${receipt.data.method}`) : undefined);
  return (
    <div className="flex max-w-4xl flex-col gap-4">
      {message === undefined ? null : <Alert tone="success">{message}</Alert>}
      <ReceiptCard receipt={receipt.data} />
      {receipt.data.status === 'waiting' ? <SettleCheque receipt={receipt.data} onSettled={setDone} /> : null}
      {receipt.data.status === 'recorded' && receipt.data.taxPaise > 0 ? (
        <Certificate key={receipt.data.version} receipt={receipt.data} onRecorded={setDone} />
      ) : null}
      {receipt.data.status === 'recorded' && canReverse ? (
        <Reversal receipt={receipt.data} onReversed={setDone} />
      ) : null}
    </div>
  );
}

/** How a receipt stands: its cheque at the bank or returned, or its money in, with a certificate still to come. */
export function ReceiptStatusBadge({ receipt }: { receipt: PayerReceipt }) {
  const { t } = useTranslation('billing');
  if (receipt.status === 'waiting') return <Badge tone="warning">{t('payerReceipts.statuses.waiting')}</Badge>;
  if (receipt.status === 'reversed') return <Badge tone="danger">{t('payerReceipts.statuses.reversed')}</Badge>;
  if (receipt.status === 'returned') return <Badge tone="danger">{t('payerReceipts.statuses.returned')}</Badge>;
  return (
    <span className="flex flex-wrap gap-1">
      <Badge tone="success">{t('payerReceipts.statuses.recorded')}</Badge>
      {receipt.taxPaise > 0 && receipt.taxCertificate === undefined ? (
        <Badge tone="warning">{t('payerReceipts.statuses.certificateDue')}</Badge>
      ) : null}
    </span>
  );
}

function ReceiptCard({ receipt }: { receipt: PayerReceipt }) {
  const { t } = useTranslation('billing');
  const clock = useLabClock();
  const at = (instant: string, name: string | undefined) =>
    name === undefined
      ? formatDateTime(instant, clock)
      : t('bill.issuedBy', { time: formatDateTime(instant, clock), name });
  return (
    <Card>
      <CardHeader className="flex flex-row flex-wrap items-center gap-3">
        <h1 className="text-xl font-semibold">{receipt.payerName}</h1>
        <ReceiptStatusBadge receipt={receipt} />
      </CardHeader>
      <CardContent className="flex flex-col gap-6">
        <dl className="grid gap-x-6 gap-y-4 sm:grid-cols-2">
          <Detail term={t(`method.${receipt.method}`)}>
            <span className="font-mono">{receipt.reference ?? '—'}</span>
            {receipt.bankName === undefined ? null : ` · ${receipt.bankName}`}
          </Detail>
          <Detail term={t(dateLabel(receipt.method))}>{formatDate(receipt.datedOn)}</Detail>
          <Detail term={t('payerReceipts.money')}>
            <span className="text-lg font-semibold tabular-nums">{formatRupees(receipt.moneyPaise)}</span>
          </Detail>
          <Detail term={t('payerReceipts.tax')}>
            <span className="tabular-nums">{formatRupees(receipt.taxPaise)}</span>
          </Detail>
          <Detail term={t('payerReceipts.list.recordedAt')}>{at(receipt.recordedAt, receipt.recordedBy)}</Detail>
          {receipt.method === 'cheque' && receipt.settledAt !== undefined ? (
            <Detail term={t(receipt.status === 'returned' ? 'payerReceipts.returnedAt' : 'payerReceipts.clearedAt')}>
              {at(receipt.settledAt, receipt.settledBy)}
            </Detail>
          ) : null}
          {receipt.reversedAt === undefined ? null : (
            <Detail term={t('payerReceipts.reversal.at')}>{at(receipt.reversedAt, receipt.reversedBy)}</Detail>
          )}
          {receipt.returnReason === undefined ? null : (
            <Detail
              term={t(receipt.status === 'reversed' ? 'payerReceipts.reversal.reason' : 'payerReceipts.return.reason')}
            >
              {receipt.returnReason}
            </Detail>
          )}
          {receipt.taxCertificate === undefined ? null : (
            <Detail term={t('payerReceipts.certificate.number')}>
              <span className="font-mono">{receipt.taxCertificate.number}</span>{' '}
              <span className="text-sm text-muted-foreground">
                {at(receipt.taxCertificate.recordedAt, receipt.taxCertificate.recordedBy)}
              </span>
            </Detail>
          )}
        </dl>
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('dues.columns.bill')}</TableHeader>
              <TableHeader>{t('dues.columns.patient')}</TableHeader>
              <TableHeader className="text-right">{t('payerReceipts.money')}</TableHeader>
              <TableHeader className="text-right">{t('payerReceipts.tax')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {receipt.lines.map((line) => (
              <TableRow key={line.billId}>
                <TableCell>
                  <Link
                    to="/bills/$billId"
                    params={{ billId: line.billId }}
                    className="font-mono text-primary underline-offset-4 hover:underline"
                  >
                    {line.number}
                  </Link>
                </TableCell>
                <TableCell>
                  {line.patient.fullName}{' '}
                  <span className="font-mono text-sm text-muted-foreground">{line.patient.number}</span>
                </TableCell>
                <TableCell className="text-right tabular-nums">{formatRupees(line.amountPaise)}</TableCell>
                <TableCell className="text-right tabular-nums">
                  {line.taxPaise === 0 ? '—' : formatRupees(line.taxPaise)}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </CardContent>
    </Card>
  );
}

/** What the date of a receipt by [method] is called. */
export function dateLabel(method: PayerReceipt['method']) {
  switch (method) {
    case 'cheque':
      return 'payerReceipts.new.chequeDate' as const;
    case 'bank-transfer':
      return 'payerReceipts.new.transferDate' as const;
    case 'upi':
    case 'card':
      return 'payerReceipts.new.paymentDate' as const;
    case 'tax-deducted':
      return 'payerReceipts.new.deductedDate' as const;
  }
}

/** Puts a changed receipt on screen, and has what it changes read again: its bills, what is due, and the lists. */
function useReceiptChanged(): { changed: (receipt: PayerReceipt) => void; reload: (id: string) => void } {
  const queryClient = useQueryClient();
  return {
    changed: (receipt) => {
      queryClient.setQueryData(getGetPayerReceiptQueryKey(receipt.id), receipt);
      receipt.lines.forEach((line) => {
        void queryClient.invalidateQueries({ queryKey: getGetBillQueryKey(line.billId) });
      });
      void queryClient.invalidateQueries({ queryKey: getListDuesQueryKey() });
      void queryClient.invalidateQueries({ queryKey: getListPayerDuesQueryKey() });
      void queryClient.invalidateQueries({ queryKey: getListPayerReceiptsQueryKey() });
    },
    reload: (id) => void queryClient.invalidateQueries({ queryKey: getGetPayerReceiptQueryKey(id) }),
  };
}

interface SettleChequeProps {
  receipt: PayerReceipt;
  onSettled: (message: string) => void;
}

/** What the bank did with the cheque: cleared it, which pays its bills for good, or returned it, with why. */
function SettleCheque({ receipt, onSettled }: SettleChequeProps) {
  const { t } = useTranslation('billing');
  const id = useId();
  const input = useRef<HTMLInputElement>(null);
  const [reason, setReason] = useState('');
  const [missing, setMissing] = useState(false);
  const { changed, reload } = useReceiptChanged();
  const onError = (error: ApiProblem) => {
    if (error instanceof ApiProblem && error.status === 412) reload(receipt.id);
  };
  const clear = useClearCheque({
    mutation: {
      onSuccess: (updated) => {
        changed(updated);
        onSettled(t('payerReceipts.clear.done'));
      },
      onError,
    },
  });
  const giveBack = useReturnCheque({
    mutation: {
      onSuccess: (updated) => {
        changed(updated);
        onSettled(t('payerReceipts.return.done'));
      },
      onError,
    },
  });
  const headers = { 'If-Match': `"${String(receipt.version)}"` };
  const busy = clear.isPending || giveBack.isPending;
  const error = latestProblem(clear, giveBack);
  return (
    <Card aria-labelledby={`${id}-title`}>
      <CardHeader>
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('payerReceipts.settle')}
        </h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-6">
        {error === null ? null : <ProblemAlert problem={error} />}
        <div className="flex flex-col gap-3">
          <p className="max-w-prose text-sm text-muted-foreground">{t('payerReceipts.clear.intro')}</p>
          <Button
            className="w-fit"
            disabled={busy}
            onClick={() => {
              clear.mutate({ payerReceiptId: receipt.id, headers });
            }}
          >
            {t('payerReceipts.clear.submit')}
          </Button>
        </div>
        <form
          noValidate
          aria-label={t('payerReceipts.return.submit')}
          className="flex flex-col gap-3 border-t border-border pt-4"
          onSubmit={(event) => {
            event.preventDefault();
            const why = reason.trim();
            setMissing(why === '');
            if (why === '') {
              input.current?.focus();
              return;
            }
            giveBack.mutate({ payerReceiptId: receipt.id, data: { reason: why }, headers });
          }}
        >
          <Field
            id={`${id}-reason`}
            label={t('payerReceipts.return.reason')}
            hint={t('payerReceipts.return.reasonHint')}
            error={missing ? t('payerReceipts.return.reasonRequired') : undefined}
            className="max-w-md"
            required
          >
            {(control) => (
              <Input
                {...control}
                ref={input}
                value={reason}
                maxLength={MAX_REASON}
                autoComplete="off"
                onChange={(event) => {
                  setReason(event.target.value);
                }}
              />
            )}
          </Field>
          <Button type="submit" variant="secondary" className="w-fit" disabled={busy}>
            {t('payerReceipts.return.submit')}
          </Button>
        </form>
      </CardContent>
    </Card>
  );
}

interface ReversalProps {
  receipt: PayerReceipt;
  onReversed: (message: string) => void;
}

/** Takes the receipt's money off its bills, for money put on the wrong ones or taken back by the bank (ADR-139). */
function Reversal({ receipt, onReversed }: ReversalProps) {
  const { t } = useTranslation('billing');
  const id = useId();
  const input = useRef<HTMLInputElement>(null);
  const [open, setOpen] = useState(false);
  const [reason, setReason] = useState('');
  const [missing, setMissing] = useState(false);
  const { changed, reload } = useReceiptChanged();
  const reverse = useReversePayerReceipt({
    mutation: {
      onSuccess: (updated) => {
        changed(updated);
        onReversed(t('payerReceipts.reversal.done'));
      },
      onError: (error) => {
        if (error instanceof ApiProblem && error.status === 412) reload(receipt.id);
      },
    },
  });
  if (!open) {
    return (
      <Button
        variant="secondary"
        className="w-fit"
        onClick={() => {
          setOpen(true);
        }}
      >
        {t('payerReceipts.reversal.open')}
      </Button>
    );
  }
  return (
    <Card aria-labelledby={`${id}-title`}>
      <CardHeader>
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('payerReceipts.reversal.open')}
        </h2>
      </CardHeader>
      <CardContent>
        <form
          noValidate
          aria-labelledby={`${id}-title`}
          className="flex flex-col gap-3"
          onSubmit={(event) => {
            event.preventDefault();
            const why = reason.trim();
            setMissing(why === '');
            if (why === '') {
              input.current?.focus();
              return;
            }
            reverse.mutate({
              payerReceiptId: receipt.id,
              data: { reason: why },
              headers: { 'If-Match': `"${String(receipt.version)}"` },
            });
          }}
        >
          {reverse.error === null ? null : <ProblemAlert problem={reverse.error} />}
          <p className="max-w-prose text-sm text-muted-foreground">{t('payerReceipts.reversal.intro')}</p>
          <Field
            id={`${id}-reason`}
            label={t('payerReceipts.reversal.reason')}
            error={missing ? t('payerReceipts.reversal.reasonRequired') : undefined}
            className="max-w-md"
            required
          >
            {(control) => (
              <Input
                {...control}
                ref={input}
                value={reason}
                maxLength={MAX_REASON}
                autoComplete="off"
                onChange={(event) => {
                  setReason(event.target.value);
                }}
              />
            )}
          </Field>
          <div className="flex gap-3">
            <Button type="submit" disabled={reverse.isPending}>
              {t('payerReceipts.reversal.submit')}
            </Button>
            <Button
              type="button"
              variant="ghost"
              onClick={() => {
                setOpen(false);
              }}
            >
              {t('payerReceipts.reversal.cancel')}
            </Button>
          </div>
        </form>
      </CardContent>
    </Card>
  );
}

interface CertificateProps {
  receipt: PayerReceipt;
  onRecorded: (message: string) => void;
}

/** The number of the payer's certificate of the tax it deducted, recorded when it comes and corrected if mistyped. */
function Certificate({ receipt, onRecorded }: CertificateProps) {
  const { t } = useTranslation('billing');
  const id = useId();
  const input = useRef<HTMLInputElement>(null);
  const [number, setNumber] = useState(receipt.taxCertificate?.number ?? '');
  const [missing, setMissing] = useState(false);
  const { changed, reload } = useReceiptChanged();
  const record = useRecordTaxCertificate({
    mutation: {
      onSuccess: (updated) => {
        changed(updated);
        onRecorded(t('payerReceipts.certificate.done'));
      },
      onError: (error) => {
        if (error instanceof ApiProblem && error.status === 412) reload(receipt.id);
      },
    },
  });
  return (
    <Card aria-labelledby={`${id}-title`}>
      <CardHeader>
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('payerReceipts.certificate.title')}
        </h2>
      </CardHeader>
      <CardContent>
        <form
          noValidate
          aria-labelledby={`${id}-title`}
          className="flex flex-col gap-3"
          onSubmit={(event) => {
            event.preventDefault();
            const typed = number.trim();
            setMissing(typed === '');
            if (typed === '') {
              input.current?.focus();
              return;
            }
            record.mutate({
              payerReceiptId: receipt.id,
              data: { number: typed },
              headers: { 'If-Match': `"${String(receipt.version)}"` },
            });
          }}
        >
          {record.error === null ? null : <ProblemAlert problem={record.error} />}
          <Field
            id={`${id}-number`}
            label={t('payerReceipts.certificate.number')}
            hint={t('payerReceipts.certificate.hint')}
            error={missing ? t('payerReceipts.certificate.required') : undefined}
            className="max-w-md"
            required
          >
            {(control) => (
              <Input
                {...control}
                ref={input}
                value={number}
                maxLength={MAX_CERTIFICATE}
                autoComplete="off"
                className="font-mono"
                onChange={(event) => {
                  setNumber(event.target.value);
                }}
              />
            )}
          </Field>
          <Button type="submit" variant="secondary" className="w-fit" disabled={record.isPending}>
            {t('payerReceipts.certificate.submit')}
          </Button>
        </form>
      </CardContent>
    </Card>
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
