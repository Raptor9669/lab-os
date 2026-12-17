import { getGetPackageQueryKey, getListPackagesQueryKey, useGetPackage } from '@labos/api-client/catalog';
import { Alert, Button, Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate, useParams, useRouterState } from '@tanstack/react-router';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { TESTS_FEATURE } from '../catalogue/permissions';
import { PackageForm } from './package-form';
import { PackageStatusBadge } from './packages-page';
import { PackagePermissions } from './permissions';

/** The lab admin makes a package; its prices are set on the rate cards. */
export function NewPackagePage() {
  const { t } = useTranslation('catalog');
  useDocumentTitle(t('packageForm.newTitle'));
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  return (
    <ScreenAccess feature={TESTS_FEATURE} permission={PackagePermissions.manage}>
      <div className="flex flex-col gap-6">
        <BackToPackages />
        <PackageForm
          onSaved={(saved) => {
            queryClient.setQueryData(getGetPackageQueryKey(saved.id), saved);
            void queryClient.invalidateQueries({ queryKey: getListPackagesQueryKey() });
            void navigate({
              to: '/packages/$packageId',
              params: { packageId: saved.id },
              state: { packageMade: true },
            });
          }}
          onCancel={() => void navigate({ to: '/packages' })}
        />
      </div>
    </ScreenAccess>
  );
}

export function PackagePage() {
  return (
    <ScreenAccess feature={TESTS_FEATURE} permission={PackagePermissions.view}>
      <PackageDetail />
    </ScreenAccess>
  );
}

/** A package's tests, each at its active version, and the admin's changes to it. */
function PackageDetail() {
  const { t } = useTranslation(['catalog', 'common']);
  const { packageId } = useParams({ from: '/packages/$packageId' });
  const canManage = useCan(PackagePermissions.manage);
  const queryClient = useQueryClient();
  const pkg = useGetPackage(packageId);
  const [changing, setChanging] = useState(false);
  const made = useRouterState({ select: (state) => state.location.state.packageMade === true });
  const [notice, setNotice] = useState<string>();
  useDocumentTitle(pkg.data?.name ?? t('packages.title'));

  if (pkg.isError) return <ProblemAlert problem={pkg.error} onRetry={() => void pkg.refetch()} />;
  if (pkg.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  const details = pkg.data;

  return (
    <div className="flex flex-col gap-6">
      <BackToPackages />
      <header className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex max-w-3xl flex-col gap-1">
          <h1 className="flex items-center gap-3 text-xl font-semibold">
            {details.name}
            <PackageStatusBadge orderable={details.orderable} retired={details.status === 'retired'} />
          </h1>
          <p className="font-mono text-muted-foreground">{details.code}</p>
        </div>
        {canManage && !changing ? (
          <Button
            variant="secondary"
            onClick={() => {
              setChanging(true);
              setNotice(undefined);
            }}
          >
            {t('packages.change')}
          </Button>
        ) : null}
      </header>
      {changing ? (
        <PackageForm
          pkg={details}
          onSaved={(saved) => {
            queryClient.setQueryData(getGetPackageQueryKey(saved.id), saved);
            void queryClient.invalidateQueries({ queryKey: getListPackagesQueryKey() });
            setChanging(false);
            setNotice(t('packageForm.saved', { code: saved.code }));
          }}
          onCancel={() => {
            setChanging(false);
          }}
        />
      ) : null}
      {notice === undefined && made ? <Alert tone="success">{t('packages.made', { code: details.code })}</Alert> : null}
      {notice === undefined ? null : <Alert tone="success">{notice}</Alert>}
      <p className="max-w-prose text-sm text-muted-foreground">{t('packages.pricesOnCards')}</p>
      <Table>
        <TableHead>
          <tr>
            <TableHeader>{t('packages.columns.code')}</TableHeader>
            <TableHeader>{t('packages.columns.test')}</TableHeader>
          </tr>
        </TableHead>
        <TableBody>
          {details.tests.map((test) => (
            <TableRow key={test.testId}>
              <TableCell className="font-medium">{test.code}</TableCell>
              <TableCell>
                {test.name ?? <span className="text-warning">{t('packages.noActiveVersion')}</span>}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </div>
  );
}

function BackToPackages() {
  const { t } = useTranslation('catalog');
  return (
    <Link to="/packages" className="w-fit text-sm text-muted-foreground underline-offset-4 hover:underline">
      {t('packages.back')}
    </Link>
  );
}
