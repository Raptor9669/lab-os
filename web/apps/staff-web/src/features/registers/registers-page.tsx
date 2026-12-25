import {
  type BillRegisterEntry,
  type DiscountRegisterEntry,
  type DuesAgeingEntry,
  type MoneyRegisterEntry,
  type RefundRegisterEntry,
  useGetBillRegister,
  useGetDiscountRegister,
  useGetDuesAgeing,
  useGetMoneyRegister,
  useGetRefundRegister,
} from '@labos/api-client/billing';
import type { ApiProblem } from '@labos/api-client';
import { useListSites } from '@labos/api-client/platform';
import { formatDateTime, formatRupees, formatSignedRupees } from '@labos/i18n';
import {
  Card,
  CardContent,
  CardHeader,
  cn,
  ChoiceGroup,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { type ReactNode, useId } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { lastDays, type Period, PeriodForm } from '../../app/period-form';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useRememberedState } from '../../app/screen-memory';
import { SiteSelect } from '../analytics/site-select';
import { BILLS_FEATURE } from '../bills/permissions';
import { RegisterPermissions } from './permissions';
import { SheetDownloads } from './sheet-downloads';

/** The longest period a register covers (server: RegisterPeriod.MAX_DAYS). */
const MAX_DAYS = 31;
const DEFAULT_DAYS = 7;

const REGISTERS = ['bills', 'money', 'discounts', 'refunds', 'ageing'] as const;
type RegisterName = (typeof REGISTERS)[number];

/** The registers the lab's accountant works from, on screen and as a file for a spreadsheet (ADR-137). */
export function RegistersPage() {
  const { t } = useTranslation('billing');
  const id = useId();
  useDocumentTitle(t('registers.title'));
  const [siteId, setSiteId] = useRememberedState('billing.registers.site', '');
  const [period, setPeriod] = useRememberedState<Period>('billing.registers.period', lastDays(DEFAULT_DAYS));
  const [register, setRegister] = useRememberedState<RegisterName>('billing.registers.register', 'bills');
  const Register = SCREENS[register];
  return (
    <ScreenAccess feature={BILLS_FEATURE} readable permission={RegisterPermissions.view}>
      <div className="flex flex-col gap-6">
        <header className="flex flex-col gap-2">
          <h1 className="text-xl font-semibold">{t('registers.title')}</h1>
          <p className="max-w-prose text-muted-foreground">{t('registers.intro')}</p>
        </header>
        <ChoiceGroup<RegisterName>
          name={`${id}-register`}
          legend={t('registers.register')}
          choices={REGISTERS.map((each) => ({ value: each, label: t(`registers.names.${each}`) }))}
          value={register}
          onChange={setRegister}
        />
        <div className="flex flex-wrap items-end gap-4">
          <SiteSelect siteId={siteId} onChange={setSiteId} />
          {register === 'ageing' ? null : <PeriodForm period={period} onChange={setPeriod} maxDays={MAX_DAYS} />}
        </div>
        {siteId === '' ? null : <Register siteId={siteId} period={period} />}
      </div>
    </ScreenAccess>
  );
}

interface RegisterProps {
  siteId: string;
  period: Period;
}

const SCREENS: Record<RegisterName, (props: RegisterProps) => ReactNode> = {
  bills: BillRegister,
  money: MoneyRegister,
  discounts: DiscountRegister,
  refunds: RefundRegister,
  ageing: DuesAgeing,
};

/** One column of a register: its heading, and what it says of an entry, on screen and in the file. */
interface Column<T> {
  heading: string;
  text: (entry: T) => string;
  /** An amount, which the file has as a plain number. */
  paise?: (entry: T) => number;
  /** A date and time, kept wide enough that the date stays on one line. */
  instant?: true;
}

