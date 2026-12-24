import { type Advance, useGetAdvance, useListRefunds } from '@labos/api-client/billing';
import { formatDateTime, formatRupees } from '@labos/i18n';
import { Alert, Button, Card, CardContent, CardHeader } from '@labos/ui';
import { Link, useParams, useRouterState } from '@tanstack/react-router';
import { type ReactNode, useEffect, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { browser } from '../../app/browser';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { BILLS_FEATURE, BillPermissions } from '../bills/permissions';
import { SupplierHeader } from '../bills/supplier';
import { RefundPermissions } from '../refunds/permissions';
import { RefundPanel } from '../refunds/refund-panel';

export function AdvancePage() {
  const { advanceId } = useParams({ from: '/advances/$advanceId' });
  return (
    <ScreenAccess feature={BILLS_FEATURE} permission={BillPermissions.view}>
      <AdvanceRecord advanceId={advanceId} />
    </ScreenAccess>
  );
}

function AdvanceRecord({ advanceId }: { advanceId: string }) {
  const { t } = useTranslation(['billing', 'common']);
  const advance = useGetAdvance(advanceId);
  const taken = useRouterState({ select: (state) => state.location.state.advanceTaken });
  useDocumentTitle(advance.data?.number ?? t('common:status.loading'));

  if (advance.isError) return <ProblemAlert problem={advance.error} onRetry={() => void advance.refetch()} />;
  if (advance.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  return (
    <div className="flex max-w-3xl flex-col gap-4">
      <div className="flex flex-col gap-4 print:hidden">
        {taken === true ? (
          <Alert tone="success">
            {t('advance.taken', { number: advance.data.number, amount: formatRupees(advance.data.amountPaise) })}
          </Alert>
        ) : null}
        <div className="flex flex-wrap gap-3">
          <Button
            variant="secondary"
            onClick={() => {
              browser.print();
            }}
          >
            {t('advance.print')}
          </Button>
          <Button asChild variant="ghost">
            <Link to="/patients/$patientId" params={{ patientId: advance.data.patient.id }}>
              {t('advance.toPatient')}
            </Link>
          </Button>
        </div>
      </div>
      <Receipt advance={advance.data} />
      <AdvanceRefunds advance={advance.data} />
    </div>
  );
}

/** The advance's refunds, and the way to give back what is left of it (ADR-055). */
function AdvanceRefunds({ advance }: { advance: Advance }) {
  const refunds = useListRefunds({ advanceId: advance.id });
  const canRequest = useCan(RefundPermissions.request);
  if (refunds.isError) return <ProblemAlert problem={refunds.error} onRetry={() => void refunds.refetch()} />;
  // An empty card says nothing: no refunds, and none the staff member may ask for.
  if (refunds.isPending || (refunds.data.items.length === 0 && (!canRequest || advance.leftPaise === 0))) return null;
  return (
    <Card className="print:hidden">
      <CardContent className="pt-6">
        <RefundPanel
          subject={{ advanceId: advance.id }}
          number={advance.number}
          refunds={refunds.data.items}
          actions={advance.leftPaise > 0 ? [{ kind: 'advance', upToPaise: advance.leftPaise }] : []}
        />
      </CardContent>
    </Card>
  );
}

/** The receipt voucher for the advance (CGST Rule 50), with what is left of it: on screen, and printed. */
function Receipt({ advance }: { advance: Advance }) {
  const { t } = useTranslation('billing');
  const clock = useLabClock();
  const heading = useRef<HTMLHeadingElement>(null);
  const receivedAt = formatDateTime(advance.receivedAt, clock);

  useEffect(() => {
    heading.current?.focus();
  }, [advance.id]);

  return (
    <Card className="print:border-0 print:shadow-none">
      <CardHeader className="flex flex-col gap-1">
        <SupplierHeader supplier={advance.supplier} siteName={advance.site.name} />
        <h1 ref={heading} tabIndex={-1} className="mt-2 text-xl font-semibold outline-none">
          {t('advance.title')}
        </h1>
      </CardHeader>
      <CardContent>
        <dl className="grid gap-x-6 gap-y-4 sm:grid-cols-2">
          <Detail term={t('advance.number')}>
            <span className="font-mono">{advance.number}</span>
          </Detail>
          <Detail term={t('advance.receivedAt')}>
            {advance.receivedBy === undefined
              ? receivedAt
              : t('bill.issuedBy', { time: receivedAt, name: advance.receivedBy })}
          </Detail>
          <Detail term={t('bill.patient')}>
            {advance.patient.fullName}{' '}
            <span className="font-mono text-sm text-muted-foreground">{advance.patient.number}</span>
          </Detail>
          <Detail term={t('bill.paymentColumns.method')}>
            {t(`method.${advance.method}`)}
            {advance.reference === undefined ? null : (
              <>
                {' '}
                <span className="font-mono text-sm text-muted-foreground">{advance.reference}</span>
              </>
            )}
            {advance.fromBill === undefined ? null : (
              <>
                {' '}
                <Link
                  to="/bills/$billId"
                  params={{ billId: advance.fromBill.id }}
                  className="font-mono text-sm text-primary underline-offset-4 hover:underline print:text-foreground"
                >
                  {advance.fromBill.number}
                </Link>
              </>
            )}
          </Detail>
          <Detail term={t('advance.amount')}>
            <span className="text-lg font-semibold tabular-nums">{formatRupees(advance.amountPaise)}</span>
          </Detail>
          <Detail term={t('advance.left')}>
            <span className="tabular-nums">{formatRupees(advance.leftPaise)}</span>
            {advance.spentPaise === 0 ? null : (
              <>
                {' '}
                <span className="text-sm text-muted-foreground">
                  {t('advance.spent', { amount: formatRupees(advance.spentPaise) })}
                </span>
              </>
            )}
            {advance.refundedPaise === 0 ? null : (
              <>
                {' '}
                <span className="text-sm text-muted-foreground">
                  {t('advance.refunded', { amount: formatRupees(advance.refundedPaise) })}
                </span>
              </>
            )}
          </Detail>
        </dl>
        <p className="mt-6 text-sm text-muted-foreground">{t('advance.note')}</p>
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
