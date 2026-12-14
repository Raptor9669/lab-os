import { listLabs, getListLabsQueryKey } from '@labos/api-client/saas';
import { formatDate } from '@labos/i18n';
import { Badge, Button, Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { useInfiniteQuery } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { LabPermissions } from './permissions';

const PAGE_SIZE = 50;

export function LabsPage() {
  return (
    <ScreenAccess permission={LabPermissions.view}>
      <Labs />
    </ScreenAccess>
  );
}

/** Every lab on Lab OS, in address order, a page at a time, each with the plan it is on (ADR-035). */
function Labs() {
  const { t } = useTranslation(['ops', 'common']);
  const canSetUp = useCan(LabPermissions.setUp);
  const labs = useInfiniteQuery({
    queryKey: getListLabsQueryKey({ limit: PAGE_SIZE }),
    queryFn: ({ pageParam, signal }) =>
      listLabs({ limit: PAGE_SIZE, ...(pageParam === undefined ? {} : { cursor: pageParam }) }, { signal }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (page) => page.nextCursor,
  });
  useDocumentTitle(t('labs.title'));

  const items = labs.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-col gap-1">
          <h1 className="text-xl font-semibold">{t('labs.title')}</h1>
          <p className="text-muted-foreground">{t('labs.intro')}</p>
        </div>
        {canSetUp ? (
          <Button asChild variant="secondary">
            <Link to="/labs/new">{t('nav.setUp')}</Link>
          </Button>
        ) : null}
      </header>
      {labs.isError ? (
        <ProblemAlert problem={labs.error} onRetry={() => void labs.refetch()} />
      ) : labs.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : items.length === 0 ? (
        <p className="text-muted-foreground">{t('labs.empty')}</p>
      ) : (
        <>
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('labs.lab')}</TableHeader>
                <TableHeader>{t('labs.slug')}</TableHeader>
                <TableHeader>{t('labs.plan')}</TableHeader>
                <TableHeader>{t('labs.renewsOn')}</TableHeader>
                <TableHeader>{t('labs.status')}</TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {items.map((lab) => (
                <TableRow key={lab.id}>
                  <TableCell>
                    <Link
                      to="/labs/$labId"
                      params={{ labId: lab.id }}
                      className="font-medium text-primary underline-offset-4 hover:underline"
                    >
                      {lab.displayName}
                    </Link>
                  </TableCell>
                  <TableCell className="font-mono text-sm">{lab.slug}</TableCell>
                  <TableCell>
                    {lab.plan === undefined
                      ? t('labs.noPlan')
                      : t('labs.planVersion', { plan: lab.plan.plan, version: lab.plan.version })}
                  </TableCell>
                  <TableCell>{lab.plan === undefined ? null : formatDate(lab.plan.renewsOn)}</TableCell>
                  <TableCell>
                    <Badge tone={lab.status === 'active' ? 'success' : 'warning'}>
                      {t(`labs.statuses.${lab.status}`)}
                    </Badge>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          {labs.hasNextPage ? (
            <Button
              variant="secondary"
              className="w-fit"
              disabled={labs.isFetchingNextPage}
              onClick={() => void labs.fetchNextPage()}
            >
              {t('common:actions.showMore')}
            </Button>
          ) : null}
        </>
      )}
    </div>
  );
}
