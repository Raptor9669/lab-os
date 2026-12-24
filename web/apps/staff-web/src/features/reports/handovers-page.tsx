import { useListHandovers } from '@labos/api-client/reporting';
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
import { HandoverReason, RecordHandover } from './handover';
import { REPORTS_FEATURE, ReportPermissions } from './permissions';

/** How often the list asks again, so a report shows once it is signed or its message fails. */
const REFRESH_MS = 60_000;

export function HandoversPage() {
  const { t } = useTranslation('reporting');
  useDocumentTitle(t('handover.title'));
  return (
    <ScreenAccess feature={REPORTS_FEATURE} permission={ReportPermissions.deliver}>
      <Handovers />
    </ScreenAccess>
  );
}

/**
 * Who still has to get a signed report, and why it hasn't gone (REQ-REPT-030, ADR-142). Each opens its
 * visit, where the desk sends or prints it; a report given on paper or told by phone is recorded here.
 */
function Handovers() {
  const { t } = useTranslation(['reporting', 'common']);
  const clock = useLabClock();
  const list = useListHandovers({ query: { refetchInterval: REFRESH_MS } });
  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('handover.title')}</h1>
        <p className="max-w-3xl text-muted-foreground">{t('handover.intro')}</p>
      </CardHeader>
      <CardContent>
        <MoreRows more={list.data?.more} />
        {list.isError ? (
          <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p aria-busy className="text-muted-foreground">
            {t('common:status.loading')}
          </p>
        ) : list.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('handover.empty')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('handover.columns.person')}</TableHeader>
                <TableHeader>{t('handover.columns.visit')}</TableHeader>
                <TableHeader>{t('handover.columns.signed')}</TableHeader>
                <TableHeader>{t('handover.columns.why')}</TableHeader>
                <TableHeader>
                  <span className="sr-only">{t('handover.columns.actions')}</span>
                </TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {list.data.items.map((item) => (
                <TableRow key={item.id}>
                  <TableCell>
                    {item.patientName}{' '}
                    <span className="font-mono text-sm text-muted-foreground">{item.patientNumber}</span>
                    {item.doctorName === undefined ? null : (
                      <span className="block text-sm">{t('handover.forDoctor', { name: item.doctorName })}</span>
                    )}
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
                  <TableCell className="tabular-nums">
                    {formatDateTime(item.signedAt, clock)}
                    <span className="block text-sm text-muted-foreground">
                      {t('delivery.version', { number: item.versionNumber })}
                    </span>
                  </TableCell>
                  <TableCell>
                    <HandoverReason handover={item} />
                  </TableCell>
                  <TableCell>
                    <RecordHandover handover={item} />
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
