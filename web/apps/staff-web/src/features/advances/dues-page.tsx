import { useListDues } from '@labos/api-client/billing';
import { useListSites } from '@labos/api-client/platform';
import { formatDateTime, formatRupees } from '@labos/i18n';
import {
  Card,
  CardContent,
  CardHeader,
  Field,
  Select,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { BILLS_FEATURE, BillPermissions } from '../bills/permissions';

export function DuesPage() {
  return (
    <ScreenAccess feature={BILLS_FEATURE} readable permission={BillPermissions.view}>
      <Dues />
    </ScreenAccess>
  );
}

/** The bills due at the staff member's sites, oldest first, for one site or all of them (ADR-054). */
function Dues() {
  const { t } = useTranslation(['billing', 'common']);
  const id = useId();
  const clock = useLabClock();
  const [siteId, setSiteId] = useState('');
  const sites = useListSites();
  const dues = useListDues(siteId === '' ? {} : { siteId });
  useDocumentTitle(t('dues.title'));
  const activeSites = sites.data?.items.filter((site) => site.status === 'active') ?? [];

  return (
    <Card aria-labelledby={`${id}-title`}>
      <CardHeader className="flex flex-col gap-3">
        <h1 id={`${id}-title`} className="text-xl font-semibold">
          {t('dues.title')}
        </h1>
        {activeSites.length > 1 ? (
          <Field id={`${id}-site`} label={t('dues.site')} className="max-w-sm">
            {(control) => (
              <Select
                {...control}
                value={siteId}
                onChange={(event) => {
                  setSiteId(event.target.value);
                }}
              >
                <option value="">{t('dues.allSites')}</option>
                {activeSites.map((site) => (
                  <option key={site.id} value={site.id}>
                    {site.name}
                  </option>
                ))}
              </Select>
            )}
          </Field>
        ) : null}
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {dues.isError ? (
          <ProblemAlert problem={dues.error} onRetry={() => void dues.refetch()} />
        ) : dues.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : dues.data.count === 0 ? (
          <p className="text-muted-foreground">{t('dues.none')}</p>
        ) : (
          <>
            <p className="font-medium" aria-live="polite">
              {t('dues.summary', { count: dues.data.count, amount: formatRupees(dues.data.totalDuePaise) })}
            </p>
            <Table>
              <TableHead>
                <tr>
                  <TableHeader>{t('dues.columns.bill')}</TableHeader>
                  <TableHeader>{t('dues.columns.issuedAt')}</TableHeader>
                  <TableHeader>{t('dues.columns.patient')}</TableHeader>
                  <TableHeader>{t('dues.columns.site')}</TableHeader>
                  <TableHeader className="text-right">{t('dues.columns.total')}</TableHeader>
                  <TableHeader className="text-right">{t('dues.columns.due')}</TableHeader>
                </tr>
              </TableHead>
              <TableBody>
                {dues.data.items.map((due) => (
                  <TableRow key={due.billId}>
                    <TableCell>
                      <Link
                        to="/bills/$billId"
                        params={{ billId: due.billId }}
                        className="font-mono font-medium text-primary underline-offset-4 hover:underline"
                      >
                        {due.number}
                      </Link>
                    </TableCell>
                    <TableCell>{formatDateTime(due.issuedAt, clock)}</TableCell>
                    <TableCell>
                      <Link
                        to="/patients/$patientId"
                        params={{ patientId: due.patient.id }}
                        className="text-primary underline-offset-4 hover:underline"
                      >
                        {due.patient.fullName}
                      </Link>{' '}
                      <span className="font-mono text-sm text-muted-foreground">{due.patient.number}</span>
                    </TableCell>
                    <TableCell>{due.site.name}</TableCell>
                    <TableCell className="text-right tabular-nums">{formatRupees(due.totalPaise)}</TableCell>
                    <TableCell className="text-right font-medium tabular-nums">{formatRupees(due.duePaise)}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
            {dues.data.items.length < dues.data.count ? (
              <p className="text-sm text-muted-foreground">
                {t('dues.oldest', { shown: dues.data.items.length, count: dues.data.count })}
              </p>
            ) : null}
          </>
        )}
      </CardContent>
    </Card>
  );
}
