import { type ClientStatement, type ClientStatementEntry, useGetClientStatement } from '@labos/api-client/billing';
import { formatDate, formatDateTime, formatSignedRupees } from '@labos/i18n';
import {
  Button,
  Card,
  CardContent,
  CardHeader,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { Link, useParams } from '@tanstack/react-router';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { browser } from '../../app/browser';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { lastDays, type Period, PeriodForm } from '../../app/period-form';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { SiteSelect } from '../analytics/site-select';
import { BILLS_FEATURE } from '../bills/permissions';
import { SupplierHeader } from '../bills/supplier';
import { RegisterPermissions } from '../registers/permissions';
import { SheetDownloads } from '../registers/sheet-downloads';
import { withBalances } from './balances';

/** The longest period a statement covers (server: RegisterPeriod.MAX_DAYS). */
const MAX_DAYS = 31;

/** One client's statement of a period, on screen, printed, or as a file for a spreadsheet (ADR-156). */
export function ClientStatementPage() {
  const { t } = useTranslation('billing');
  const { rateCardId } = useParams({ from: '/client-accounts/$rateCardId' });
  useDocumentTitle(t('clientStatement.title'));
  const [siteId, setSiteId] = useState('');
  const [period, setPeriod] = useState<Period>(lastDays(MAX_DAYS));
  return (
    <ScreenAccess feature={BILLS_FEATURE} readable permission={RegisterPermissions.view}>
      <div className="flex flex-col gap-6">
        <div className="flex flex-wrap items-end gap-4 print:hidden">
          <SiteSelect siteId={siteId} onChange={setSiteId} />
          <PeriodForm period={period} onChange={setPeriod} maxDays={MAX_DAYS} />
          <Button asChild variant="ghost">
            <Link to="/client-accounts">{t('clientStatement.back')}</Link>
          </Button>
        </div>
        {siteId === '' ? null : <Statement rateCardId={rateCardId} siteId={siteId} period={period} />}
      </div>
    </ScreenAccess>
  );
}

function Statement({ rateCardId, siteId, period }: { rateCardId: string; siteId: string; period: Period }) {
  const { t } = useTranslation('common');
  const statement = useGetClientStatement(rateCardId, { siteId, ...period });
  if (statement.isError) return <ProblemAlert problem={statement.error} onRetry={() => void statement.refetch()} />;
  if (statement.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('status.loading')}
      </p>
    );
  }
  return <StatementDocument statement={statement.data} />;
}

function StatementDocument({ statement }: { statement: ClientStatement }) {
  const { t } = useTranslation('billing');
  const clock = useLabClock();
  const { client } = statement;
  const days = { from: formatDate(statement.from), until: formatDate(statement.until) };
  const detail = (entry: ClientStatementEntry) =>
    [
      t(`clientStatement.kinds.${entry.kind}`),
      entry.method === undefined ? undefined : t(`method.${entry.method}`),
      entry.reference,
    ]
      .filter((part) => part !== undefined)
      .join(' · ');
  const patient = (entry: ClientStatementEntry) =>
    [entry.patient.fullName, entry.patient.number, entry.cardReference]
      .filter((part) => part !== undefined)
      .join(' · ');
  const rows = withBalances(statement);
  const sheet = () => ({
    name: `statement_${statement.from}_${statement.until}`,
    header: (['date', 'bill', 'visit', 'patient', 'detail', 'amount', 'balance'] as const).map((column) =>
      t(`clientStatement.columns.${column}`),
    ),
    rows: [
      [days.from, '', '', '', t('clientStatement.opening'), '', statement.openingPaise],
      ...rows.map(({ entry, balancePaise }) => [
        formatDateTime(entry.at, clock),
        entry.billNumber,
        entry.visitNumber,
        patient(entry),
        detail(entry),
        entry.amountPaise,
        balancePaise,
      ]),
      [days.until, '', '', '', t('clientStatement.closing'), '', statement.closingPaise],
    ],
  });
  return (
    <Card className="print:border-0 print:shadow-none">
      <CardHeader className="flex flex-col gap-3">
        <div className="flex flex-wrap gap-3 print:hidden">
          <Button
            variant="secondary"
            onClick={() => {
              browser.print();
            }}
          >
            {t('clientStatement.print')}
          </Button>
          <SheetDownloads sheet={sheet} />
        </div>
        <SupplierHeader supplier={statement.supplier} siteName={statement.siteName} />
        <h1 className="mt-2 text-xl font-semibold">{t('clientStatement.title')}</h1>
        <p>{t('clientStatement.period', days)}</p>
        <div>
          <p className="font-medium">{client?.legalName ?? statement.rateCard}</p>
          {client?.address === undefined ? null : <p className="text-sm whitespace-pre-line">{client.address}</p>}
          {client?.gstin === undefined ? null : (
            <p className="text-sm">
              {t('supplier.gstin')} <span className="font-mono">{client.gstin}</span>
            </p>
          )}
        </div>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('clientStatement.columns.date')}</TableHeader>
              <TableHeader>{t('clientStatement.columns.bill')}</TableHeader>
              <TableHeader>{t('clientStatement.columns.patient')}</TableHeader>
              <TableHeader>{t('clientStatement.columns.detail')}</TableHeader>
              <TableHeader className="text-right">{t('clientStatement.columns.amount')}</TableHeader>
              <TableHeader className="text-right">{t('clientStatement.columns.balance')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            <BalanceRow label={t('clientStatement.opening')} date={days.from} paise={statement.openingPaise} />
            {rows.map(({ entry, balancePaise }, index) => (
              // A statement is read whole and never reordered, so an entry's place names it.
              <TableRow key={index}>
                <TableCell>{formatDateTime(entry.at, clock)}</TableCell>
                <TableCell className="font-mono text-sm">{entry.billNumber}</TableCell>
                <TableCell>{patient(entry)}</TableCell>
                <TableCell>{detail(entry)}</TableCell>
                <TableCell className="text-right tabular-nums">{formatSignedRupees(entry.amountPaise)}</TableCell>
                <TableCell className="text-right tabular-nums">{formatSignedRupees(balancePaise)}</TableCell>
              </TableRow>
            ))}
            <BalanceRow label={t('clientStatement.closing')} date={days.until} paise={statement.closingPaise} />
          </TableBody>
        </Table>
        <p className="text-sm text-muted-foreground">{t('clientStatement.note')}</p>
      </CardContent>
    </Card>
  );
}

function BalanceRow({ label, date, paise }: { label: string; date: string; paise: number }) {
  return (
    <TableRow className="font-semibold">
      <TableCell>{date}</TableCell>
      <TableCell colSpan={4}>{label}</TableCell>
      <TableCell className="text-right tabular-nums">{formatSignedRupees(paise)}</TableCell>
    </TableRow>
  );
}
