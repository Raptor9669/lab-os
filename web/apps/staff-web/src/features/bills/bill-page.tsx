import { zodResolver } from '@hookform/resolvers/zod';
import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  type Bill,
  type Advance,
  type BillLine,
  getGetBillQueryKey,
  getListDuesQueryKey,
  getListPatientAdvancesQueryKey,
  getListVisitBillsQueryKey,
  type NewPayment,
  type DeskPaymentMethod,
  useCreatePayment,
  type Refund,
  useGetBill,
  useListPatientAdvances,
  useListRefunds,
} from '@labos/api-client/billing';
import { formatDateTime, formatRupees } from '@labos/i18n';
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
import { useQueryClient } from '@tanstack/react-query';
import { Link, useParams, useRouterState } from '@tanstack/react-router';
import { Fragment, type ReactNode, useEffect, useId, useRef, useState } from 'react';
import { Controller, useForm, useWatch } from 'react-hook-form';
import { flushSync } from 'react-dom';
import { useTranslation } from 'react-i18next';
import { browser } from '../../app/browser';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import {
  isPaymentValidationKey,
  paymentDefaults,
  paymentSchema,
  type PaymentValues,
  serverFieldError,
} from './payment-form';
import type { RefundAction } from '../refunds/refund-form';
import { RefundPanel } from '../refunds/refund-panel';
import { PayerReceiptPermissions } from '../payer-receipts/permissions';
import { groupByPackage } from '../visits/package-groups';
import { BILLS_FEATURE, BillPermissions } from './permissions';
import { takesReference } from './payment-reference';
import { SupplierHeader, SupplierStatement } from './supplier';
import { SendBill } from './send-bill';
import { UpiQrPanel } from './upi-qr';
import { PaymentStatus } from './visit-bill';

export function BillPage() {
  const { billId } = useParams({ from: '/bills/$billId' });
  return (
    <ScreenAccess feature={BILLS_FEATURE} readable permission={BillPermissions.view}>
      <BillRecord billId={billId} />
    </ScreenAccess>
  );
}

