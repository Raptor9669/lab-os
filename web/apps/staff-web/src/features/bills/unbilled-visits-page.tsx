import { useListUnbilledVisits } from '@labos/api-client/billing';
import { formatRupees } from '@labos/i18n';
import {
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
import { Link } from '@tanstack/react-router';
import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { lastDays, type Period, PeriodForm } from '../../app/period-form';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useRememberedState } from '../../app/screen-memory';
import { SiteSelect } from '../analytics/site-select';
import { BILLS_FEATURE, BillPermissions } from './permissions';

/** The longest period the server lists (server: RegisterPeriod.MAX_DAYS). */
const MAX_DAYS = 31;

/** The visits with tests on no bill, those on credit too, for the desk to bill before it closes its day (ADR-139). */
export function UnbilledVisitsPage() {
  const { t } = useTranslation('billing');
  const id = useId();
  useDocumentTitle(t('unbilled.title'));
  const [siteId, setSiteId] = useRememberedState('billing.unbilled.site', '');
  const [period, setPeriod] = useRememberedState<Period>('billing.unbilled.period', lastDays(1));
  return (
    <ScreenAccess feature={BILLS_FEATURE} permission={BillPermissions.create}>
      <Card aria-labelledby={id} className="max-w-5xl">
        <CardHeader className="flex flex-col gap-3">
          <h1 id={id} className="text-xl font-semibold">
            {t('unbilled.title')}
          </h1>
          <p className="max-w-prose text-muted-foreground">{t('unbilled.intro')}</p>
          <div className="flex flex-wrap items-end gap-4">
            <SiteSelect siteId={siteId} onChange={setSiteId} />
            <PeriodForm period={period} onChange={setPeriod} maxDays={MAX_DAYS} />
          </div>
        </CardHeader>
        <CardContent>{siteId === '' ? null : <Visits siteId={siteId} period={period} />}</CardContent>
      </Card>
    </ScreenAccess>
  );
}

function Visits({ siteId, period }: { siteId: string; period: Period }) {
  const { t } = useTranslation(['billing', 'common']);
  const visits = useListUnbilledVisits({ siteId, ...period });
  if (visits.isError) return <ProblemAlert problem={visits.error} onRetry={() => void visits.refetch()} />;
  if (visits.isPending) return <p className="text-muted-foreground">{t('common:status.loading')}</p>;
  if (visits.data.items.length === 0) return <p className="text-muted-foreground">{t('unbilled.none')}</p>;
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('unbilled.columns.visit')}</TableHeader>
          <TableHeader>{t('unbilled.columns.patient')}</TableHeader>
          <TableHeader>{t('unbilled.columns.payer')}</TableHeader>
          <TableHeader>{t('unbilled.columns.tests')}</TableHeader>
          <TableHeader className="text-right">{t('unbilled.columns.amount')}</TableHeader>
        </tr>
      </TableHead>
      <TableBody>
        {visits.data.items.map((visit) => (
          <TableRow key={visit.visitId}>
            <TableCell>
              <Link
                to="/visits/$visitId"
                params={{ visitId: visit.visitId }}
                className="font-mono font-medium text-primary underline-offset-4 hover:underline"
              >
                {visit.number}
              </Link>
            </TableCell>
            <TableCell>
              {visit.patient.fullName}{' '}
              <span className="font-mono text-sm text-muted-foreground">{visit.patient.number}</span>
            </TableCell>
            <TableCell>{visit.rateCard ?? t('registers.patientPays')}</TableCell>
            <TableCell>{visit.tests.join(', ')}</TableCell>
            <TableCell className="text-right tabular-nums">{formatRupees(visit.unbilledPaise)}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}
