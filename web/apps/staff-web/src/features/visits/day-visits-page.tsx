import { type OrderItemStatus, useListDayVisits, type Visit } from '@labos/api-client/orders';
import { formatDateTime, todayInIst } from '@labos/i18n';
import {
  Badge,
  Card,
  CardContent,
  CardHeader,
  Field,
  Input,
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
import { SiteSelect } from '../analytics/site-select';
import { VISITS_FEATURE, VisitPermissions } from './permissions';

/** The visits a site registered on a day, today's first, with how far their tests are (plan §3.7). */
export function DayVisitsPage() {
  const { t } = useTranslation('orders');
  const id = useId();
  useDocumentTitle(t('dayVisits.title'));
  const [siteId, setSiteId] = useRememberedState('orders.day-visits.site', '');
  const [date, setDate] = useRememberedState('orders.day-visits.date', todayInIst());
  return (
    <ScreenAccess feature={VISITS_FEATURE} readable permission={VisitPermissions.view}>
      <Card aria-labelledby={id} className="max-w-6xl">
        <CardHeader className="flex flex-col gap-3">
          <h1 id={id} className="text-xl font-semibold">
            {t('dayVisits.title')}
          </h1>
          <p className="max-w-prose text-muted-foreground">{t('dayVisits.intro')}</p>
          <div className="flex flex-wrap items-end gap-4">
            <SiteSelect siteId={siteId} onChange={setSiteId} />
            <Field id={`${id}-date`} label={t('dayVisits.date')}>
              {(control) => (
                <Input
                  {...control}
                  type="date"
                  max={todayInIst()}
                  value={date}
                  onChange={(event) => {
                    if (event.target.value !== '') setDate(event.target.value);
                  }}
                />
              )}
            </Field>
          </div>
        </CardHeader>
        <CardContent>{siteId === '' ? null : <DayVisits siteId={siteId} date={date} />}</CardContent>
      </Card>
    </ScreenAccess>
  );
}

function DayVisits({ siteId, date }: { siteId: string; date: string }) {
  const { t } = useTranslation(['orders', 'common']);
  const clock = useLabClock();
  const visits = useListDayVisits({ siteId, date });
  if (visits.isError) return <ProblemAlert problem={visits.error} onRetry={() => void visits.refetch()} />;
  if (visits.isPending) return <p className="text-muted-foreground">{t('common:status.loading')}</p>;
  if (visits.data.items.length === 0) return <p className="text-muted-foreground">{t('dayVisits.none')}</p>;
  return (
    <>
      <MoreRows more={visits.data.more} hint={t('common:list.latest')} />
      <Table>
        <TableHead>
          <tr>
            <TableHeader>{t('dayVisits.columns.time')}</TableHeader>
            <TableHeader>{t('dayVisits.columns.visit')}</TableHeader>
            <TableHeader>{t('dayVisits.columns.patient')}</TableHeader>
            <TableHeader>{t('dayVisits.columns.tests')}</TableHeader>
          </tr>
        </TableHead>
        <TableBody>
          {visits.data.items.map((visit) => (
            <TableRow key={visit.id}>
              <TableCell className="tabular-nums">{formatDateTime(visit.createdAt, clock)}</TableCell>
              <TableCell>
                <Link
                  to="/visits/$visitId"
                  params={{ visitId: visit.id }}
                  className="font-mono font-medium text-primary underline-offset-4 hover:underline"
                >
                  {visit.number}
                </Link>
              </TableCell>
              <TableCell>
                {visit.patient.fullName}{' '}
                <span className="font-mono text-sm text-muted-foreground">{visit.patient.number}</span>
              </TableCell>
              <TableCell>
                <span className="flex flex-wrap gap-1">
                  {progress(visit).map(([status, count]) => (
                    <Badge key={status} tone="neutral">
                      {t('dayVisits.progress', { status: t(`itemStatus.${status}`), count })}
                    </Badge>
                  ))}
                </span>
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </>
  );
}

/** How many of the visit's tests are at each status, in the order the tests come. */
function progress(visit: Visit): [OrderItemStatus, number][] {
  const counts = new Map<OrderItemStatus, number>();
  for (const { status } of visit.items) counts.set(status, (counts.get(status) ?? 0) + 1);
  return [...counts];
}
