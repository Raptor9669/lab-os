import { type PayerReceipt, PayerReceiptView, useListPayerDues, useListPayerReceipts } from '@labos/api-client/billing';
import { formatDateTime, formatRupees } from '@labos/i18n';
import {
  Button,
  Card,
  CardContent,
  CardHeader,
  ChoiceGroup,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { MoreRows } from '../../app/more-rows';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useRememberedState } from '../../app/screen-memory';
import { BILLS_FEATURE } from '../bills/permissions';
import { PayerReceiptPermissions } from './permissions';
import { ReceiptStatusBadge } from './receipt-page';

/** What each payer owes, and the transfers and cheques recorded from payers (ADR-136). */
export function PayerReceiptsPage() {
  const { t } = useTranslation('billing');
  useDocumentTitle(t('payerReceipts.title'));
  return (
    <ScreenAccess feature={BILLS_FEATURE} permission={PayerReceiptPermissions.manage}>
      <div className="flex max-w-5xl flex-col gap-6">
        <header className="flex flex-wrap items-start justify-between gap-4">
          <div className="flex flex-col gap-2">
            <h1 className="text-xl font-semibold">{t('payerReceipts.title')}</h1>
            <p className="max-w-prose text-muted-foreground">{t('payerReceipts.intro')}</p>
          </div>
          <Button asChild>
            <Link to="/payer-receipts/new">{t('payerReceipts.record')}</Link>
          </Button>
        </header>
        <Payers />
        <Receipts />
      </div>
    </ScreenAccess>
  );
}

function Payers() {
  const { t } = useTranslation(['billing', 'common']);
  const id = useId();
  const payers = useListPayerDues();
  return (
    <Card aria-labelledby={id}>
      <CardHeader>
        <h2 id={id} className="text-lg font-semibold">
          {t('payerReceipts.payers.title')}
        </h2>
      </CardHeader>
      <CardContent>
        {payers.isError ? (
          <ProblemAlert problem={payers.error} onRetry={() => void payers.refetch()} />
        ) : payers.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : payers.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('payerReceipts.payers.none')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('payerReceipts.payers.payer')}</TableHeader>
                <TableHeader className="text-right">{t('payerReceipts.payers.bills')}</TableHeader>
                <TableHeader className="text-right">{t('dues.columns.due')}</TableHeader>
                <TableHeader>
                  <span className="sr-only">{t('prefixes.columns.actions')}</span>
                </TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {payers.data.items.map((payer) => (
                <TableRow key={payer.rateCard}>
                  <TableCell>{payer.rateCard}</TableCell>
                  <TableCell className="text-right tabular-nums">{payer.count}</TableCell>
                  <TableCell className="text-right tabular-nums">{formatRupees(payer.duePaise)}</TableCell>
                  <TableCell className="text-right">
                    <Link
                      to="/payer-receipts/new"
                      state={{ payerReceiptFor: { rateCard: payer.rateCard } }}
                      className="text-primary underline-offset-4 hover:underline"
                      aria-label={t('payerReceipts.payers.recordFor', { name: payer.rateCard })}
                    >
                      {t('payerReceipts.payers.record')}
                    </Link>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  );
}

function Receipts() {
  const { t } = useTranslation(['billing', 'common']);
  const id = useId();
  const [view, setView] = useRememberedState<PayerReceiptView>('billing.payer-receipts.view', PayerReceiptView.all);
  const receipts = useListPayerReceipts({ view });
  return (
    <Card aria-labelledby={`${id}-title`}>
      <CardHeader className="flex flex-col gap-3">
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('payerReceipts.list.title')}
        </h2>
        <ChoiceGroup<PayerReceiptView>
          name={`${id}-view`}
          legend={t('payerReceipts.list.view')}
          choices={Object.values(PayerReceiptView).map((each) => ({
            value: each,
            label: t(`payerReceipts.list.views.${each}`),
          }))}
          value={view}
          onChange={setView}
        />
      </CardHeader>
      <CardContent>
        <MoreRows more={receipts.data?.more} hint={t('common:list.latest')} />
        {receipts.isError ? (
          <ProblemAlert problem={receipts.error} onRetry={() => void receipts.refetch()} />
        ) : receipts.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : receipts.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('payerReceipts.list.none')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('payerReceipts.payers.payer')}</TableHeader>
                <TableHeader>{t('bill.paymentColumns.method')}</TableHeader>
                <TableHeader>{t('payerReceipts.list.recordedAt')}</TableHeader>
                <TableHeader className="text-right">{t('payerReceipts.money')}</TableHeader>
                <TableHeader className="text-right">{t('payerReceipts.tax')}</TableHeader>
                <TableHeader>{t('payerReceipts.status')}</TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {receipts.data.items.map((receipt) => (
                <ReceiptRow key={receipt.id} receipt={receipt} />
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  );
}

function ReceiptRow({ receipt }: { receipt: PayerReceipt }) {
  const { t } = useTranslation('billing');
  const clock = useLabClock();
  return (
    <TableRow>
      <TableCell>
        <Link
          to="/payer-receipts/$payerReceiptId"
          params={{ payerReceiptId: receipt.id }}
          className="font-medium text-primary underline-offset-4 hover:underline"
        >
          {receipt.payerName}
        </Link>
      </TableCell>
      <TableCell>
        {t(`method.${receipt.method}`)}{' '}
        <span className="font-mono text-sm text-muted-foreground">{receipt.reference}</span>
      </TableCell>
      <TableCell>{formatDateTime(receipt.recordedAt, clock)}</TableCell>
      <TableCell className="text-right tabular-nums">{formatRupees(receipt.moneyPaise)}</TableCell>
      <TableCell className="text-right tabular-nums">
        {receipt.taxPaise === 0 ? '—' : formatRupees(receipt.taxPaise)}
      </TableCell>
      <TableCell>
        <ReceiptStatusBadge receipt={receipt} />
      </TableCell>
    </TableRow>
  );
}
