import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  getGetBillQueryKey,
  getGetPayerReceiptQueryKey,
  getListDuesQueryKey,
  getListPayerDuesQueryKey,
  getListPayerReceiptsQueryKey,
  type PayerReceiptMethod,
  useCreatePayerReceipt,
  useGetBill,
  useListDues,
  useListPayerDues,
} from '@labos/api-client/billing';
import { formatDate, formatDateTime, formatRupees, todayInIst } from '@labos/i18n';
import {
  Button,
  Card,
  CardContent,
  CardHeader,
  ChoiceGroup,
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
import { useNavigate, useRouterState } from '@tanstack/react-router';
import { type ReactNode, useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { typedRupees } from '../bills/payment-form';
import { BILLS_FEATURE } from '../bills/permissions';
import { dateLabel } from './receipt-page';
import { PayerReceiptPermissions } from './permissions';
import {
  MAX_BANK,
  MAX_PAYER,
  type PayableBill,
  problemsFrom,
  type ReceiptProblems,
  type ReceiptValues,
  readReceipt,
  totalsOf,
} from './receipt-form';

/** Records a payer's transfer or cheque: for the bill it was opened from, or for the bills of a rate card (ADR-136). */
export function NewPayerReceiptPage() {
  const { t } = useTranslation('billing');
  useDocumentTitle(t('payerReceipts.new.title'));
  const start = useRouterState({ select: (state) => state.location.state.payerReceiptFor });
  return (
    <ScreenAccess feature={BILLS_FEATURE} permission={PayerReceiptPermissions.manage}>
      <Card className="max-w-5xl">
        <CardHeader className="flex flex-col gap-2">
          <h1 className="text-xl font-semibold">{t('payerReceipts.new.title')}</h1>
          <p className="max-w-prose text-muted-foreground">{t('payerReceipts.new.intro')}</p>
        </CardHeader>
        <CardContent className="flex flex-col gap-6">
          {start !== undefined && 'billId' in start ? (
            <ForBill billId={start.billId} />
          ) : (
            <ForPayer initial={start?.rateCard ?? ''} />
          )}
        </CardContent>
      </Card>
    </ScreenAccess>
  );
}

/** The one bill the form was opened from, such as a patient's own cheque for it. */
function ForBill({ billId }: { billId: string }) {
  const bill = useGetBill(billId);
  if (bill.isError) return <ProblemAlert problem={bill.error} onRetry={() => void bill.refetch()} />;
  if (bill.isPending) return <Loading />;
  const { id, number, patient, issuedAt, duePaise, rateCard } = bill.data;
  return (
    <ReceiptForm
      key={id}
      payerName={rateCard?.name ?? patient.fullName}
      bills={[{ id, number, patientName: patient.fullName, issuedAt, duePaise }]}
      chosen={[id]}
    />
  );
}

/** The bills due from the payer of a rate card the user chooses. */
function ForPayer({ initial }: { initial: string }) {
  const { t } = useTranslation('billing');
  const id = useId();
  const [payer, setPayer] = useState(initial);
  const payers = useListPayerDues();
  const dues = useListDues({ rateCard: payer }, { query: { enabled: payer !== '' } });
  if (payers.isError) return <ProblemAlert problem={payers.error} onRetry={() => void payers.refetch()} />;
  if (payers.isPending) return <Loading />;
  if (payers.data.items.length === 0) return <p className="text-muted-foreground">{t('payerReceipts.payers.none')}</p>;
  return (
    <>
      <Field id={`${id}-payer`} label={t('payerReceipts.new.payer')} className="max-w-md" required>
        {(control) => (
          <Select
            {...control}
            value={payer}
            onChange={(event) => {
              setPayer(event.target.value);
            }}
          >
            <option value="">{t('payerReceipts.new.choosePayer')}</option>
            {payers.data.items.map((each) => (
              <option key={each.rateCard} value={each.rateCard}>
                {t('payerReceipts.new.payerDue', {
                  name: each.rateCard,
                  count: each.count,
                  amount: formatRupees(each.duePaise),
                })}
              </option>
            ))}
          </Select>
        )}
      </Field>
      {payer === '' ? null : dues.isError ? (
        <ProblemAlert problem={dues.error} onRetry={() => void dues.refetch()} />
      ) : dues.isPending ? (
        <Loading />
      ) : (
        <>
          {dues.data.items.length < dues.data.count ? (
            <p className="text-sm text-muted-foreground">
              {t('dues.oldest', { shown: dues.data.items.length, count: dues.data.count })}
            </p>
          ) : null}
          <ReceiptForm
            key={payer}
            payerName={payer}
            bills={dues.data.items.map((due) => ({
              id: due.billId,
              number: due.number,
              patientName: due.patient.fullName,
              issuedAt: due.issuedAt,
              duePaise: due.duePaise,
            }))}
            chosen={[]}
          />
        </>
      )}
    </>
  );
}

function Loading() {
  const { t } = useTranslation('common');
  return (
    <p aria-busy className="text-muted-foreground">
      {t('status.loading')}
    </p>
  );
}

interface ReceiptFormProps {
  payerName: string;
  bills: readonly PayableBill[];
  /** The bills chosen at first. */
  chosen: readonly string[];
}

/** One idempotency key covers the form, so a retry after a lost response never records the money twice. */
function ReceiptForm({ payerName, bills, chosen }: ReceiptFormProps) {
  const { t } = useTranslation('billing');
  const id = useId();
  const clock = useLabClock();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [idempotencyKey] = useState(newIdempotencyKey);
  const [values, setValues] = useState<ReceiptValues>(() => ({
    payerName,
    method: 'bank-transfer',
    reference: '',
    bankName: '',
    datedOn: formatDate(todayInIst()),
    lines: Object.fromEntries(bills.filter((bill) => chosen.includes(bill.id)).map((bill) => [bill.id, wholeOf(bill)])),
  }));
  const [problems, setProblems] = useState<ReceiptProblems>({ bills: {} });
  const [placed, setPlaced] = useState(false);
  const form = useRef<HTMLFormElement>(null);
  // A mistake may be at any of many bills, so the first one shown takes the focus.
  useEffect(() => {
    form.current?.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus();
  }, [problems]);
  const change = (changed: Partial<ReceiptValues>) => {
    setValues((current) => ({ ...current, ...changed }));
  };
  const create = useCreatePayerReceipt({
    mutation: {
      onSuccess: (receipt) => {
        queryClient.setQueryData(getGetPayerReceiptQueryKey(receipt.id), receipt);
        receipt.lines.forEach((line) => {
          void queryClient.invalidateQueries({ queryKey: getGetBillQueryKey(line.billId) });
        });
        void queryClient.invalidateQueries({ queryKey: getListDuesQueryKey() });
        void queryClient.invalidateQueries({ queryKey: getListPayerDuesQueryKey() });
        void queryClient.invalidateQueries({ queryKey: getListPayerReceiptsQueryKey() });
        void navigate({
          to: '/payer-receipts/$payerReceiptId',
          params: { payerReceiptId: receipt.id },
          state: { payerReceiptMade: true },
        });
      },
      onError: (error, { data }) => {
        const found = error instanceof ApiProblem ? problemsFrom(error.errors, data) : undefined;
        setPlaced(found !== undefined);
        if (found !== undefined) setProblems(found);
      },
    },
  });
  const totals = totalsOf(values.lines);
  const cheque = values.method === 'cheque';
  const taxOnly = values.method === 'tax-deducted';
  const setLine = (bill: PayableBill, line: { amount: string; tax: string } | undefined) => {
    const others = Object.entries(values.lines).filter(([billId]) => billId !== bill.id);
    change({ lines: Object.fromEntries(line === undefined ? others : [...others, [bill.id, line]]) });
  };

  return (
    <form
      ref={form}
      noValidate
      aria-label={t('payerReceipts.new.title')}
      className="flex flex-col gap-6"
      onSubmit={(event) => {
        event.preventDefault();
        const read = readReceipt(values, bills);
        if ('problems' in read) {
          setProblems(read.problems);
          return;
        }
        setProblems({ bills: {} });
        create.mutate({ data: read.receipt, headers: { 'Idempotency-Key': idempotencyKey } });
      }}
    >
      {create.error === null || placed ? null : <ProblemAlert problem={create.error} />}
      <section aria-labelledby={`${id}-bills`} className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h2 id={`${id}-bills`} className="font-medium">
            {t('payerReceipts.new.bills')}
          </h2>
          {bills.length > 1 ? (
            <Button
              variant="secondary"
              size="sm"
              onClick={() => {
                change({
                  lines: Object.fromEntries(bills.map((bill) => [bill.id, values.lines[bill.id] ?? wholeOf(bill)])),
                });
              }}
            >
              {t('payerReceipts.new.chooseAll')}
            </Button>
          ) : null}
        </div>
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('dues.columns.bill')}</TableHeader>
              <TableHeader>{t('dues.columns.patient')}</TableHeader>
              <TableHeader>{t('dues.columns.issuedAt')}</TableHeader>
              <TableHeader className="text-right">{t('dues.columns.due')}</TableHeader>
              <TableHeader>{t('payerReceipts.new.amount')}</TableHeader>
              <TableHeader>{t('payerReceipts.new.tax')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {bills.map((bill) => {
              const line = values.lines[bill.id];
              const problem = problems.bills[bill.id];
              const errorId = `${id}-${bill.id}-error`;
              const described =
                problem === undefined ? {} : { 'aria-describedby': errorId, 'aria-invalid': true as const };
              return (
                <TableRow key={bill.id}>
                  <TableCell>
                    <label className="flex items-center gap-2 font-mono">
                      <input
                        type="checkbox"
                        className="size-5 shrink-0 accent-primary"
                        checked={line !== undefined}
                        onChange={(event) => {
                          setLine(bill, event.target.checked ? wholeOf(bill) : undefined);
                        }}
                      />
                      {bill.number}
                    </label>
                    {problem === undefined ? null : (
                      <p id={errorId} className="text-sm font-medium text-danger">
                        {t(`payerReceipts.lineProblems.${problem}`)}
                      </p>
                    )}
                  </TableCell>
                  <TableCell>{bill.patientName}</TableCell>
                  <TableCell>{formatDateTime(bill.issuedAt, clock)}</TableCell>
                  <TableCell className="text-right tabular-nums">{formatRupees(bill.duePaise)}</TableCell>
                  <TableCell>
                    {line === undefined || taxOnly ? null : (
                      <Input
                        {...described}
                        aria-label={t('payerReceipts.new.amountFor', { number: bill.number })}
                        inputMode="decimal"
                        className="w-28"
                        value={line.amount}
                        onChange={(event) => {
                          setLine(bill, { ...line, amount: event.target.value });
                        }}
                      />
                    )}
                  </TableCell>
                  <TableCell>
                    {line === undefined ? null : (
                      <Input
                        {...described}
                        aria-label={t('payerReceipts.new.taxFor', { number: bill.number })}
                        inputMode="decimal"
                        className="w-28"
                        value={line.tax}
                        onChange={(event) => {
                          setLine(bill, { ...line, tax: event.target.value });
                        }}
                      />
                    )}
                  </TableCell>
                </TableRow>
              );
            })}
          </TableBody>
        </Table>
        <p className="text-sm text-muted-foreground">{t('payerReceipts.new.taxHint')}</p>
        <p className="font-medium" aria-live="polite">
          {t('payerReceipts.new.totals', {
            count: totals.bills,
            money: formatRupees(taxOnly ? 0 : totals.moneyPaise),
            tax: formatRupees(totals.taxPaise),
          })}
        </p>
        <Problem>{problems.lines === undefined ? undefined : t(`payerReceipts.problems.${problems.lines}`)}</Problem>
      </section>
      <ChoiceGroup<PayerReceiptMethod>
        name={`${id}-method`}
        legend={t('payment.method')}
        choices={[
          { value: 'bank-transfer', label: t('method.bank-transfer') },
          { value: 'cheque', label: t('method.cheque') },
          { value: 'upi', label: t('method.upi') },
          { value: 'card', label: t('method.card') },
          { value: 'tax-deducted', label: t('payerReceipts.new.taxAlone') },
        ]}
        value={values.method}
        onChange={(method) => {
          change({ method });
          setProblems({ ...problems, reference: undefined, bankName: undefined });
        }}
      />
      <div className="flex flex-wrap items-start gap-6">
        <Field
          id={`${id}-name`}
          label={t('payerReceipts.new.payerName')}
          hint={taxOnly ? undefined : t('payerReceipts.new.payerNameHint')}
          error={problems.payerName === undefined ? undefined : t(`payerReceipts.problems.${problems.payerName}`)}
          className="w-80"
          required
        >
          {(control) => (
            <Input
              {...control}
              value={values.payerName}
              maxLength={MAX_PAYER}
              autoComplete="off"
              onChange={(event) => {
                change({ payerName: event.target.value });
              }}
            />
          )}
        </Field>
        {taxOnly ? null : (
          <Field
            id={`${id}-reference`}
            label={
              cheque ? t('payerReceipts.new.chequeNumber') : t(`payment.references.${referenceOf(values.method)}.label`)
            }
            hint={
              cheque
                ? t('payerReceipts.new.chequeNumberHint')
                : t(`payment.references.${referenceOf(values.method)}.hint`)
            }
            error={problems.reference === undefined ? undefined : t(`payerReceipts.problems.${problems.reference}`)}
            className="max-w-60"
            required
          >
            {(control) => (
              <Input
                {...control}
                value={values.reference}
                inputMode={cheque ? 'numeric' : 'text'}
                autoComplete="off"
                className="font-mono"
                onChange={(event) => {
                  change({ reference: event.target.value });
                }}
              />
            )}
          </Field>
        )}
        {cheque ? (
          <Field
            id={`${id}-bank`}
            label={t('payerReceipts.new.bank')}
            hint={t('payerReceipts.new.bankHint')}
            error={problems.bankName === undefined ? undefined : t(`payerReceipts.problems.${problems.bankName}`)}
            className="w-60"
            required
          >
            {(control) => (
              <Input
                {...control}
                value={values.bankName}
                maxLength={MAX_BANK}
                autoComplete="off"
                onChange={(event) => {
                  change({ bankName: event.target.value });
                }}
              />
            )}
          </Field>
        ) : null}
        <Field
          id={`${id}-date`}
          label={t(dateLabel(values.method))}
          hint={t('payerReceipts.new.dateHint')}
          error={problems.datedOn === undefined ? undefined : t(`payerReceipts.problems.${problems.datedOn}`)}
          required
        >
          {(control) => (
            <Input
              {...control}
              value={values.datedOn}
              inputMode="numeric"
              autoComplete="off"
              className="max-w-40"
              onChange={(event) => {
                change({ datedOn: event.target.value });
              }}
            />
          )}
        </Field>
      </div>
      {cheque ? <p className="text-sm text-muted-foreground">{t('payerReceipts.new.chequeNote')}</p> : null}
      <Button type="submit" className="w-fit" disabled={create.isPending}>
        {create.isPending ? t('payment.submitting') : t('payerReceipts.new.submit')}
      </Button>
    </form>
  );
}

/** Whose hint and label a reference of [method] has; a cheque and tax alone have none here. */
function referenceOf(method: PayerReceiptMethod): 'upi' | 'card' | 'bank-transfer' {
  return method === 'upi' || method === 'card' ? method : 'bank-transfer';
}

/** The whole of what is due on [bill], with no tax taken from it. */
function wholeOf(bill: PayableBill): { amount: string; tax: string } {
  return { amount: typedRupees(bill.duePaise), tax: '' };
}

function Problem({ children }: { children: ReactNode }) {
  return children === undefined ? null : (
    <p role="alert" className="text-sm font-medium text-danger">
      {children}
    </p>
  );
}
