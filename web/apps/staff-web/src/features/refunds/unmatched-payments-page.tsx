import { ApiProblem } from '@labos/api-client';
import {
  getListUnmatchedPaymentsQueryKey,
  type UnmatchedPayment,
  useListUnmatchedPayments,
  useRecordGatewayRefund,
} from '@labos/api-client/billing';
import { useOutcome } from '@labos/api-client/outcomes';
import { formatDateTime, formatRupees } from '@labos/i18n';
import {
  Alert,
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
import { Link } from '@tanstack/react-router';
import { Fragment, useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { BILLS_FEATURE } from '../bills/permissions';
import { RefundPermissions } from './permissions';

/** As long as a gateway's refund reference may be (contract: GatewayRefund). */
const MAX_REFERENCE = 100;

export function UnmatchedPaymentsPage() {
  const { t } = useTranslation('billing');
  useDocumentTitle(t('unmatchedPayments.title'));
  return (
    <ScreenAccess feature={BILLS_FEATURE} permission={RefundPermissions.approve}>
      <WaitingPayments />
    </ScreenAccess>
  );
}

/** The gateway's money no bill could take, at the approver's sites, to give back at the gateway and record (REQ-BILL-016). */
function WaitingPayments() {
  const { t } = useTranslation(['billing', 'common']);
  const clock = useLabClock();
  const queryClient = useQueryClient();
  const waiting = useListUnmatchedPayments();
  const [recording, setRecording] = useState<string>();
  const [message, setMessage] = useOutcome();
  const refresh = () => void queryClient.invalidateQueries({ queryKey: getListUnmatchedPaymentsQueryKey() });

  return (
    <Card className="max-w-5xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('unmatchedPayments.title')}</h1>
        <p className="text-muted-foreground">{t('unmatchedPayments.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {message === undefined ? null : <Alert tone="success">{message}</Alert>}
        {waiting.isError ? (
          <ProblemAlert problem={waiting.error} onRetry={() => void waiting.refetch()} />
        ) : waiting.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : waiting.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('unmatchedPayments.none')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('unmatchedPayments.columns.bill')}</TableHeader>
                <TableHeader>{t('unmatchedPayments.columns.patient')}</TableHeader>
                <TableHeader>{t('unmatchedPayments.columns.paid')}</TableHeader>
                <TableHeader className="text-right">{t('unmatchedPayments.columns.amount')}</TableHeader>
                <TableHeader>{t('unmatchedPayments.columns.reason')}</TableHeader>
                <TableHeader>
                  <span className="sr-only">{t('unmatchedPayments.columns.actions')}</span>
                </TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {waiting.data.items.map((payment) => (
                <Fragment key={payment.id}>
                  <TableRow>
                    <TableCell>
                      <Link
                        to="/bills/$billId"
                        params={{ billId: payment.bill.id }}
                        className="font-mono text-sm text-primary underline-offset-4 hover:underline"
                      >
                        {payment.bill.number}
                      </Link>
                    </TableCell>
                    <TableCell>
                      {payment.patient.fullName}{' '}
                      <span className="font-mono text-sm text-muted-foreground">{payment.patient.number}</span>
                    </TableCell>
                    <TableCell>
                      <span className="flex flex-col">
                        <span>{formatDateTime(payment.paidAt, clock)}</span>{' '}
                        <span className="font-mono text-sm text-muted-foreground">{payment.upiReference}</span>
                      </span>
                    </TableCell>
                    <TableCell className="text-right tabular-nums">{formatRupees(payment.amountPaise)}</TableCell>
                    <TableCell>{t(`unmatchedPayments.reasons.${payment.reason}`)}</TableCell>
                    <TableCell className="text-right">
                      <Button
                        size="sm"
                        aria-label={t('unmatchedPayments.recordFor', { number: payment.bill.number })}
                        onClick={() => {
                          setMessage(undefined);
                          setRecording(payment.id);
                        }}
                      >
                        {t('unmatchedPayments.record')}
                      </Button>
                    </TableCell>
                  </TableRow>
                  {recording === payment.id ? (
                    <TableRow>
                      <TableCell colSpan={6}>
                        <GatewayRefundForm
                          payment={payment}
                          onCancel={() => {
                            setRecording(undefined);
                          }}
                          onStale={refresh}
                          onRecorded={() => {
                            setRecording(undefined);
                            setMessage(t('unmatchedPayments.recorded', { number: payment.bill.number }));
                            refresh();
                          }}
                        />
                      </TableCell>
                    </TableRow>
                  ) : null}
                </Fragment>
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  );
}

interface GatewayRefundFormProps {
  payment: UnmatchedPayment;
  onCancel: () => void;
  /** Someone else changed the payment first, so the list should be read again. */
  onStale: () => void;
  onRecorded: () => void;
}

function GatewayRefundForm({ payment, onCancel, onStale, onRecorded }: GatewayRefundFormProps) {
  const { t } = useTranslation('billing');
  const id = useId();
  const input = useRef<HTMLInputElement>(null);
  const [reference, setReference] = useState('');
  const [problem, setProblem] = useState<'Required' | 'Used'>();
  const record = useRecordGatewayRefund({
    mutation: {
      onSuccess: onRecorded,
      onError: (error) => {
        if (!(error instanceof ApiProblem)) return;
        if (error.status === 412) onStale();
        if (error.errors.some((each) => each.code === 'Used')) {
          setProblem('Used');
          input.current?.focus();
        }
      },
    },
  });

  useEffect(() => {
    input.current?.focus();
  }, []);

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-3 py-2"
      onSubmit={(event) => {
        event.preventDefault();
        const trimmed = reference.trim();
        if (trimmed === '') {
          setProblem('Required');
          input.current?.focus();
          return;
        }
        setProblem(undefined);
        record.mutate({
          unmatchedPaymentId: payment.id,
          data: { refundReference: trimmed },
          headers: { 'If-Match': `"${String(payment.version)}"` },
        });
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {t('unmatchedPayments.form.title', { number: payment.bill.number })}
      </h2>
      {record.error === null || problem !== undefined ? null : <ProblemAlert problem={record.error} />}
      <Field
        id={`${id}-reference`}
        label={t('unmatchedPayments.form.reference')}
        hint={t('unmatchedPayments.form.referenceHint', { utr: payment.upiReference })}
        error={problem === undefined ? undefined : t(`unmatchedPayments.form.problems.${problem}`)}
        required
      >
        {(control) => (
          <Input
            {...control}
            ref={input}
            value={reference}
            maxLength={MAX_REFERENCE}
            autoComplete="off"
            onChange={(event) => {
              setReference(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="flex gap-3">
        <Button type="submit" disabled={record.isPending}>
          {record.isPending ? t('unmatchedPayments.form.saving') : t('unmatchedPayments.form.submit')}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t('unmatchedPayments.form.cancel')}
        </Button>
      </div>
    </form>
  );
}
