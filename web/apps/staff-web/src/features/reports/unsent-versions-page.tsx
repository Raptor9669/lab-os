import { useListUnsentVersions } from '@labos/api-client/reporting';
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
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { REPORTS_FEATURE, ReportPermissions } from './permissions';

/** How often the list asks again, so a report shows once its amended version is signed. */
const REFRESH_MS = 60_000;

export function UnsentVersionsPage() {
  const { t } = useTranslation('reporting');
  useDocumentTitle(t('unsent.title'));
  return (
    <ScreenAccess feature={REPORTS_FEATURE} permission={ReportPermissions.deliver}>
      <UnsentVersions />
    </ScreenAccess>
  );
}

/**
 * The reports whose amended or final version went to no one who had the version it replaced
 * (REQ-REPT-030): one held for dues, with a sensitive test, or with no one left to send to. Each
 * opens its visit, where the desk sends it or withdraws the earlier links.
 */
function UnsentVersions() {
  const { t } = useTranslation(['reporting', 'common']);
  const clock = useLabClock();
  const list = useListUnsentVersions({ query: { refetchInterval: REFRESH_MS } });
  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('unsent.title')}</h1>
        <p className="max-w-3xl text-muted-foreground">{t('unsent.intro')}</p>
      </CardHeader>
      <CardContent>
        {list.isError ? (
          <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p aria-busy className="text-muted-foreground">
            {t('common:status.loading')}
          </p>
        ) : list.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('unsent.empty')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('unsent.columns.patient')}</TableHeader>
                <TableHeader>{t('unsent.columns.visit')}</TableHeader>
                <TableHeader>{t('unsent.columns.version')}</TableHeader>
                <TableHeader>{t('unsent.columns.signed')}</TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {list.data.items.map((item) => (
                <TableRow key={item.reportId}>
                  <TableCell>
                    {item.patientName}{' '}
                    <span className="font-mono text-sm text-muted-foreground">{item.patientNumber}</span>
                  </TableCell>
                  <TableCell>
                    <Link
                      to="/visits/$visitId"
                      params={{ visitId: item.visitId }}
                      className="font-mono text-primary hover:underline"
                    >
                      {item.visitNumber}
                    </Link>
                  </TableCell>
                  <TableCell className="tabular-nums">{item.versionNumber}</TableCell>
                  <TableCell className="tabular-nums">{formatDateTime(item.signedAt, clock)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  );
}