function BillRegister({ siteId, period }: RegisterProps) {
  const { t } = useTranslation('billing');
  const at = useDateTime();
  const register = useGetBillRegister({ siteId, ...period });
  const columns: Column<BillRegisterEntry>[] = [
    { heading: t('registers.columns.number'), text: (bill) => bill.number },
    { heading: t('registers.columns.date'), text: (bill) => at(bill.issuedAt), instant: true },
    { heading: t('registers.columns.patientNumber'), text: (bill) => bill.patient.number },
    { heading: t('registers.columns.patient'), text: (bill) => bill.patient.fullName },
    { heading: t('registers.columns.payer'), text: (bill) => bill.rateCard ?? t('registers.patientPays') },
    { heading: t('registers.columns.clientGstin'), text: (bill) => bill.clientGstin ?? '' },
    amount(t('registers.columns.subtotal'), (bill) => bill.subtotalPaise),
    amount(t('registers.columns.discount'), (bill) => bill.discountPaise),
    amount(t('registers.columns.total'), (bill) => bill.totalPaise),
    amount(t('registers.columns.due'), (bill) => bill.duePaise),
    { heading: t('registers.columns.status'), text: (bill) => t(`registers.billStatuses.${bill.status}`) },
    {
      heading: t('registers.columns.cancelledAt'),
      text: (bill) => (bill.cancelledAt === undefined ? '' : at(bill.cancelledAt)),
      instant: true,
    },
  ];
  const entries = register.data?.items;
  const standing = entries?.filter((bill) => bill.status === 'issued') ?? [];
  return (
    <RegisterCard
      name="bills"
      siteId={siteId}
      period={period}
      columns={columns}
      entries={entries}
      problem={register.error}
      onRetry={() => void register.refetch()}
      summary={t('registers.summaries.bills', {
        count: standing.length,
        amount: formatRupees(standing.reduce((sum, bill) => sum + bill.totalPaise, 0)),
        cancelled: (entries?.length ?? 0) - standing.length,
      })}
    />
  );
}

/** Every movement of money, with its reference: what the bank and the tills are tied to, method by method (ADR-139). */
function MoneyRegister({ siteId, period }: RegisterProps) {
  const { t } = useTranslation('billing');
  const at = useDateTime();
  const register = useGetMoneyRegister({ siteId, ...period });
  const columns: Column<MoneyRegisterEntry>[] = [
    { heading: t('registers.columns.date'), text: (entry) => at(entry.at), instant: true },
    { heading: t('registers.columns.kind'), text: (entry) => t(`registers.moneyKinds.${entry.kind}`) },
    { heading: t('registers.columns.for'), text: (entry) => entry.of },
    { heading: t('registers.columns.patientNumber'), text: (entry) => entry.patient.number },
    { heading: t('registers.columns.patient'), text: (entry) => entry.patient.fullName },
    { heading: t('registers.columns.paidBy'), text: (entry) => t(`method.${entry.method}`) },
    { heading: t('registers.columns.reference'), text: (entry) => entry.reference ?? '' },
    { heading: t('registers.columns.payer'), text: (entry) => entry.payer ?? '' },
    {
      heading: t('registers.columns.amount'),
      text: (entry) => formatSignedRupees(entry.amountPaise),
      paise: (entry) => entry.amountPaise,
    },
    { heading: t('registers.columns.by'), text: (entry) => entry.by ?? '' },
  ];
  const entries = register.data?.items;
  const totals = new Map<MoneyRegisterEntry['method'], number>();
  entries?.forEach((entry) => totals.set(entry.method, (totals.get(entry.method) ?? 0) + entry.amountPaise));
  return (
    <RegisterCard
      name="money"
      siteId={siteId}
      period={period}
      columns={columns}
      entries={entries}
      problem={register.error}
      onRetry={() => void register.refetch()}
      summary={[...totals]
        .map(([method, paise]) =>
          t('registers.summaries.money', { method: t(`method.${method}`), amount: formatSignedRupees(paise) }),
        )
        .join(' · ')}
    />
  );
}

