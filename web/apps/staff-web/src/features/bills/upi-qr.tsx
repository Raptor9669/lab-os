import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  type Bill,
  getGetBillQueryKey,
  getListDuesQueryKey,
  getListVisitBillsQueryKey,
  type UpiRequest,
  useCancelUpiRequest,
  useCreateUpiRequest,
  useGetUpiRequest,
} from '@labos/api-client/billing';
import { useOutcome } from '@labos/api-client/outcomes';
import { formatDateTime, formatRupees, parseRupees } from '@labos/i18n';
import { Alert, Button, Card, CardContent, CardHeader, Field, Input } from '@labos/ui';
import { type QueryClient, useQueryClient } from '@tanstack/react-query';
import { type SyntheticEvent, useEffect, useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { amountProblem, typedRupees } from './payment-form';

/** How often the desk's screen asks whether a waiting QR was paid. */
const POLL_MS = 3_000;

interface UpiQrPanelProps {
  bill: Bill;
  /** Says what was received, once the gateway confirms the QR was paid. */
  onPaid: (message: string) => void;
  /** Prints the QR alone, for a patient who pays from a printout. */
  onPrint: () => void;
}

/**
 * A UPI QR for the exact amount, through the lab's own payment gateway (ADR-062): made for what is
 * due, shown until the gateway confirms it was paid, and cancelled to take the payment another way.
 * A lab with no gateway connected is offered none; a QR made before it disconnected still shows.
 */
export function UpiQrPanel({ bill, onPaid, onPrint }: UpiQrPanelProps) {
  const [notice, setNotice] = useOutcome();
  const waiting = bill.upiWaiting;
  if (waiting !== undefined) {
    return (
      <WaitingQr
        key={waiting.id}
        bill={bill}
        request={waiting}
        onPaid={onPaid}
        onClosed={setNotice}
        onPrint={onPrint}
      />
    );
  }
  if (!bill.upiQrAvailable) return null;
  // Keyed by what is due, so each QR starts a fresh form with its own idempotency key.
  return <MakeQr key={bill.duePaise} bill={bill} notice={notice} />;
}

function MakeQr({ bill, notice }: { bill: Bill; notice: string | undefined }) {
  const { t } = useTranslation(['billing', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [amount, setAmount] = useState(() => typedRupees(bill.duePaise));
  const [problem, setProblem] = useState<ReturnType<typeof amountProblem>>();
  const [idempotencyKey] = useState(newIdempotencyKey);
  const make = useCreateUpiRequest({
    mutation: {
      onSuccess: (created) => {
        queryClient.setQueryData(getGetBillQueryKey(bill.id), { ...bill, upiWaiting: created });
      },
      onError: (error) => {
        if (error instanceof ApiProblem && error.errorFor('amountPaise') === 'MoreThanDue')
          setProblem('amountMoreThanDue');
      },
    },
  });
  const placed = make.error instanceof ApiProblem && make.error.errorFor('amountPaise') !== undefined;

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    const issue = amountProblem(amount, bill.duePaise);
    setProblem(issue);
    if (issue !== undefined) return;
    make.mutate({
      billId: bill.id,
      data: { amountPaise: parseRupees(amount) ?? 0 },
      headers: { 'Idempotency-Key': idempotencyKey },
    });
  };

  return (
    <Card aria-labelledby={`${id}-title`} className="print:hidden">
      <CardHeader className="flex flex-col gap-1">
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('upiQr.title')}
        </h2>
        <p className="text-muted-foreground">{t('upiQr.intro')}</p>
      </CardHeader>
      <CardContent>
        <form noValidate className="flex flex-col gap-4" onSubmit={submit}>
          {notice === undefined ? null : <Alert tone="info">{notice}</Alert>}
          {make.error === null || placed ? null : <ProblemAlert problem={make.error} />}
          <Field
            id={`${id}-amount`}
            label={t('upiQr.amount')}
            hint={t('upiQr.amountHint', { due: formatRupees(bill.duePaise) })}
            error={problem === undefined ? undefined : t(`upiQr.validation.${problem}`)}
            required
          >
            {(control) => (
              <Input
                {...control}
                value={amount}
                inputMode="decimal"
                className="max-w-40"
                onChange={(event) => {
                  setAmount(event.target.value);
                }}
              />
            )}
          </Field>
          <Button type="submit" variant="secondary" className="w-fit" disabled={make.isPending}>
            {make.isPending ? t('upiQr.showing') : t('upiQr.show')}
          </Button>
        </form>
      </CardContent>
    </Card>
  );
}

interface WaitingQrProps {
  bill: Bill;
  request: UpiRequest;
  onPaid: (message: string) => void;
  /** Says why the QR no longer waits, when it expired or was cancelled. */
  onClosed: (message: string) => void;
  onPrint: () => void;
}

/** The QR on screen until the gateway confirms it was paid; asked after every few seconds. */
function WaitingQr({ bill, request, onPaid, onClosed, onPrint }: WaitingQrProps) {
  const { t } = useTranslation(['billing', 'common']);
  const id = useId();
  const clock = useLabClock();
  const queryClient = useQueryClient();
  const current = useGetUpiRequest(bill.id, request.id, {
    query: {
      initialData: request,
      refetchInterval: (query) => (query.state.data?.status === 'waiting' ? POLL_MS : false),
    },
  });
  const qr = current.data;
  const status = qr.status;
  const amount = formatRupees(qr.amountPaise);
  const cancel = useCancelUpiRequest({
    mutation: {
      onSuccess: () => {
        onClosed(t('upiQr.cancelled'));
        refreshBill(queryClient, bill);
      },
    },
  });

  useEffect(() => {
    if (status === 'waiting') return;
    if (status === 'paid') onPaid(t('upiQr.paid', { amount }));
    else if (status === 'expired') onClosed(t('upiQr.expired'));
    else if (status === 'cancelled') onClosed(t('upiQr.cancelled'));
    else onClosed(t('upiQr.unmatched', { amount }));
    refreshBill(queryClient, bill);
  }, [status, amount, bill, queryClient, onPaid, onClosed, t]);

  return (
    <Card aria-labelledby={`${id}-title`} className="print:hidden group-data-[printing=qr]:print:block">
      <CardHeader className="flex flex-col gap-1">
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('upiQr.title')}
        </h2>
        <p>{t('upiQr.payTo', { amount, payee: qr.payeeName, vpa: qr.payeeVpa })}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <img
          src={qr.qrCode}
          alt={t('upiQr.image', { amount, payee: qr.payeeName })}
          className="size-64 border border-border bg-white"
        />
        <p className="text-sm text-muted-foreground">
          {t('upiQr.expires', { time: formatDateTime(qr.expiresAt, clock) })}
        </p>
        <p role="status" aria-live="polite" className="font-medium print:hidden">
          {status === 'waiting' ? t('upiQr.waiting') : null}
        </p>
        <p className="text-sm text-muted-foreground print:hidden">{t('upiQr.waitingNote')}</p>
        {cancel.error === null ? null : <ProblemAlert problem={cancel.error} />}
        <div className="flex flex-wrap gap-2 print:hidden">
          <Button variant="secondary" onClick={onPrint}>
            {t('upiQr.print')}
          </Button>
          <Button
            variant="ghost"
            disabled={cancel.isPending || status !== 'waiting'}
            onClick={() => {
              cancel.mutate({ billId: bill.id, upiRequestId: qr.id });
            }}
          >
            {cancel.isPending ? t('upiQr.cancelling') : t('upiQr.cancel')}
          </Button>
        </div>
      </CardContent>
    </Card>
  );
}

/** Loads [bill] afresh, with what it now owes and whether a QR still waits, and the lists it is on. */
function refreshBill(queryClient: QueryClient, bill: Bill) {
  void queryClient.invalidateQueries({ queryKey: getGetBillQueryKey(bill.id) });
  void queryClient.invalidateQueries({ queryKey: getListVisitBillsQueryKey({ visitId: bill.visit.id }) });
  void queryClient.invalidateQueries({ queryKey: getListDuesQueryKey() });
}
