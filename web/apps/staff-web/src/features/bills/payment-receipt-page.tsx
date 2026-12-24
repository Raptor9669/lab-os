import { type Bill, useGetBill } from '@labos/api-client/billing';
import { formatDateTime, formatRupees } from '@labos/i18n';
import { Alert, Button, Card, CardContent, CardHeader } from '@labos/ui';
import { Link, useParams } from '@tanstack/react-router';
import { type ReactNode, useEffect, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { browser } from '../../app/browser';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { type PaymentStanding, paymentStanding } from './payment-receipt';
import { BILLS_FEATURE, BillPermissions } from './permissions';
import { SupplierHeader } from './supplier';

export function PaymentReceiptPage() {
  const { billId, paymentId } = useParams({ from: '/bills/$billId/payments/$paymentId' });
  return (
    <ScreenAccess feature={BILLS_FEATURE} readable permission={BillPermissions.view}>
      <PaymentReceiptRecord billId={billId} paymentId={paymentId} />
    </ScreenAccess>
  );
}

function PaymentReceiptRecord({ billId, paymentId }: { billId: string; paymentId: string }) {
  const { t } = useTranslation(['billing', 'common']);
  const bill = useGetBill(billId);
  useDocumentTitle(bill.data === undefined ? t('common:status.loading') : t('paymentReceipt.title'));

  if (bill.isError) return <ProblemAlert problem={bill.error} onRetry={() => void bill.refetch()} />;
  if (bill.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  const standing = paymentStanding(bill.data, paymentId);
  return (
    <div className="flex max-w-3xl flex-col gap-4">
      <div className="flex flex-wrap gap-3 print:hidden">
        {standing === undefined ? null : (
          <Button
            variant="secondary"
            onClick={() => {
              browser.print();
            }}
          >
            {t('advance.print')}
          </Button>
        )}
        <Button asChild variant="ghost">
          <Link to="/bills/$billId" params={{ billId }}>
            {t('paymentReceipt.toBill')}
          </Link>
        </Button>
      </div>
      {standing === undefined ? (
        <Alert tone="warning">{t('paymentReceipt.unknown')}</Alert>
      ) : (
        <Receipt bill={bill.data} standing={standing} />
      )}
    </div>
  );
}

/**
 * The acknowledgement of one payment on a bill, on screen and printed. It has no number of its own:
 * the bill's number and the time identify it (ADR-054, ADR-056).
 */
function Receipt({ bill, standing }: { bill: Bill; standing: PaymentStanding }) {
  const { t } = useTranslation('billing');
  const clock = useLabClock();
  const heading = useRef<HTMLHeadingElement>(null);
  const { payment } = standing;
  const receivedAt = formatDateTime(payment.receivedAt, clock);

  useEffect(() => {
    heading.current?.focus();
  }, [payment.id]);

  return (
    <Card className="print:border-0 print:shadow-none">
      <CardHeader className="flex flex-col gap-1">
        <SupplierHeader supplier={bill.supplier} siteName={bill.site.name} />
        <h1 ref={heading} tabIndex={-1} className="mt-2 text-xl font-semibold outline-none">
          {t('paymentReceipt.title')}
        </h1>
      </CardHeader>
      <CardContent>
        <dl className="grid gap-x-6 gap-y-4 sm:grid-cols-2">
          <Detail term={t('paymentReceipt.bill')}>
            <span className="font-mono">{bill.number}</span>
          </Detail>
          <Detail term={t('advance.receivedAt')}>
            {payment.receivedBy === undefined
              ? receivedAt
              : t('bill.issuedBy', { time: receivedAt, name: payment.receivedBy })}
          </Detail>
          <Detail term={t('bill.patient')}>
            {bill.patient.fullName}{' '}
            <span className="font-mono text-sm text-muted-foreground">{bill.patient.number}</span>
          </Detail>
          <Detail term={t('bill.paymentColumns.method')}>
            {t(`method.${payment.method}`)}
            {(payment.reference ?? payment.advance) === undefined ? null : (
              <>
                {' '}
                <span className="font-mono text-sm text-muted-foreground">{payment.reference ?? payment.advance}</span>
              </>
            )}
          </Detail>
          <Detail term={t('advance.amount')}>
            <span className="text-lg font-semibold tabular-nums">{formatRupees(payment.amountPaise)}</span>
          </Detail>
          <Detail term={t('paymentReceipt.standing')}>
            <span className="tabular-nums">
              {t('paymentReceipt.paidOf', {
                paid: formatRupees(standing.paidPaise),
                total: formatRupees(bill.totalPaise),
              })}
            </span>{' '}
            <span className="text-sm text-muted-foreground">
              {standing.duePaise === 0
                ? t('paymentReceipt.paidInFull')
                : t('paymentReceipt.due', { amount: formatRupees(standing.duePaise) })}
            </span>
          </Detail>
        </dl>
        <p className="mt-6 text-sm text-muted-foreground">
          {t(payment.method === 'tax-deducted' ? 'paymentReceipt.taxNote' : 'paymentReceipt.note')}
        </p>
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