function DiscountRegister({ siteId, period }: RegisterProps) {
  const { t } = useTranslation('billing');
  const at = useDateTime();
  const register = useGetDiscountRegister({ siteId, ...period });
  const columns: Column<DiscountRegisterEntry>[] = [
    { heading: t('registers.columns.visit'), text: (discount) => discount.visitNumber },
    { heading: t('registers.columns.number'), text: (discount) => discount.billNumber ?? t('registers.notBilled') },
    { heading: t('registers.columns.approvedAt'), text: (discount) => at(discount.approvedAt), instant: true },
    amount(t('registers.columns.subtotal'), (discount) => discount.subtotalPaise),
    {
      heading: t('registers.columns.percent'),
      text: (discount) => (discount.percent === undefined ? '' : `${String(discount.percent)}%`),
    },
    amount(t('registers.columns.discount'), (discount) => discount.amountPaise),
    { heading: t('registers.columns.reason'), text: (discount) => discount.reason },
    { heading: t('registers.columns.requestedBy'), text: (discount) => discount.requestedBy ?? '' },
    { heading: t('registers.columns.approvedBy'), text: (discount) => discount.approvedBy ?? '' },
  ];
  const entries = register.data?.items;
  return (
    <RegisterCard
      name="discounts"
      siteId={siteId}
      period={period}
      columns={columns}
      entries={entries}
      problem={register.error}
      onRetry={() => void register.refetch()}
      summary={t('registers.summaries.discounts', {
        count: entries?.length ?? 0,
        amount: formatRupees(entries?.reduce((sum, discount) => sum + discount.amountPaise, 0) ?? 0),
      })}
    />
  );
}

function RefundRegister({ siteId, period }: RegisterProps) {
  const { t } = useTranslation('billing');
  const at = useDateTime();
  const register = useGetRefundRegister({ siteId, ...period });
  const columns: Column<RefundRegisterEntry>[] = [
    { heading: t('registers.columns.receipt'), text: (refund) => refund.number ?? '' },
    { heading: t('registers.columns.date'), text: (refund) => at(refund.issuedAt), instant: true },
    { heading: t('registers.columns.of'), text: (refund) => refund.of },
    { heading: t('registers.columns.patientNumber'), text: (refund) => refund.patient.number },
    { heading: t('registers.columns.patient'), text: (refund) => refund.patient.fullName },
    {
      heading: t('registers.columns.method'),
      text: (refund) => (refund.method === undefined ? '' : t(`method.${refund.method}`)),
    },
    amount(t('registers.columns.refund'), (refund) => refund.amountPaise),
    { heading: t('registers.columns.kind'), text: (refund) => t(`refunds.kinds.${refund.kind}`) },
    { heading: t('registers.columns.reason'), text: (refund) => refund.reason },
    { heading: t('registers.columns.requestedBy'), text: (refund) => refund.requestedBy ?? '' },
    { heading: t('registers.columns.approvedBy'), text: (refund) => refund.approvedBy ?? '' },
  ];
  const entries = register.data?.items;
  return (
    <RegisterCard
      name="refunds"
      siteId={siteId}
      period={period}
      columns={columns}
      entries={entries}
      problem={register.error}
      onRetry={() => void register.refetch()}
      summary={t('registers.summaries.refunds', {
        count: entries?.length ?? 0,
        amount: formatRupees(entries?.filter(givesMoney).reduce((sum, refund) => sum + refund.amountPaise, 0) ?? 0),
      })}
    />
  );
}

/** Whether [refund] handed money back; a credit or a payment taken off gave none. */
function givesMoney(refund: RefundRegisterEntry): boolean {
  return refund.kind === 'refund' || refund.kind === 'cancellation';
}

