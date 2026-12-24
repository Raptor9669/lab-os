import { useListWithdrawnTesting, type Visit } from '@labos/api-client/orders';
import { formatDateTime } from '@labos/i18n';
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
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { MoreRows } from '../../app/more-rows';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { VISITS_FEATURE, VisitPermissions } from './permissions';

/**
 * The visits with tests still to be done whose patient withdrew their consent to testing (ADR-133):
 * the desk opens each and cancels its tests. Nothing here stops a test by itself.
 */
export function WithdrawnTestingPage() {
  const { t } = useTranslation('orders');
  useDocumentTitle(t('withdrawnTesting.title'));
  return (
    <ScreenAccess feature={VISITS_FEATURE} permission={VisitPermissions.cancelTests}>
      <WithdrawnTesting />
    </ScreenAccess>
  );
}

function WithdrawnTesting() {
  const { t } = useTranslation(['orders', 'common']);
  const visits = useListWithdrawnTesting();
  return (
    <Card className="max-w-5xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('withdrawnTesting.title')}</h1>
        <p className="max-w-prose text-muted-foreground">{t('withdrawnTesting.intro')}</p>
      </CardHeader>
      <CardContent>
        <MoreRows more={visits.data?.more} />
        {visits.isError ? (
          <ProblemAlert problem={visits.error} onRetry={() => void visits.refetch()} />
        ) : visits.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : visits.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('withdrawnTesting.empty')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('withdrawnTesting.columns.visit')}</TableHeader>
                <TableHeader>{t('withdrawnTesting.columns.withdrawnAt')}</TableHeader>
                <TableHeader>{t('withdrawnTesting.columns.tests')}</TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {visits.data.items.map((visit) => (
                <WithdrawnRow key={visit.id} visit={visit} />
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  );
}

function WithdrawnRow({ visit }: { visit: Visit }) {
  const { t } = useTranslation('orders');
  const clock = useLabClock();
  return (
    <TableRow>
      <TableCell>
        <Link
          to="/visits/$visitId"
          params={{ visitId: visit.id }}
          className="font-mono text-primary underline-offset-4 hover:underline"
        >
          {visit.number}
        </Link>
        <span className="block text-sm text-muted-foreground">{visit.patient.fullName}</span>
      </TableCell>
      <TableCell>
        {visit.testingWithdrawnAt === undefined ? null : formatDateTime(visit.testingWithdrawnAt, clock)}
      </TableCell>
      <TableCell>
        <ul>
          {visit.items
            .filter((item) => item.cancellable === true)
            .map((item) => (
              <li key={item.id}>
                {item.testName}: {t(`itemStatus.${item.status}`)}
              </li>
            ))}
        </ul>
      </TableCell>
    </TableRow>
  );
}