function BillRecord({ billId }: { billId: string }) {
  const { t } = useTranslation(['billing', 'pricing', 'common']);
  const bill = useGetBill(billId);
  const refunds = useListRefunds({ billId });
  const issued = useRouterState({ select: (state) => state.location.state.billIssued });
  const canTakePayment = useCan(BillPermissions.takePayment);
  const canCreate = useCan(BillPermissions.create);
  const canRecordPayer = useCan(PayerReceiptPermissions.manage);
  const [received, setReceived] = useState<string>();
  const [printingQr, setPrintingQr] = useState(false);
  useDocumentTitle(bill.data?.number ?? t('common:status.loading'));

  // Printing the QR alone: the page marks itself, at once, so print styles leave out all but the QR.
  const printQr = () => {
    flushSync(() => {
      setPrintingQr(true);
    });
    browser.print();
    setPrintingQr(false);
  };

  if (bill.isError) return <ProblemAlert problem={bill.error} onRetry={() => void bill.refetch()} />;
  if (bill.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  return (
    <div className="group flex max-w-4xl flex-col gap-4" data-printing={printingQr ? 'qr' : undefined}>
      <div className="flex flex-col gap-4 print:hidden">
        {received !== undefined ? (
          <Alert tone="success">{received}</Alert>
        ) : issued === true ? (
          <Alert tone="success">{t('bill.issued', { number: bill.data.number })}</Alert>
        ) : null}
        {issued === true && bill.data.supplier.address === undefined ? (
          <Alert tone="warning">{t('bill.noAddress', { site: bill.data.site.name })}</Alert>
        ) : null}
        {bill.data.toBillAgain === true ? (
          <Alert tone="info">
            {t('bill.toBillAgain')}{' '}
            <Link
              to="/visits/$visitId"
              params={{ visitId: bill.data.visit.id }}
              className="font-medium underline underline-offset-4"
            >
              {t('bill.toBillAgainAt', { visit: bill.data.visit.number })}
            </Link>
          </Alert>
        ) : null}
        {bill.data.chequeWaiting === true ? <Alert tone="info">{t('bill.chequeWaiting')}</Alert> : null}
        <Button
          variant="secondary"
          className="w-fit"
          onClick={() => {
            browser.print();
          }}
        >
          {t('bill.print')}
        </Button>
        {canCreate && bill.data.status === 'issued' && bill.data.rateCard?.client === undefined ? (
          <SendBill bill={bill.data} />
        ) : null}
      </div>
      <BillOfSupply bill={bill.data} refunds={refunds.data?.items ?? []} />
      {/* While its cancellation or a cheque waits, the bill takes no payment (ADR-055, ADR-136); while its UPI QR waits, none another way (ADR-062). */}
      {canTakePayment &&
      bill.data.duePaise > 0 &&
      bill.data.chequeWaiting !== true &&
      !cancelling(refunds.data?.items) ? (
        <>
          <UpiQrPanel bill={bill.data} onPaid={setReceived} onPrint={printQr} />
          {bill.data.upiWaiting === undefined ? <TakePayment bill={bill.data} onReceived={setReceived} /> : null}
          {bill.data.upiWaiting === undefined ? (
            <Button asChild variant="secondary" className="w-fit print:hidden">
              <Link to="/shared-payment" state={{ sharedPaymentFor: bill.data.id }}>
                {t('bill.sharedPayment')}
              </Link>
            </Button>
          ) : null}
          {canRecordPayer && bill.data.upiWaiting === undefined ? (
            <Button asChild variant="secondary" className="w-fit print:hidden">
              <Link to="/payer-receipts/new" state={{ payerReceiptFor: { billId: bill.data.id } }}>
                {t('bill.payerReceipt')}
              </Link>
            </Button>
          ) : null}
        </>
      ) : null}
    </div>
  );
}

/** Whether a cancellation of the bill, for good or to bill again, waits for approval. */
function cancelling(refunds: readonly Refund[] | undefined): boolean {
  return (
    refunds?.some(({ kind, status }) => (kind === 'cancellation' || kind === 'rebill') && status === 'pending') ?? false
  );
}

/**
 * What the desk may ask for on [bill] (ADR-055, ADR-139): to bill its tests again, to take off a payment
 * typed wrong, to lower what is due or, once it is paid, give some of it back, and to cancel it for good.
 */
function refundActions(bill: Bill): RefundAction[] {
  // While a cheque waits for the bank, nothing is given back (ADR-136).
  if (bill.status === 'cancelled' || bill.chequeWaiting === true) return [];
  // Tax a payer deducted never reached the lab, so it isn't given back (ADR-136).
  const taxPaise = bill.payments
    .filter((payment) => payment.method === 'tax-deducted' && payment.reversedAt === undefined)
    .reduce((sum, payment) => sum + payment.amountPaise, 0);
  const returnablePaise = bill.paidPaise - taxPaise - bill.refundedPaise;
  return [
    { kind: 'rebill', upToPaise: 0 },
    ...bill.payments
      .filter((payment) => payment.reversible === true)
      .map((payment): RefundAction => ({ kind: 'reversal', payment })),
    ...(bill.duePaise > 0 ? [{ kind: 'credit' as const, upToPaise: bill.duePaise }] : []),
    ...(bill.duePaise === 0 && returnablePaise > 0 ? [{ kind: 'refund' as const, upToPaise: returnablePaise }] : []),
    { kind: 'cancellation', upToPaise: returnablePaise },
  ];
}

/** The bill as it was issued, with what has been paid against it: on screen, and printed. */
function BillOfSupply({ bill, refunds }: { bill: Bill; refunds: readonly Refund[] }) {
  const { t } = useTranslation(['billing', 'pricing', 'common']);
  const grouped = groupByPackage(bill.lines, bill.packages);
  const clock = useLabClock();
  const heading = useRef<HTMLHeadingElement>(null);
  const issuedAt = formatDateTime(bill.issuedAt, clock);

  useEffect(() => {
    heading.current?.focus();
  }, [bill.id]);

  return (
    <Card className="print:border-0 print:shadow-none group-data-[printing=qr]:print:hidden">
      <CardHeader className="flex flex-col gap-1">
        <SupplierHeader supplier={bill.supplier} siteName={bill.site.name} />
        <h1 ref={heading} tabIndex={-1} className="mt-2 text-xl font-semibold outline-none">
          {t('bill.title')}
        </h1>
        {bill.supplementary === true ? (
          <p className="text-sm text-muted-foreground">{t('bill.supplementaryFor', { visit: bill.visit.number })}</p>
        ) : null}
        {bill.replaces === undefined ? null : (
          <p className="text-sm text-muted-foreground">{t('bill.replaces', { number: bill.replaces })}</p>
        )}
        {bill.status === 'cancelled' ? (
          <p>
            <Badge tone="danger">{t('bill.cancelled')}</Badge>
          </p>
        ) : null}
      </CardHeader>
      <CardContent className="flex flex-col gap-6">
        <dl className="grid gap-x-6 gap-y-4 sm:grid-cols-2">
          <Detail term={t('bill.number')}>
            <span className="font-mono">{bill.number}</span>
          </Detail>
          <Detail term={t('bill.issuedAt')}>
            {bill.issuedBy === undefined ? issuedAt : t('bill.issuedBy', { time: issuedAt, name: bill.issuedBy })}
          </Detail>
          <Detail term={t('bill.patient')}>
            {bill.patient.fullName}{' '}
            <span className="font-mono text-sm text-muted-foreground">{bill.patient.number}</span>
          </Detail>
          <Detail term={t('bill.visit')}>
            <Link
              to="/visits/$visitId"
              params={{ visitId: bill.visit.id }}
              className="font-mono text-primary underline-offset-4 hover:underline print:text-foreground"
            >
              {bill.visit.number}
            </Link>
          </Detail>
          {bill.rateCard === undefined ? null : (
            <Detail term={t('bill.rateCard')}>
              {t('bill.onCard', { name: bill.rateCard.name, kind: t(`pricing:cards.kinds.${bill.rateCard.kind}`) })}
            </Detail>
          )}
          {bill.rateCard?.client === undefined ? null : (
            <Detail term={t('bill.client')}>
              <span className="whitespace-pre-line">
                {[bill.rateCard.client.legalName, bill.rateCard.client.address]
                  .filter((each) => each !== undefined)
                  .join('\n')}
              </span>
              {bill.rateCard.client.gstin === undefined ? null : (
                <span className="block">
                  {t('supplier.gstin')} <span className="font-mono">{bill.rateCard.client.gstin}</span>
                </span>
              )}
            </Detail>
          )}
          {bill.supplier.sacCode === undefined ? null : (
            <Detail term={t('supplier.sacCode')}>
              <span className="font-mono">{bill.supplier.sacCode}</span>
            </Detail>
          )}
          {bill.rateCard?.reference === undefined ? null : (
            <Detail term={bill.rateCard.referenceLabel ?? t('bill.reference')}>
              <span className="font-mono">{bill.rateCard.reference}</span>
            </Detail>
          )}
        </dl>
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('bill.columns.line')}</TableHeader>
              <TableHeader>{t('bill.columns.code')}</TableHeader>
              <TableHeader>{t('bill.columns.name')}</TableHeader>
              <TableHeader className="text-right">{t('bill.columns.amount')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {grouped.singles.map((line) => (
              <LineRow key={line.line} line={line} />
            ))}
            {grouped.groups.map(({ pkg, items }) => (
              <Fragment key={`package-${String(pkg.line)}`}>
                <TableRow>
                  <TableCell />
                  <TableCell className="font-medium">{pkg.code}</TableCell>
                  <TableCell>
                    {pkg.name} <Badge tone="info">{t('bill.package')}</Badge>
                  </TableCell>
                  <TableCell className="text-right tabular-nums">{formatRupees(pkg.amountPaise)}</TableCell>
                </TableRow>
                {items.map((line) => (
                  <LineRow key={line.line} line={line} inPackage />
                ))}
              </Fragment>
            ))}
            {bill.discount === undefined ? null : (
              <>
                <Sum label={t('bill.subtotal')} paise={bill.subtotalPaise} />
                <Sum
                  label={t('bill.discount', { reason: bill.discount.reason })}
                  paise={bill.discount.amountPaise}
                  less
                />
              </>
            )}
            <Sum label={t('bill.total')} paise={bill.totalPaise} />
            <Sum label={t('bill.paid')} paise={bill.paidPaise} />
            {bill.refundedPaise === 0 ? null : <Sum label={t('bill.refunded')} paise={bill.refundedPaise} />}
            {bill.creditedPaise === 0 ? null : <Sum label={t('bill.credited')} paise={bill.creditedPaise} />}
            <Sum label={t('bill.due')} paise={bill.duePaise} />
          </TableBody>
        </Table>
        <PaymentStatus bill={bill} />
        <Payments bill={bill} />
        <RefundPanel
          subject={{ billId: bill.id }}
          number={bill.number}
          refunds={refunds}
          actions={refundActions(bill)}
          tests={bill.lines.map((line) => line.testName)}
        />
        <SupplierStatement supplier={bill.supplier} />
      </CardContent>
    </Card>
  );
}

/** A test on the bill; one in a package sits beneath it, its price in the package's. */
function LineRow({ line, inPackage = false }: { line: BillLine; inPackage?: boolean }) {
  const { t } = useTranslation('billing');
  return (
    <TableRow>
      <TableCell>{line.line}</TableCell>
      <TableCell className={inPackage ? 'pl-8' : 'font-medium'}>{line.testCode}</TableCell>
      <TableCell>{line.testName}</TableCell>
      <TableCell className="text-right tabular-nums">
        {line.amountPaise === undefined ? (
          <span className="text-muted-foreground">{t('bill.inPackage')}</span>
        ) : (
          formatRupees(line.amountPaise)
        )}
      </TableCell>
    </TableRow>
  );
}

/** A sum beneath the bill's lines; one [less] is taken off, and reads so. */
function Sum({ label, paise, less = false }: { label: string; paise: number; less?: boolean }) {
  return (
    <TableRow>
      <TableHeader scope="row" colSpan={3}>
        {label}
      </TableHeader>
      <TableCell className="text-right font-medium tabular-nums">
        {less ? `− ${formatRupees(paise)}` : formatRupees(paise)}
      </TableCell>
    </TableRow>
  );
}

function Payments({ bill }: { bill: Bill }) {
  const { t } = useTranslation('billing');
  const clock = useLabClock();
  const titleId = useId();
  const canOpenReceipts = useCan(PayerReceiptPermissions.manage);
  return (
    <section aria-labelledby={titleId} className="flex flex-col gap-2">
      <h2 id={titleId} className="font-medium">
        {t('bill.payments')}
      </h2>
      {bill.payments.length === 0 ? (
        <p className="text-sm text-muted-foreground">{t('bill.noPayments')}</p>
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('bill.paymentColumns.receivedAt')}</TableHeader>
              <TableHeader>{t('bill.paymentColumns.method')}</TableHeader>
              <TableHeader>{t('bill.paymentColumns.reference')}</TableHeader>
              <TableHeader>{t('bill.paymentColumns.receivedBy')}</TableHeader>
              <TableHeader className="text-right">{t('bill.paymentColumns.amount')}</TableHeader>
              <TableHeader className="print:hidden">
                <span className="sr-only">{t('bill.paymentColumns.receipt')}</span>
              </TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {bill.payments.map((payment) => (
              <TableRow key={payment.id}>
                <TableCell>{formatDateTime(payment.receivedAt, clock)}</TableCell>
                <TableCell>
                  {t(`method.${payment.method}`)}
                  {payment.reversedAt === undefined ? null : (
                    <>
                      {' '}
                      <Badge tone="danger">{t('bill.reversed')}</Badge>
                    </>
                  )}
                </TableCell>
                <TableCell className="font-mono">
                  {canOpenReceipts && payment.payerReceiptId !== undefined ? (
                    <Link
                      to="/payer-receipts/$payerReceiptId"
                      params={{ payerReceiptId: payment.payerReceiptId }}
                      className="text-primary underline-offset-4 hover:underline print:text-foreground"
                    >
                      {payment.reference}
                    </Link>
                  ) : (
                    (payment.reference ?? payment.advance ?? '—')
                  )}
                </TableCell>
                <TableCell>{payment.receivedBy ?? '—'}</TableCell>
                <TableCell className="text-right tabular-nums">{formatRupees(payment.amountPaise)}</TableCell>
                <TableCell className="print:hidden">
                  {payment.reversedAt === undefined ? (
                    <Link
                      to="/bills/$billId/payments/$paymentId"
                      params={{ billId: bill.id, paymentId: payment.id }}
                      className="text-primary underline-offset-4 hover:underline"
                      aria-label={t('bill.receiptFor', {
                        amount: formatRupees(payment.amountPaise),
                        time: formatDateTime(payment.receivedAt, clock),
                      })}
                    >
                      {t('bill.paymentColumns.receipt')}
                    </Link>
                  ) : null}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </section>
  );
}

interface TakePaymentProps {
  bill: Bill;
  onReceived: (message: string) => void;
}

/** The payment form, once the patient's advances with something left are known. */
function TakePayment({ bill, onReceived }: TakePaymentProps) {
  const { t } = useTranslation('common');
  const advances = useListPatientAdvances({ patientId: bill.patient.id });
  if (advances.isPending) return <p className="text-muted-foreground">{t('status.loading')}</p>;
  // Without its advances the desk still takes money.
  const spendable = advances.isError ? [] : advances.data.items.filter((advance) => advance.leftPaise > 0);
  // Keyed by what is due, so each payment starts a fresh form with its own idempotency key.
  return <PaymentForm key={bill.duePaise} bill={bill} advances={spendable} onReceived={onReceived} />;
}

interface PaymentFormProps extends TakePaymentProps {
  advances: readonly Advance[];
}

/**
 * Takes cash, records a UPI, card or bank payment with its reference, or pays from one of the patient's advances,
 * up to what is due. One idempotency key covers the form, so a retry after a lost response never
 * records the payment twice.
 */
function PaymentForm({ bill, advances, onReceived }: PaymentFormProps) {
  const { t } = useTranslation(['billing', 'pricing', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [idempotencyKey] = useState(newIdempotencyKey);
  const form = useForm<PaymentValues, unknown, NewPayment>({
    resolver: zodResolver(paymentSchema(bill.duePaise, advances)),
    defaultValues: paymentDefaults(advances),
    mode: 'onTouched',
  });
  const method = useWatch({ control: form.control, name: 'method' });
  const errors = form.formState.errors;
  const message = (key: string | undefined) =>
    key === undefined
      ? undefined
      : isPaymentValidationKey(key)
        ? t(`payment.validation.${key}`)
        : t('common:errors.fallback');

  const take = useCreatePayment({
    mutation: {
      onSuccess: (paid, { data }) => {
        queryClient.setQueryData(getGetBillQueryKey(paid.id), paid);
        void queryClient.invalidateQueries({ queryKey: getListVisitBillsQueryKey({ visitId: paid.visit.id }) });
        void queryClient.invalidateQueries({
          queryKey: getListPatientAdvancesQueryKey({ patientId: paid.patient.id }),
        });
        void queryClient.invalidateQueries({ queryKey: getListDuesQueryKey() });
        onReceived(t(`payment.received.${data.method}`, { amount: formatRupees(data.amountPaise) }));
      },
      onError: (problem) => {
        if (!(problem instanceof ApiProblem)) return;
        problem.errors
          .map((error) => serverFieldError(error.field, error.code))
          .forEach((error) => {
            if (error !== null) form.setError(error.field, { message: error.message }, { shouldFocus: true });
          });
      },
    },
  });
  // A problem the form shows at its fields isn't repeated above them.
  const placed =
    take.error instanceof ApiProblem && take.error.errors.some((error) => serverFieldError(error.field, error.code));

  const submit = form.handleSubmit((payment) => {
    take.mutate({ billId: bill.id, data: payment, headers: { 'Idempotency-Key': idempotencyKey } });
  });

  return (
    <Card aria-labelledby={`${id}-title`} className="print:hidden">
      <CardHeader>
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('payment.title')}
        </h2>
      </CardHeader>
      <CardContent>
        <form noValidate className="flex flex-col gap-4" onSubmit={(event) => void submit(event)}>
          {take.error === null || placed ? null : <ProblemAlert problem={take.error} />}
          <Controller
            control={form.control}
            name="method"
            render={({ field }) => (
              <ChoiceGroup<DeskPaymentMethod>
                name={`${id}-method`}
                legend={t('payment.method')}
                choices={[
                  { value: 'cash', label: t('method.cash') },
                  { value: 'upi', label: t('method.upi') },
                  { value: 'card', label: t('method.card') },
                  { value: 'bank-transfer', label: t('method.bank-transfer') },
                  ...(advances.length === 0 ? [] : [{ value: 'advance' as const, label: t('method.advance') }]),
                ]}
                value={field.value}
                onChange={field.onChange}
                inputRef={field.ref}
              />
            )}
          />
          {method === 'advance' ? (
            <Controller
              control={form.control}
              name="advanceId"
              render={({ field }) => (
                <ChoiceGroup<string>
                  name={`${id}-advance`}
                  legend={t('payment.advance')}
                  choices={advances.map((advance) => ({
                    value: advance.id,
                    label: t('payment.advanceChoice', {
                      number: advance.number,
                      left: formatRupees(advance.leftPaise),
                    }),
                  }))}
                  value={field.value}
                  onChange={field.onChange}
                  inputRef={field.ref}
                  error={message(errors.advanceId?.message)}
                  required
                />
              )}
            />
          ) : null}
          <div className="flex flex-wrap items-start gap-6">
            <Field
              id={`${id}-amount`}
              label={t('payment.amount')}
              hint={t('payment.amountHint', { due: formatRupees(bill.duePaise) })}
              error={message(errors.amount?.message)}
              required
            >
              {(control) => (
                <Input {...control} {...form.register('amount')} inputMode="decimal" className="max-w-40" />
              )}
            </Field>
            {takesReference(method) ? (
              <Field
                id={`${id}-reference`}
                label={t(`payment.references.${method}.label`)}
                hint={t(`payment.references.${method}.hint`)}
                error={message(errors.reference?.message)}
                required
              >
                {(control) => (
                  <Input
                    {...control}
                    {...form.register('reference')}
                    autoComplete="off"
                    className="max-w-60 font-mono"
                  />
                )}
              </Field>
            ) : null}
          </div>
          <Button type="submit" className="w-fit" disabled={take.isPending}>
            {take.isPending ? t('payment.submitting') : t('payment.submit')}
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
