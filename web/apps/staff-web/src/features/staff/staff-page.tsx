import { getListStaffQueryKey, listStaff, type RoleGrant, type Site, useListSites } from '@labos/api-client/platform';
import { Badge, Button, Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { useInfiniteQuery } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan, useSession } from '../../app/session';
import { StaffPermissions } from './permissions';
import { grantsOf, keysOf } from './roles';
import { EndingRegistrations } from './staff-registrations-page';

const PAGE_SIZE = 50;

export function StaffPage() {
  return (
    <ScreenAccess permission={StaffPermissions.view}>
      <Staff />
    </ScreenAccess>
  );
}

/** Everyone on the lab's staff, by name, a page at a time, with what each may do (guide §22.3). */
function Staff() {
  const { t } = useTranslation(['platform', 'common']);
  const session = useSession();
  const canManage = useCan(StaffPermissions.manage);
  const sites = useListSites();
  const staff = useInfiniteQuery({
    queryKey: getListStaffQueryKey({ limit: PAGE_SIZE }),
    queryFn: ({ pageParam, signal }) =>
      listStaff({ limit: PAGE_SIZE, ...(pageParam === undefined ? {} : { cursor: pageParam }) }, { signal }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (page) => page.nextCursor,
  });
  useDocumentTitle(t('staff.title'));

  const items = staff.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex max-w-3xl flex-col gap-1">
          <h1 className="text-xl font-semibold">{t('staff.title')}</h1>
          <p className="text-muted-foreground">{t('staff.intro')}</p>
        </div>
        <div className="flex flex-wrap gap-2">
          <Button asChild variant="ghost">
            <Link to="/staff/registrations">{t('registrations.title')}</Link>
          </Button>
          {canManage ? (
            <Button asChild variant="secondary">
              <Link to="/staff/new">{t('staff.add')}</Link>
            </Button>
          ) : null}
        </div>
      </header>
      <EndingRegistrations />
      {staff.isError ? (
        <ProblemAlert problem={staff.error} onRetry={() => void staff.refetch()} />
      ) : staff.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : items.length === 0 ? (
        <p className="text-muted-foreground">{t('staff.empty')}</p>
      ) : (
        <>
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('staff.name')}</TableHeader>
                <TableHeader>{t('staff.email')}</TableHeader>
                <TableHeader>{t('staff.roles')}</TableHeader>
                <TableHeader>{t('staff.status')}</TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {items.map((member) => (
                <TableRow key={member.id}>
                  <TableCell>
                    <Link
                      to="/staff/$userId"
                      params={{ userId: member.id }}
                      className="font-medium text-primary underline-offset-4 hover:underline"
                    >
                      {member.displayName}
                    </Link>
                    {member.id === session.tenant.userId ? (
                      <span className="ml-2 text-sm text-muted-foreground">({t('staff.you')})</span>
                    ) : null}
                  </TableCell>
                  <TableCell>{member.email}</TableCell>
                  <TableCell>
                    <RoleList roles={member.roles} sites={sites.data?.items ?? []} />
                  </TableCell>
                  <TableCell>
                    <Badge tone={member.status === 'active' ? 'success' : 'neutral'}>
                      {t(`staff.statuses.${member.status}`)}
                    </Badge>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          {staff.hasNextPage ? (
            <Button
              variant="secondary"
              className="w-fit"
              disabled={staff.isFetchingNextPage}
              onClick={() => void staff.fetchNextPage()}
            >
              {t('common:actions.showMore')}
            </Button>
          ) : null}
        </>
      )}
    </div>
  );
}

/** The roles, each with its site's code when it is for one site only. */
export function RoleList({ roles, sites }: { roles: readonly RoleGrant[]; sites: readonly Site[] }) {
  const { t } = useTranslation('platform');
  return (
    <span>
      {grantsOf(keysOf(roles))
        .map((grant) => {
          const role = t(`roles.${grant.role}.name`);
          if (grant.siteId === undefined) return role;
          const site = sites.find((candidate) => candidate.id === grant.siteId);
          return t('staff.roleAtSite', { role, site: site?.code ?? '…' });
        })
        .join(', ')}
    </span>
  );
}
