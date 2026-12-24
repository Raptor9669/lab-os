import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  getGetBillQueryKey,
  getListDuesQueryKey,
  getListVisitBillsQueryKey,
  type NewSharedPaymentMethod,
  useCreateSharedPayment,
  useGetBill,
  useListDues,
} from '@labos/api-client/billing';
import { formatRupees } from '@labos/i18n';
import {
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
import { Link, useNavigate, useRouterState } from '@tanstack/react-router';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { typedRupees } from '../bills/payment-form';
import { BILLS_FEATURE, BillPermissions } from '../bills/permissions';
import {
  MAX_SHARED,
  readSharedPayment,
  type SharedLine,
  type SharedPaymentProblems,
  type SharedPaymentValues,
  sharedTotal,
} from './shared-payment-form';
import { MAX_PAYER } from './receipt-form';

/** One UPI or card payment for several bills, such as a couple's (ADR-139), opened from one of them. */
export function SharedPaymentPage() {
  const { t } = useTranslation('billing');
  useDocumentTitle(t('sharedPayment.title'));
  const from = useRouterState({ select: (state) => state.location.state.sharedPaymentFor });
  return (
    <ScreenAccess feature={BILLS_FEATURE} permission={BillPermissions.takePayment}>
      <Card className="max-w-4xl">
        <CardHeader className="flex flex-col gap-2">
          <h1 className="text-xl font-semibold">{t('sharedPayment.title')}</h1>
          <p className="max-w-prose text-muted-foreground">{t('sharedPayment.intro')}</p>
        </CardHeader>
        <CardContent>
          {from === undefined ? (
            <p>
              <Link to="/dues" className="text-primary underline-offset-4 hover:underline">
                {t('sharedPayment.start')}
              </Link>
            </p>
          ) : (
            <FromBill billId={from} />
          )}
        </CardContent>
      </Card>
    </ScreenAccess>
  );
}

function FromBill({ billId }: { billId: string }) {
  const { t } = useTranslation('common');
  const bill = useGetBill(billId);
  if (bill.isError) return <ProblemAlert problem={bill.error} onRetry={() => void bill.refetch()} />;
  if (bill.isPending) return <p className="text-muted-foreground">{t('status.loading')}</p>;
  const { id, number, patient, duePaise } = bill.data;
  return (
    <SharedPaymentForm
      key={id}
      payerName={patient.fullName}
      first={{ billId: id, number, patientName: patient.fullName, duePaise, amount: typedRupees(duePaise) }}
    />
  );
}

/** One idempotency key covers the form, so a retry after a lost response never records the money twice. */
function SharedPaymentForm({ payerName, first }: { payerName: string; first: SharedLine }) {
  const { t } = useTranslation('billing');
  const id = useId();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [idempotencyKey] = useState(newIdempotencyKey);
  const [values, setValues] = useState<SharedPaymentValues>({
    payerName,
    method: 'upi',
    reference: '',
    lines: [first],
  });
  const [problems, setProblems] = useState<SharedPaymentProblems>({ bills: {} });
  const form = useRef<HTMLFormElement>(null);
  useEffect(() => {
    form.current?.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus();
  }, [problems]);
  const change = (changed: Partial<SharedPaymentValues>) => {
    setValues((current) => ({ ...current, ...changed }));
  };
  const create = useCreateSharedPayment({
    mutation: {
      onSuccess: (receipt) => {
        receipt.lines.forEach((line) => {
          void queryClient.invalidateQueries({ queryKey: getGetBillQueryKey(line.billId) });
        });
        void queryClient.invalidateQueries({ queryKey: getListVisitBillsQueryKey() });
        void queryClient.invalidateQueries({ queryKey: getListDuesQueryKey() });
        void navigate({ to: '/bills/$billId', params: { billId: first.billId } });
      },
      onError: (error) => {
        if (
          error instanceof ApiProblem &&
          error.errors.some(({ field, code }) => field === 'reference' && code === 'Used')
        ) {
          setProblems({ bills: {}, reference: 'referenceUsed' });
        }
      },
    },
  });
  return (
    <form
      ref={form}
      noValidate
      aria-label={t('sharedPayment.title')}
      className="flex flex-col gap-6"
      onSubmit={(event) => {
        event.preventDefault();
        const read = readSharedPayment(values);
        if ('problems' in read) {
          setProblems(read.problems);
          return;
        }
        setProblems({ bills: {} });
        create.mutate({ data: read.payment, headers: { 'Idempotency-Key': idempotencyKey } });
      }}
    >
      {create.error === null || problems.reference === 'referenceUsed' ? null : <ProblemAlert problem={create.error} />}
      <Table>
        <TableHead>
          <tr>
            <TableHeader>{t('dues.columns.bill')}</TableHeader>
            <TableHeader>{t('dues.columns.patient')}</TableHeader>
            <TableHeader className="text-right">{t('dues.columns.due')}</TableHeader>
            <TableHeader>{t('payment.amount')}</TableHeader>
            <TableHeader>
              <span className="sr-only">{t('prefixes.columns.actions')}</span>
            </TableHeader>
          </tr>
        </TableHead>
        <TableBody>
          {values.lines.map((line) => {
            const problem = problems.bills[line.billId];
            const errorId = `${id}-${line.billId}-error`;
            return (
              <TableRow key={line.billId}>
                <TableCell className="font-mono">{line.number}</TableCell>
                <TableCell>{line.patientName}</TableCell>
                <TableCell className="text-right tabular-nums">{formatRupees(line.duePaise)}</TableCell>
                <TableCell>
                  <Input
                    {...(problem === undefined ? {} : { 'aria-describedby': errorId, 'aria-invalid': true })}
                    aria-label={t('payerReceipts.new.amountFor', { number: line.number })}
                    inputMode="decimal"
                    className="w-28"
                    value={line.amount}
                    onChange={(event) => {
                      const amount = event.target.value;
                      change({
                        lines: values.lines.map((each) => (each.billId === line.billId ? { ...each, amount } : each)),
                      });
                    }}
                  />
                  {problem === undefined ? null : (
                    <p id={errorId} className="text-sm font-medium text-danger">
                      {t(`payment.validation.${problem}`)}
                    </p>
                  )}
                </TableCell>
                <TableCell className="text-right">
                  {line.billId === first.billId ? null : (
                    <Button
                      type="button"
                      size="sm"
                      variant="ghost"
                      aria-label={t('sharedPayment.removeFor', { number: line.number })}
                      onClick={() => {
                        change({ lines: values.lines.filter((each) => each.billId !== line.billId) });
                      }}
                    >
                      {t('sharedPayment.remove')}
                    </Button>
                  )}
                </TableCell>
              </TableRow>
            );
          })}
        </TableBody>
      </Table>
      {values.lines.length < MAX_SHARED ? (
        <AddBill
          chosen={values.lines.map((line) => line.billId)}
          onAdd={(line) => {
            change({ lines: [...values.lines, line] });
          }}
        />
      ) : null}
      {problems.lines === undefined ? null : (
        <p role="alert" className="text-sm font-medium text-danger">
          {t(`sharedPayment.problems.${problems.lines}`)}
        </p>
      )}
      <p className="font-medium" aria-live="polite">
        {t('sharedPayment.total', { amount: formatRupees(sharedTotal(values.lines)) })}
      </p>
      <ChoiceGroup<NewSharedPaymentMethod>
        name={`${id}-method`}
        legend={t('payment.method')}
        choices={[
          { value: 'upi', label: t('method.upi') },
          { value: 'card', label: t('method.card') },
        ]}
        value={values.method}
        onChange={(method) => {
          change({ method });
          setProblems({ ...problems, reference: undefined });
        }}
      />
      <div className="flex flex-wrap items-start gap-6">
        <Field
          id={`${id}-reference`}
          label={t(`payment.references.${values.method}.label`)}
          hint={t(`payment.references.${values.method}.hint`)}
          error={problems.reference === undefined ? undefined : t(`payment.validation.${problems.reference}`)}
          required
        >
          {(control) => (
            <Input
              {...control}
              value={values.reference}
              autoComplete="off"
              className="max-w-60 font-mono"
              onChange={(event) => {
                change({ reference: event.target.value });
              }}
            />
          )}
        </Field>
        <Field
          id={`${id}-payer`}
          label={t('payerReceipts.new.payerName')}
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
      </div>
      <Button type="submit" className="w-fit" disabled={create.isPending}>
        {create.isPending ? t('payment.submitting') : t('payment.submit')}
      </Button>
    </form>
  );
}

/** Finds another bill due by its number, as printed on it, and adds it with the whole of what is due. */
function AddBill({ chosen, onAdd }: { chosen: readonly string[]; onAdd: (line: SharedLine) => void }) {
  const { t } = useTranslation('billing');
  const id = useId();
  const [typed, setTyped] = useState('');
  const [missing, setMissing] = useState(false);
  const number = typed.trim().toUpperCase();
  const dues = useListDues({ number }, { query: { enabled: false } });
  const add = async () => {
    if (number === '') return;
    const { data } = await dues.refetch();
    const due = data?.items[0];
    setMissing(data !== undefined && (due === undefined || chosen.includes(due.billId)));
    if (due === undefined || chosen.includes(due.billId)) return;
    onAdd({
      billId: due.billId,
      number: due.number,
      patientName: due.patient.fullName,
      duePaise: due.duePaise,
      amount: typedRupees(due.duePaise),
    });
    setTyped('');
  };
  return (
    <div className="flex flex-col gap-2">
      {dues.error === null ? null : <ProblemAlert problem={dues.error} />}
      <div className="flex flex-wrap items-end gap-3">
        <Field
          id={`${id}-number`}
          label={t('sharedPayment.addBill')}
          error={missing ? t('sharedPayment.noSuchBill') : undefined}
        >
          {(control) => (
            <Input
              {...control}
              value={typed}
              autoComplete="off"
              className="max-w-60 font-mono"
              onChange={(event) => {
                setTyped(event.target.value);
                setMissing(false);
              }}
              onKeyDown={(event) => {
                if (event.key !== 'Enter') return;
                event.preventDefault();
                void add();
              }}
            />
          )}
        </Field>
        <Button type="button" variant="secondary" disabled={dues.isFetching} onClick={() => void add()}>
          {t('sharedPayment.add')}
        </Button>
      </div>
    </div>
  );
}
