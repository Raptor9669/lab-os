import { ApiProblem } from '@labos/api-client';
import {
  getListPendingRefundsQueryKey,
  type Refund,
  useApproveRefund,
  useListPendingRefunds,
  useRefuseRefund,
} from '@labos/api-client/billing';
import { useOutcome } from '@labos/api-client/outcomes';
import { formatDateTime, formatRupees } from '@labos/i18n';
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
import { Link } from '@tanstack/react-router';
import { Fragment, useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { BILLS_FEATURE } from '../bills/permissions';
import { RefundPermissions } from './permissions';
import { MAX_REFUND_TEXT } from './refund-form';

export function RefundsPage() {
  const { t } = useTranslation('billing');
  useDocumentTitle(t('refundApprovals.title'));
  return (
    <ScreenAccess feature={BILLS_FEATURE} permission={RefundPermissions.approve}>
      <PendingRefunds />
    </ScreenAccess>
  );
}

/** What a refund is for, by its bill's or advance's number. */
function subjectNumber(refund: Refund): string {
  return refund.bill?.number ?? refund.advance?.number ?? '';
}

/** Whether issuing [refund] hands money to the patient. */
function givesMoneyBack(refund: Refund): boolean {
  return (refund.kind === 'refund' || refund.kind === 'cancellation') && refund.amountPaise > 0;
}

/** The refunds waiting at the approver's sites, oldest first, to issue or refuse (ADR-055). */
function PendingRefunds() {
  const { t } = useTranslation(['billing', 'common']);
  const clock = useLabClock();
  const queryClient = useQueryClient();
  const pending = useListPendingRefunds();
  // The refunds whose money the approver hands back, so it counts in their day, not the desk's (ADR-139).
  const [handingBack, setHandingBack] = useState<ReadonlySet<string>>(new Set());
  const [refusing, setRefusing] = useState<string>();
  const [message, setMessage] = useOutcome();
  const refresh = () => void queryClient.invalidateQueries({ queryKey: getListPendingRefundsQueryKey() });
  const approve = useApproveRefund({
    mutation: {
      onSuccess: (refund) => {
        setMessage(t('refundApprovals.approved', { number: subjectNumber(refund) }));
        refresh();
      },
      onError: (error) => {
        if (error instanceof ApiProblem && error.status === 412) refresh();
      },
    },
  });

  return (
    <Card className="max-w-5xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('refundApprovals.title')}</h1>
        <p className="text-muted-foreground">{t('refundApprovals.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {message === undefined ? null : <Alert tone="success">{message}</Alert>}
        {approve.error === null ? null : <ProblemAlert problem={approve.error} />}
        {pending.isError ? (
          <ProblemAlert problem={pending.error} onRetry={() => void pending.refetch()} />
        ) : pending.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : pending.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('refundApprovals.none')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('refundApprovals.columns.for')}</TableHeader>
                <TableHeader>{t('refundApprovals.columns.patient')}</TableHeader>
                <TableHeader>{t('refundApprovals.columns.asked')}</TableHeader>
                <TableHeader className="text-right">{t('refundApprovals.columns.amount')}</TableHeader>
                <TableHeader>{t('refundApprovals.columns.reason')}</TableHeader>
                <TableHeader>
                  <span className="sr-only">{t('refundApprovals.columns.actions')}</span>
                </TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {pending.data.items.map((refund) => (
                <Fragment key={refund.id}>
                  <TableRow>
                    <TableCell>
                      <span className="flex flex-col">
                        <span>{t(`refunds.kinds.${refund.kind}`)}</span>{' '}
                        {refund.bill === undefined ? (
                          <Link
                            to="/advances/$advanceId"
                            params={{ advanceId: refund.advance?.id ?? '' }}
                            className="font-mono text-sm text-primary underline-offset-4 hover:underline"
                          >
                            {subjectNumber(refund)}
                          </Link>
                        ) : (
                          <Link
                            to="/bills/$billId"
                            params={{ billId: refund.bill.id }}
                            className="font-mono text-sm text-primary underline-offset-4 hover:underline"
                          >
                            {refund.bill.number}
                          </Link>
                        )}
                      </span>
                    </TableCell>
                    <TableCell>
                      {refund.patient.fullName}{' '}
                      <span className="font-mono text-sm text-muted-foreground">{refund.patient.number}</span>
                    </TableCell>
                    <TableCell>
                      <span className="flex flex-col">
                        <span>{formatDateTime(refund.requestedAt, clock)}</span>{' '}
                        <span className="text-sm text-muted-foreground">{refund.requestedBy}</span>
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
                    <TableCell>
                      {refund.reason}
                      {refund.kind === 'cancellation' && refund.tests !== undefined ? (
                        <>
                          {' '}
                          <span className="block text-sm text-muted-foreground">
                            {t('refundApprovals.callsOff', { tests: refund.tests.join(', ') })}
                          </span>
                        </>
                      ) : null}
                    </TableCell>
                    <TableCell>
                      <span className="flex flex-wrap justify-end gap-2">
                        {refund.approvable && givesMoneyBack(refund) ? (
                          <label className="flex items-center gap-2 text-sm">
                            <input
                              type="checkbox"
                              className="size-5 shrink-0 accent-primary"
                              checked={handingBack.has(refund.id)}
                              onChange={(event) => {
                                const others = [...handingBack].filter((id) => id !== refund.id);
                                setHandingBack(new Set(event.target.checked ? [...others, refund.id] : others));
                              }}
                            />
                            {t('refundApprovals.handedBackByMe')}
                          </label>
                        ) : null}
                        {refund.approvable ? (
                          <Button
                            size="sm"
                            disabled={approve.isPending}
                            aria-label={t('refundApprovals.approveFor', { number: subjectNumber(refund) })}
                            onClick={() => {
                              setMessage(undefined);
                              approve.mutate({
                                refundId: refund.id,
                                params: { handedBackByMe: handingBack.has(refund.id) },
                                headers: { 'If-Match': `"${String(refund.version)}"` },
                              });
                            }}
                          >
                            {t('refundApprovals.approve')}
                          </Button>
                        ) : (
                          <Badge tone="neutral">{t('refundApprovals.notYours')}</Badge>
                        )}
                        <Button
                          size="sm"
                          variant="ghost"
                          aria-label={t('refundApprovals.refuseFor', { number: subjectNumber(refund) })}
                          onClick={() => {
                            setMessage(undefined);
                            setRefusing(refund.id);
                          }}
                        >
                          {t('refundApprovals.refuse')}
                        </Button>
                      </span>
                    </TableCell>
                  </TableRow>
                  {refusing === refund.id ? (
                    <TableRow>
                      <TableCell colSpan={6}>
                        <RefusalForm
                          refund={refund}
                          onCancel={() => {
                            setRefusing(undefined);
                          }}
                          onRefused={() => {
                            setRefusing(undefined);
                            setMessage(t('refundApprovals.refused', { number: subjectNumber(refund) }));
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

interface RefusalFormProps {
  refund: Refund;
  onCancel: () => void;
  onRefused: () => void;
}

function RefusalForm({ refund, onCancel, onRefused }: RefusalFormProps) {
  const { t } = useTranslation('billing');
  const id = useId();
  const input = useRef<HTMLInputElement>(null);
  const [note, setNote] = useState('');
  const [problem, setProblem] = useState(false);
  const refuse = useRefuseRefund({ mutation: { onSuccess: onRefused } });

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
        const trimmed = note.trim();
        if (trimmed === '') {
          setProblem(true);
          input.current?.focus();
          return;
        }
        setProblem(false);
        refuse.mutate({
          refundId: refund.id,
          data: { note: trimmed },
          headers: { 'If-Match': `"${String(refund.version)}"` },
        });
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {t('refundApprovals.refusal.title', { number: subjectNumber(refund) })}
      </h2>
      {refuse.error === null ? null : <ProblemAlert problem={refuse.error} />}
      <Field
        id={`${id}-note`}
        label={t('refundApprovals.refusal.note')}
        hint={t('refundApprovals.refusal.noteHint')}
        error={problem ? t('refundApprovals.refusal.noteRequired') : undefined}
        required
      >
        {(control) => (
          <Input
            {...control}
            ref={input}
            value={note}
            maxLength={MAX_REFUND_TEXT}
            autoComplete="off"
            onChange={(event) => {
              setNote(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="flex gap-3">
        <Button type="submit" disabled={refuse.isPending}>
          {refuse.isPending ? t('refundApprovals.refusal.refusing') : t('refundApprovals.refusal.submit')}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t('refundApprovals.refusal.cancel')}
        </Button>
      </div>
    </form>
  );
}