function DuesAgeing({ siteId }: RegisterProps) {
  const { t } = useTranslation('billing');
  const ageing = useGetDuesAgeing({ siteId });
  const columns: Column<DuesAgeingEntry>[] = [
    { heading: t('registers.columns.payer'), text: (payer) => payer.rateCard ?? t('registers.patientPays') },
    { heading: t('registers.columns.bills'), text: (payer) => String(payer.count) },
    amount(t('registers.columns.upTo30'), (payer) => payer.upTo30Paise),
    amount(t('registers.columns.upTo60'), (payer) => payer.upTo60Paise),
    amount(t('registers.columns.upTo90'), (payer) => payer.upTo90Paise),
    amount(t('registers.columns.over90'), (payer) => payer.over90Paise),
    amount(t('registers.columns.total'), (payer) => payer.totalPaise),
  ];
  const entries = ageing.data?.items;
  const asOf = ageing.data?.asOf ?? '';
  return (
    <RegisterCard
      name="ageing"
      siteId={siteId}
      period={{ from: asOf, until: asOf }}
      columns={columns}
      entries={entries}
      problem={ageing.error}
      onRetry={() => void ageing.refetch()}
      summary={t('registers.summaries.ageing', {
        count: entries?.reduce((sum, payer) => sum + payer.count, 0) ?? 0,
        amount: formatRupees(entries?.reduce((sum, payer) => sum + payer.totalPaise, 0) ?? 0),
      })}
    />
  );
}

interface RegisterCardProps<T> extends RegisterProps {
  name: RegisterName;
  columns: readonly Column<T>[];
  /** Absent until they are read. */
  entries: readonly T[] | undefined;
  problem: ApiProblem | null;
  onRetry: () => void;
  summary: string;
}

/** A register's entries under its columns, and the same as a file; the file is made here, from what is on screen. */
function RegisterCard<T>(props: RegisterCardProps<T>) {
  const { name, siteId, period, columns, entries, problem, onRetry, summary } = props;
  const { t } = useTranslation(['billing', 'common']);
  const id = useId();
  const sites = useListSites();
  const site = sites.data?.items.find((each) => each.id === siteId)?.code ?? '';
  if (problem !== null) return <ProblemAlert problem={problem} onRetry={onRetry} />;
  if (entries === undefined) return <p className="text-muted-foreground">{t('common:status.loading')}</p>;
  if (entries.length === 0) return <p className="text-muted-foreground">{t(`registers.none.${name}`)}</p>;
  const sheet = () => ({
    name: [name, site, period.from === period.until ? period.from : `${period.from}_${period.until}`]
      .filter((part) => part !== '')
      .join('_'),
    header: columns.map((column) => column.heading),
    rows: entries.map((entry) =>
      columns.map((column) => (column.paise === undefined ? column.text(entry) : column.paise(entry))),
    ),
  });
  return (
    <Card aria-labelledby={id}>
      <CardHeader className="flex flex-row flex-wrap items-center justify-between gap-3">
        <h2 id={id} className="text-lg font-semibold">
          {t(`registers.names.${name}`)}
        </h2>
        <SheetDownloads sheet={sheet} />
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <p className="font-medium" aria-live="polite">
          {summary}
        </p>
        <Table>
          <TableHead>
            <tr>
              {columns.map((column) => (
                <TableHeader key={column.heading} className={column.paise === undefined ? undefined : 'text-right'}>
                  {column.heading}
                </TableHeader>
              ))}
            </tr>
          </TableHead>
          <TableBody>
            {entries.map((entry, index) => (
              // A register is read whole and never reordered, so an entry's place names it.
              <TableRow key={index}>
                {columns.map((column) => (
                  <TableCell
                    key={column.heading}
                    className={cn(
                      column.paise !== undefined && 'text-right tabular-nums',
                      column.instant === true && 'min-w-28 tabular-nums',
                    )}
                  >
                    {column.text(entry)}
                  </TableCell>
                ))}
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </CardContent>
    </Card>
  );
}

function amount<T>(heading: string, paise: (entry: T) => number): Column<T> {
  return { heading, paise, text: (entry) => formatRupees(paise(entry)) };
}

function useDateTime(): (instant: string) => string {
  const clock = useLabClock();
  return (instant) => formatDateTime(instant, clock);
}
