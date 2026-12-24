import { useListPatientVisits } from '@labos/api-client/orders';
import { formatDateTime, formatRupees } from '@labos/i18n';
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
import { Link } from '@tanstack/react-router';
import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { MoreRows } from '../../app/more-rows';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { VisitPermissions } from './permissions';

/**
 * The latest visits of the person, on any of their records (ADR-059), newest first, and the way to
 * make another; a record [merged] into another takes none.
 */
export function PatientVisits({ patientId, merged = false }: { patientId: string; merged?: boolean }) {
  const { t } = useTranslation(['orders', 'common']);
  const titleId = useId();
  const clock = useLabClock();
  const canCreate = useCan(VisitPermissions.create);
  const visits = useListPatientVisits({ patientId });

  return (
    <Card aria-labelledby={titleId}>
      <CardHeader className="flex flex-row flex-wrap items-center justify-between gap-3">
        <h2 id={titleId} className="text-lg font-semibold">
          {t('visits.title')}
        </h2>
        {canCreate && !merged ? (
          <Button asChild variant="secondary">
            <Link to="/patients/$patientId/visits/new" params={{ patientId }}>
              {t('visits.new')}
            </Link>
          </Button>
        ) : null}
      </CardHeader>
      <CardContent>
        <MoreRows more={visits.data?.more} hint={t('common:list.latest')} />
        {visits.isError ? (
          <ProblemAlert problem={visits.error} onRetry={() => void visits.refetch()} />
        ) : visits.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : visits.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('visits.empty')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('visits.columns.number')}</TableHeader>
                <TableHeader>{t('visits.columns.madeAt')}</TableHeader>
                <TableHeader>{t('visits.columns.tests')}</TableHeader>
                <TableHeader className="text-right">{t('visits.columns.total')}</TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {visits.data.items.map((visit) => (
                <TableRow key={visit.id}>
                  <TableCell>
                    <Link
                      to="/visits/$visitId"
                      params={{ visitId: visit.id }}
                      className="font-mono font-medium text-primary underline-offset-4 hover:underline"
                    >
                      {visit.number}
                    </Link>
                  </TableCell>
                  <TableCell>{formatDateTime(visit.createdAt, clock)}</TableCell>
                  <TableCell>{visit.items.map((item) => item.testCode).join(', ')}</TableCell>
                  <TableCell className="text-right tabular-nums">{formatRupees(visit.totalPaise)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  );
}
