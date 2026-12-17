import type { DayTakings } from '@labos/api-client/billing';
import { formatNumber, formatRupees, formatSignedRupees } from '@labos/i18n';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';

/** What the records hold of one person's money at a site in a day (ADR-056). */
export function TakingsDetails({ takings }: { takings: DayTakings }) {
  const { t } = useTranslation('billing');
  return (
    <dl className="grid gap-x-6 gap-y-4 sm:grid-cols-2 lg:grid-cols-3">
      <Detail term={t('dayClose.takings.expectedCash')}>
        <span className="text-lg font-semibold tabular-nums">{formatSignedRupees(takings.expectedCashPaise)}</span>{' '}
        <span className="text-sm text-muted-foreground">
          {t('dayClose.takings.inOut', {
            in: formatRupees(takings.cashInPaise),
            out: formatRupees(takings.cashOutPaise),
          })}
        </span>
      </Detail>
      <Detail term={t('dayClose.takings.expectedUpi')}>
        <span className="text-lg font-semibold tabular-nums">{formatSignedRupees(takings.expectedUpiPaise)}</span>{' '}
        <span className="text-sm text-muted-foreground">
          {t('dayClose.takings.inOut', {
            in: formatRupees(takings.upiInPaise),
            out: formatRupees(takings.upiOutPaise),
          })}
        </span>
      </Detail>
      <Detail term={t('dayClose.takings.bills')}>
        {t('dayClose.takings.billed', { count: takings.billsCount, amount: formatRupees(takings.billedPaise) })}
      </Detail>
      <Detail term={t('dayClose.takings.discounts')}>
        <span className="tabular-nums">{formatRupees(takings.discountsPaise)}</span>
      </Detail>
      <Detail term={t('dayClose.takings.dues')}>
        <span className="tabular-nums">{formatRupees(takings.duesPaise)}</span>
      </Detail>
      <Detail term={t('dayClose.takings.fromAdvances')}>
        <span className="tabular-nums">{formatRupees(takings.fromAdvancesPaise)}</span>
      </Detail>
      <Detail term={t('dayClose.takings.refunds')}>{formatNumber(takings.refundsCount)}</Detail>
    </dl>
  );
}

/** Counted less expected, in words: short, over, or matching. */
export function Difference({ paise }: { paise: number }) {
  const { t } = useTranslation('billing');
  if (paise === 0) return <span>{t('dayClose.difference.none')}</span>;
  return (
    <span className="font-medium text-danger">
      {paise < 0
        ? t('dayClose.difference.short', { amount: formatRupees(-paise) })
        : t('dayClose.difference.over', { amount: formatRupees(paise) })}
    </span>
  );
}

export function Detail({ term, children }: { term: string; children: ReactNode }) {
  return (
    <div className="flex flex-col gap-1">
      <dt className="text-sm text-muted-foreground">{term}</dt>
      <dd>{children}</dd>
    </div>
  );
}
