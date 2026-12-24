import { type TatBoard, type TatBoardItem, useGetTatBoard } from '@labos/api-client/analytics';
import { formatDateTime, formatNumber } from '@labos/i18n';
import { Badge, Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useRememberedState } from '../../app/screen-memory';
import { useFormatDuration } from './duration';
import { AnalyticsPermissions, TAT_FEATURE } from './permissions';
import { SiteSelect } from './site-select';

const REFRESH_MS = 60_000;

/**
 * The TAT board (ADR-086): a site's tests accepted for testing and not yet signed, each due by the
 * turnaround target of its test version for its priority, past due first (REQ-ANLY-001).
 */
export function TatBoardPage() {
  const { t } = useTranslation(['analytics', 'common']);
  useDocumentTitle(t('tat.title'));
  const [siteId, setSiteId] = useRememberedState('analytics.tat.site', '');
  const board = useGetTatBoard({ siteId }, { query: { enabled: siteId !== '', refetchInterval: REFRESH_MS } });
  return (
    <ScreenAccess feature={TAT_FEATURE} permission={AnalyticsPermissions.viewTat}>
      <div className="flex flex-col gap-6">
        <header className="flex max-w-5xl flex-col gap-2">
          <h1 className="text-xl font-semibold">{t('tat.title')}</h1>
          <p className="max-w-prose text-muted-foreground">{t('tat.intro')}</p>
        </header>
        <SiteSelect siteId={siteId} onChange={setSiteId} />
        {board.isError ? (
          <ProblemAlert problem={board.error} onRetry={() => void board.refetch()} />
        ) : board.data === undefined ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : (
          <Board board={board.data} />
        )}
      </div>
    </ScreenAccess>
  );
}

function Board({ board }: { board: TatBoard }) {
  const { t } = useTranslation('analytics');
  const clock = useLabClock();
  if (board.total === 0) return <p className="text-muted-foreground">{t('tat.empty')}</p>;
  return (
    <section aria-label={t('tat.title')} className="flex flex-col gap-3">
      <p role="status">
        {t('tat.summary', {
          total: formatNumber(board.total),
          breached: formatNumber(board.breached),
          at: formatDateTime(board.at, clock),
        })}
        {board.total > board.items.length ? ` ${t('tat.capped', { shown: formatNumber(board.items.length) })}` : null}
      </p>
      <Table>
        <TableHead>
          <tr>
            <TableHeader>{t('tat.columns.sample')}</TableHeader>
            <TableHeader>{t('tat.columns.visit')}</TableHeader>
            <TableHeader>{t('tat.columns.test')}</TableHeader>
            <TableHeader>{t('tat.columns.priority')}</TableHeader>
            <TableHeader>{t('tat.columns.stage')}</TableHeader>
            <TableHeader>{t('tat.columns.received')}</TableHeader>
            <TableHeader>{t('tat.columns.due')}</TableHeader>
            <TableHeader>{t('tat.columns.left')}</TableHeader>
          </tr>
        </TableHead>
        <TableBody>
          {board.items.map((item) => (
            <Row key={item.testResultId} item={item} />
          ))}
        </TableBody>
      </Table>
    </section>
  );
}

function Row({ item }: { item: TatBoardItem }) {
  const { t } = useTranslation('analytics');
  const clock = useLabClock();
  const formatDuration = useFormatDuration();
  const breached = item.minutesLeft < 0;
  return (
    <TableRow>
      <TableCell className="font-mono">{item.sampleId}</TableCell>
      <TableCell className="font-mono">{item.visitNumber}</TableCell>
      <TableCell>
        {item.test.name} <span className="text-muted-foreground">{item.test.code}</span>
      </TableCell>
      <TableCell>
        {item.priority === 'urgent' ? <Badge tone="warning">{t('priority.urgent')}</Badge> : t('priority.routine')}
      </TableCell>
      <TableCell>{t(`tat.stage.${item.stage}`)}</TableCell>
      <TableCell>{formatDateTime(item.receivedAt, clock)}</TableCell>
      <TableCell>{formatDateTime(item.dueAt, clock)}</TableCell>
      <TableCell>
        {breached ? (
          <Badge tone="danger">{t('tat.breached', { duration: formatDuration(-item.minutesLeft) })}</Badge>
        ) : (
          formatDuration(item.minutesLeft)
        )}
      </TableCell>
    </TableRow>
  );
}
