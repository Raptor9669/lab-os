import { zodResolver } from '@hookform/resolvers/zod';
import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  getGetAdvanceQueryKey,
  getGetBillQueryKey,
  getListDuesQueryKey,
  getListPatientAdvancesQueryKey,
  getListRefundsQueryKey,
  type MoneyMethod,
  type NewRefund,
  type Refund,
  type RefundStatus,
  useCreateRefund,
  useWithdrawRefund,
} from '@labos/api-client/billing';
import { useOutcome } from '@labos/api-client/outcomes';
import { formatDateTime, formatRupees } from '@labos/i18n';
import {
  Alert,
  Badge,
  Button,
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
import { Link } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { RefundPermissions } from './permissions';
import {
  isRefundValidationKey,
  MAX_REFUND_TEXT,
  type RefundAction,
  givesMoney,
  refundSchema,
  type RefundSubject,
  type RefundValues,
  serverRefundError,
  takesAmount,
} from './refund-form';

interface RefundPanelProps {
  subject: RefundSubject;
  /** The bill's or the advance's number. */
  number: string;
  /** Its refunds, newest first. */
  refunds: readonly Refund[];
  actions: readonly RefundAction[];
  /** The tests a cancellation calls off, by name. */
  tests?: readonly string[];
}

const STATUS_TONE: Record<RefundStatus, 'warning' | 'success' | 'danger' | 'neutral'> = {
  pending: 'warning',
  issued: 'success',
  refused: 'danger',
  withdrawn: 'neutral',
};

/**
 * A bill's or an advance's refunds, and the ways to ask for one (ADR-055, ADR-139). While one waits,
 * no other is asked for; it may be withdrawn.
 */
export function RefundPanel({ subject, number, refunds, actions, tests = [] }: RefundPanelProps) {
  const { t } = useTranslation(['billing', 'common']);
  const titleId = useId();
  const clock = useLabClock();
  const canRequest = useCan(RefundPermissions.request);
  const invalidate = useRefundInvalidation(subject);
  const [asking, setAsking] = useState<RefundAction>();
  const [message, setMessage] = useOutcome();
  const waiting = refunds.find((refund) => refund.status === 'pending');
  const withdraw = useWithdrawRefund({
    mutation: {
      onSuccess: () => {
        setMessage(t('refunds.withdrawn'));
        invalidate();
      },
      onError: (error) => {
        if (error instanceof ApiProblem && error.status === 412) invalidate();
      },
    },
  });
  const offered = canRequest && waiting === undefined ? actions : [];
  // What the desk is told once it has asked: issued at once, or sent for approval.
  const asked = (refund: Refund): string => {
    if (refund.status === 'pending') return t('refunds.sent');
    const amount = formatRupees(refund.amountPaise);
    switch (refund.kind) {
      case 'reversal':
        return t('refunds.reversed', { amount });
      case 'rebill':
        return refund.movedTo === undefined
          ? t('refunds.toBillAgain')
          : t('refunds.toBillAgainWith', { advance: refund.movedTo.number });
      case 'cancellation':
        return refund.number === undefined
          ? t('refunds.cancelled')
          : t('refunds.cancelledWith', { number: refund.number, amount });
      case 'credit':
        return t('refunds.credited', { number: refund.number, amount });
      case 'refund':
        return t('refunds.issued', { number: refund.number, amount });
    }
  };

  if (refunds.length === 0 && offered.length === 0 && message === undefined) return null;
  return (
    <section aria-labelledby={titleId} className="flex flex-col gap-3 print:hidden">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 id={titleId} className="font-medium">
          {t('refunds.title')}
        </h2>
        {asking === undefined ? (
          <div className="flex flex-wrap gap-2">
            {offered.map((action) => (
              <Button
                key={keyOf(action)}
                variant="secondary"
                size="sm"
                onClick={() => {
                  setMessage(undefined);
                  setAsking(action);
                }}
              >
                {action.kind === 'reversal'
                  ? t('refunds.ask.reversal', {
                      amount: formatRupees(action.payment.amountPaise),
                      method: t(`method.${action.payment.method}`),
                    })
                  : t(`refunds.ask.${action.kind}`)}
              </Button>
            ))}
          </div>
        ) : null}
      </div>
      {message === undefined ? null : <Alert tone="success">{message}</Alert>}
      {withdraw.error === null ? null : <ProblemAlert problem={withdraw.error} />}
      {asking === undefined ? null : (
        <RefundForm
          subject={subject}
          number={number}
          action={asking}
          tests={tests}
          onCancel={() => {
            setAsking(undefined);
          }}
          onAsked={(refund) => {
            setAsking(undefined);
            setMessage(asked(refund));
            invalidate();
          }}
        />
      )}
      {refunds.length === 0 ? null : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('refunds.columns.asked')}</TableHeader>
              <TableHeader>{t('refunds.columns.what')}</TableHeader>
              <TableHeader>{t('refunds.columns.reason')}</TableHeader>
              <TableHeader>{t('refunds.columns.status')}</TableHeader>
              <TableHeader className="text-right">{t('refunds.columns.amount')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {refunds.map((refund) => (
              <TableRow key={refund.id}>
                <TableCell>
                  <span className="flex flex-col">
                    <span>{formatDateTime(refund.requestedAt, clock)}</span>{' '}
                    <span className="text-sm text-muted-foreground">{refund.requestedBy}</span>
                  </span>
                </TableCell>
                <TableCell>
                  {t(`refunds.kinds.${refund.kind}`)}
                  {refund.number === undefined ? null : (
                    <>
                      {' '}
                      <Link
                        to="/refunds/$refundId"
                        params={{ refundId: refund.id }}
                        className="font-mono text-sm text-primary underline-offset-4 hover:underline"
                      >
                        {refund.number}
                      </Link>
                    </>
                  )}
                </TableCell>
                <TableCell>
                  {refund.reason}
                  {refund.note === undefined ? null : (
                    <>
                      {' '}
                      <span className="block text-sm text-muted-foreground">
                        {t('refunds.refusedBecause', { note: refund.note })}
                      </span>
                    </>
                  )}
                </TableCell>
                <TableCell>
                  <span className="flex flex-wrap items-center gap-2">
                    <Badge tone={STATUS_TONE[refund.status]}>{t(`refundStatus.${refund.status}`)}</Badge>
                    {refund.status === 'pending' && canRequest ? (
                      <Button
                        size="sm"
                        variant="ghost"
                        disabled={withdraw.isPending}
                        onClick={() => {
                          setMessage(undefined);
                          withdraw.mutate({
                            refundId: refund.id,
                            headers: { 'If-Match': `"${String(refund.version)}"` },
                          });
                        }}
                      >
                        {t('refunds.withdraw')}
                      </Button>
                    ) : null}
                  </span>
                </TableCell>
                <TableCell className="text-right tabular-nums">
                  {formatRupees(refund.amountPaise)}
                  {refund.method === undefined ? null : (
                    <>
                      {' '}
                      <span className="block text-sm text-muted-foreground">{t(`method.${refund.method}`)}</span>
                    </>
                  )}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </section>
  );
}

/** Refreshes what a refund changes: its list, the bill or advance, the patient's advances and the dues. */
function useRefundInvalidation(subject: RefundSubject): () => void {
  const queryClient = useQueryClient();
  return () => {
    void queryClient.invalidateQueries({ queryKey: getListRefundsQueryKey(subject) });
    if ('billId' in subject) void queryClient.invalidateQueries({ queryKey: getGetBillQueryKey(subject.billId) });
    else void queryClient.invalidateQueries({ queryKey: getGetAdvanceQueryKey(subject.advanceId) });
    void queryClient.invalidateQueries({ queryKey: getListPatientAdvancesQueryKey() });
    void queryClient.invalidateQueries({ queryKey: getListDuesQueryKey() });
  };
}

/** Names [action] among the ones offered: a payment is taken off by its own button. */
function keyOf(action: RefundAction): string {
  return action.kind === 'reversal' ? `reversal-${action.payment.id}` : action.kind;
}

interface RefundFormProps {
  subject: RefundSubject;
  number: string;
  action: RefundAction;
  tests: readonly string[];
  onCancel: () => void;
  onAsked: (refund: Refund) => void;
}

/** Asks for a refund with its reason. One idempotency key covers the form, so a retry never asks twice. */
function RefundForm({ subject, number, action, tests, onCancel, onAsked }: RefundFormProps) {
  const { t } = useTranslation(['billing', 'common']);
  const id = useId();
  const [idempotencyKey] = useState(newIdempotencyKey);
  const { kind } = action;
  const form = useForm<RefundValues, unknown, NewRefund>({
    resolver: zodResolver(refundSchema(action, subject)),
    defaultValues: { amount: '', method: 'cash', reason: '' },
    mode: 'onTouched',
  });
  const errors = form.formState.errors;
  const message = (key: string | undefined) =>
    key === undefined
      ? undefined
      : isRefundValidationKey(key)
        ? t(`refunds.validation.${key}`)
        : t('common:errors.fallback');
  const create = useCreateRefund({
    mutation: {
      onSuccess: onAsked,
      onError: (problem) => {
        if (!(problem instanceof ApiProblem)) return;
        problem.errors.forEach((error) => {
          const placed = serverRefundError(error.field, error.code);
          if (placed !== null) form.setError(placed.field, { message: placed.message }, { shouldFocus: true });
        });
      },
    },
  });
  const placed =
    create.error instanceof ApiProblem &&
    create.error.errors.some((error) => serverRefundError(error.field, error.code));
  const title =
    action.kind === 'reversal'
      ? t('refunds.form.reversal', { number, amount: formatRupees(action.payment.amountPaise) })
      : t(`refunds.form.${action.kind}`, { number });

  return (
    <form
      noValidate
      aria-label={title}
      className="flex flex-col gap-4 rounded-md border p-4"
      onSubmit={(event) => {
        void form.handleSubmit((refund) => {
          create.mutate({ data: refund, headers: { 'Idempotency-Key': idempotencyKey } });
        })(event);
      }}
    >
      <h3 className="font-medium">{title}</h3>
      {create.error === null || placed ? null : <ProblemAlert problem={create.error} />}
      {errors.root === undefined ? null : <Alert tone="danger">{message(errors.root.message)}</Alert>}
      <Consequence action={action} tests={tests} />
      {action.kind !== 'reversal' && takesAmount(action) ? (
        <Field
          id={`${id}-amount`}
          label={t('payment.amount')}
          hint={t('refunds.form.amountHint', { amount: formatRupees(action.upToPaise) })}
          error={message(errors.amount?.message)}
          required
        >
          {(control) => <Input {...control} {...form.register('amount')} inputMode="decimal" className="max-w-40" />}
        </Field>
      ) : null}
      {givesMoney(action) ? (
        <Controller
          control={form.control}
          name="method"
          render={({ field }) => (
            <ChoiceGroup<MoneyMethod>
              name={`${id}-method`}
              legend={t('refunds.form.method')}
              choices={[
                { value: 'cash', label: t('method.cash') },
                { value: 'upi', label: t('method.upi') },
                { value: 'card', label: t('method.card') },
                { value: 'bank-transfer', label: t('method.bank-transfer') },
              ]}
              value={field.value}
              onChange={field.onChange}
              inputRef={field.ref}
            />
          )}
        />
      ) : null}
      <Field
        id={`${id}-reason`}
        label={t('refunds.form.reason')}
        hint={t('refunds.form.reasonHint')}
        error={message(errors.reason?.message)}
        required
      >
        {(control) => (
          <Input {...control} {...form.register('reason')} maxLength={MAX_REFUND_TEXT} autoComplete="off" />
        )}
      </Field>
      <div className="flex flex-wrap gap-3">
        <Button type="submit" disabled={create.isPending}>
          {create.isPending ? t('refunds.form.sending') : t(`refunds.form.submit.${kind}`)}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t('refunds.form.dismiss')}
        </Button>
      </div>
    </form>
  );
}

/** What [action] does beyond giving money, said before it is asked for: a cancellation calls the bill's tests off. */
function Consequence({ action, tests }: { action: RefundAction; tests: readonly string[] }) {
  const { t } = useTranslation('billing');
  switch (action.kind) {
    case 'refund':
    case 'advance':
      return null;
    case 'credit':
    case 'reversal':
    case 'rebill':
      return <p className="text-sm text-muted-foreground">{t(`refunds.form.effect.${action.kind}`)}</p>;
    case 'cancellation':
      return (
        <div className="flex flex-col gap-2">
          <Alert tone="warning">
            {t('refunds.form.effect.cancellation', { count: tests.length, tests: tests.join(', ') })}
          </Alert>
          <p className="text-sm text-muted-foreground">
            {action.upToPaise === 0
              ? t('refunds.form.nothingPaid')
              : t('refunds.form.allPaid', { amount: formatRupees(action.upToPaise) })}
          </p>
        </div>
      );
  }
}
