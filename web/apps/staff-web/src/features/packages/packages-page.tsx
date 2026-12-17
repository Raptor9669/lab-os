import { useListPackages } from '@labos/api-client/catalog';
import { Badge, Button, Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { TESTS_FEATURE } from '../catalogue/permissions';
import { PackagePermissions } from './permissions';

export function PackagesPage() {
  const { t } = useTranslation('catalog');
  useDocumentTitle(t('packages.title'));
  return (
    <ScreenAccess feature={TESTS_FEATURE} permission={PackagePermissions.view}>
      <PackageList />
    </ScreenAccess>
  );
}

/** The lab's packages by code, each with its tests; their prices are on the rate cards (ADR-052). */
function PackageList() {
  const { t } = useTranslation(['catalog', 'common']);
  const canManage = useCan(PackagePermissions.manage);
  const packages = useListPackages();

  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex max-w-3xl flex-col gap-1">
          <h1 className="text-xl font-semibold">{t('packages.title')}</h1>
          <p className="text-muted-foreground">{t('packages.intro')}</p>
        </div>
        {canManage ? (
          <Button asChild variant="secondary">
            <Link to="/packages/new">{t('packages.new')}</Link>
          </Button>
        ) : null}
      </header>
      {packages.isError ? (
        <ProblemAlert problem={packages.error} onRetry={() => void packages.refetch()} />
      ) : packages.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : packages.data.items.length === 0 ? (
        <p className="text-muted-foreground">{t('packages.empty')}</p>
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('packages.columns.code')}</TableHeader>
              <TableHeader>{t('packages.columns.name')}</TableHeader>
              <TableHeader>{t('packages.columns.tests')}</TableHeader>
              <TableHeader>{t('packages.columns.status')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {packages.data.items.map((item) => (
              <TableRow key={item.id}>
                <TableCell className="font-medium">
                  <Link
                    to="/packages/$packageId"
                    params={{ packageId: item.id }}
                    className="underline-offset-4 hover:underline"
                  >
                    {item.code}
                  </Link>
                </TableCell>
                <TableCell>{item.name}</TableCell>
                <TableCell>{item.tests.map((test) => test.code).join(', ')}</TableCell>
                <TableCell>
                  <PackageStatusBadge orderable={item.orderable} retired={item.status === 'retired'} />
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </div>
  );
}

/** In use, retired, or active but not orderable because a test lost its approved version. */
export function PackageStatusBadge({ orderable, retired }: { orderable: boolean; retired: boolean }) {
  const { t } = useTranslation('catalog');
  if (retired) return <Badge tone="neutral">{t('packages.status.retired')}</Badge>;
  return orderable ? (
    <Badge tone="success">{t('packages.status.active')}</Badge>
  ) : (
    <Badge tone="warning">{t('packages.status.notOrderable')}</Badge>
  );
}
