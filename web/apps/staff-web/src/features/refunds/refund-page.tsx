import { type Refund, useGetRefund } from '@labos/api-client/billing';
import { formatDateTime, formatRupees } from '@labos/i18n';
import { Badge, Button, Card, CardContent, CardHeader } from '@labos/ui';
import { Link, useParams } from '@tanstack/react-router';
import { type ReactNode, useEffect, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { browser } from '../../app/browser';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { BILLS_FEATURE, BillPermissions } from '../bills/permissions';
import { SupplierHeader } from '../bills/supplier';

export function RefundPage() {
  const { refundId } = useParams({ from: '/refunds/$refundId' });
  return (
    <ScreenAccess feature={BILLS_FEATURE} readable permission={BillPermissions.view}>
      <RefundRecord refundId={refundId} />
    </ScreenAccess>
  );
}

function RefundRecord({ refundId }: { refundId: string }) {
  const { t } = useTranslation(['billing', 'common']);
  const refund = useGetRefund(refundId);
  useDocumentTitle(refund.data?.number ?? t('refund.title'));

  if (refund.isError) return <ProblemAlert problem={refund.error} onRetry={() => void refund.refetch()} />;
  if (refund.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  return (
    <div className="flex max-w-3xl flex-col gap-4">
      <div className="flex flex-wrap gap-3 print:hidden">
        <Button
          variant="secondary"
          onClick={() => {
            browser.print();
          }}
        >
          {t('refund.print')}
        </Button>
        {refund.data.bill === undefined ? (
          <Button asChild variant="ghost">
            <Link to="/advances/$advanceId" params={{ advanceId: refund.data.advance?.id ?? '' }}>
              {t('refund.toAdvance')}
            </Link>
          </Button>
        ) : (
          <Button asChild variant="ghost">
            <Link to="/bills/$billId" params={{ billId: refund.data.bill.id }}>
              {t('refund.toBill')}
            </Link>
          </Button>
        )}
      </div>
      <Receipt refund={refund.data} />
    </div>
  );
}

/** The refund receipt (guide §6.4, ADR-055): on screen, and printed. */
function Receipt({ refund }: { refund: Refund }) {
  const { t } = useTranslation('billing');
  const clock = useLabClock();
  const heading = useRef<HTMLHeadingElement>(null);
  // A credit lowers what is due and hands nothing over, so no one signs for it (ADR-139).
  const credit = refund.kind === 'credit';
  const issuedAt = refund.decidedAt === undefined ? undefined : formatDateTime(refund.decidedAt, clock);

  useEffect(() => {
    heading.current?.focus();
  }, [refund.id]);

  return (
    <Card className="print:border-0 print:shadow-none">
      <CardHeader className="flex flex-col gap-1">
        <SupplierHeader supplier={refund.supplier} siteName={refund.site.name} />
        <h1 ref={heading} tabIndex={-1} className="mt-2 text-xl font-semibold outline-none">
          {t(credit ? 'refund.creditTitle' : 'refund.title')}
        </h1>
        {refund.status === 'issued' ? null : (
          <p>
            <Badge tone="warning">{t(`refundStatus.${refund.status}`)}</Badge>
          </p>
        )}
      </CardHeader>
      <CardContent className="flex flex-col gap-6">
        <dl className="grid gap-x-6 gap-y-4 sm:grid-cols-2">
          {refund.number === undefined ? null : (
            <Detail term={t('refund.number')}>
              <span className="font-mono">{refund.number}</span>
            </Detail>
          )}
          {issuedAt === undefined ? null : (
            <Detail term={t('refund.issuedAt')}>
              {refund.decidedBy === undefined
                ? issuedAt
                : t('bill.issuedBy', { time: issuedAt, name: refund.decidedBy })}
            </Detail>
          )}
          <Detail term={t('bill.patient')}>
            {refund.patient.fullName}{' '}
            <span className="font-mono text-sm text-muted-foreground">{refund.patient.number}</span>
          </Detail>
          <Detail term={t(refund.bill === undefined ? 'refund.forAdvance' : 'refund.forBill')}>
            <span className="font-mono">{refund.bill?.number ?? refund.advance?.number}</span>
            {refund.kind === 'cancellation' || refund.kind === 'rebill' ? (
              <>
                {' '}
                <span className="text-sm text-muted-foreground">{t('refund.billCancelled')}</span>
              </>
            ) : null}
          </Detail>
          <Detail term={t(credit ? 'refund.credited' : 'refund.amount')}>
            <span className="text-lg font-semibold tabular-nums">{formatRupees(refund.amountPaise)}</span>
            {refund.method === undefined ? null : (
              <>
                {' '}
                <span className="text-sm text-muted-foreground">{t(`method.${refund.method}`)}</span>
              </>
            )}
          </Detail>
          <Detail term={t('refund.reason')}>{refund.reason}</Detail>
        </dl>
        {credit ? null : <p className="text-sm text-muted-foreground">{t('refund.signature')}</p>}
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
