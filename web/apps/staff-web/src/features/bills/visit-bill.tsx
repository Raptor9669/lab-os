import { newIdempotencyKey } from '@labos/api-client';
import {
  type Bill,
  getGetBillQueryKey,
  getListVisitBillsQueryKey,
  useCreateBill,
  useListVisitBills,
  useListVisitDiscounts,
} from '@labos/api-client/billing';
import { formatRupees } from '@labos/i18n';
import { Badge, Button, Card, CardContent, CardHeader } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { VisitDiscount, liveDiscount } from '../discounts/visit-discount';
import { BillPermissions } from './permissions';

interface VisitBillProps {
  visitId: string;
  /** The visit's total, before any discount. */
  subtotalPaise: number;
}

/**
 * The visit's bill, or its discount and the way to make the bill. One idempotency key covers the
 * card, so a retry never bills twice.
 */
export function VisitBill({ visitId, subtotalPaise }: VisitBillProps) {
  const { t } = useTranslation(['billing', 'common']);
  const titleId = useId();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const canCreate = useCan(BillPermissions.create);
  const [idempotencyKey] = useState(newIdempotencyKey);
  const bills = useListVisitBills({ visitId });
  const create = useCreateBill({
    mutation: {
      onSuccess: (bill) => {
        queryClient.setQueryData(getGetBillQueryKey(bill.id), bill);
        void queryClient.invalidateQueries({ queryKey: getListVisitBillsQueryKey({ visitId }) });
        void navigate({ to: '/bills/$billId', params: { billId: bill.id }, state: { billIssued: true } });
      },
    },
  });
  const bill = bills.data?.items[0];
  const discounts = useListVisitDiscounts({ visitId }, { query: { enabled: bills.isSuccess && bill === undefined } });
  const waiting = discounts.data === undefined ? false : liveDiscount(discounts.data.items)?.status === 'pending';

  return (
    <Card aria-labelledby={titleId} className="max-w-4xl print:hidden">
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('visitBill.title')}
        </h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        {bills.isError ? (
          <ProblemAlert problem={bills.error} onRetry={() => void bills.refetch()} />
        ) : bills.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : bill !== undefined ? (
          <BillSummary bill={bill} />
        ) : (
          <>
            {discounts.isError ? (
              <ProblemAlert problem={discounts.error} onRetry={() => void discounts.refetch()} />
            ) : discounts.isPending ? null : (
              <VisitDiscount visitId={visitId} subtotalPaise={subtotalPaise} discounts={discounts.data.items} />
            )}
            {create.error === null ? null : <ProblemAlert problem={create.error} />}
            {canCreate ? (
              <Button
                className="w-fit"
                disabled={create.isPending || waiting}
                onClick={() => {
                  create.mutate({ data: { visitId }, headers: { 'Idempotency-Key': idempotencyKey } });
                }}
              >
                {create.isPending ? t('visitBill.making') : t('visitBill.make')}
              </Button>
            ) : (
              <p className="text-muted-foreground">{t('visitBill.none')}</p>
            )}
          </>
        )}
      </CardContent>
    </Card>
  );
}

function BillSummary({ bill }: { bill: Bill }) {
  const { t } = useTranslation('billing');
  return (
    <p className="flex flex-wrap items-center gap-3">
      <Link
        to="/bills/$billId"
        params={{ billId: bill.id }}
        className="font-mono font-medium text-primary underline-offset-4 hover:underline"
      >
        {t('visitBill.open', { number: bill.number })}
      </Link>
      <span className="tabular-nums">{formatRupees(bill.totalPaise)}</span>
      <PaymentStatus bill={bill} />
    </p>
  );
}

/** Whether the bill is paid, or how much is still due. */
export function PaymentStatus({ bill }: { bill: Bill }) {
  const { t } = useTranslation('billing');
  if (bill.status === 'cancelled') return <Badge tone="danger">{t('bill.cancelled')}</Badge>;
  return bill.duePaise === 0 ? (
    <Badge tone="success">{t('status.paid')}</Badge>
  ) : (
    <Badge tone="warning">{t('status.due', { amount: formatRupees(bill.duePaise) })}</Badge>
  );
}
