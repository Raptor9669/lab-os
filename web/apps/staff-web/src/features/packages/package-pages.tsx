import { newIdempotencyKey } from '@labos/api-client';
import {
  getGetPackageQueryKey,
  getListPackagesQueryKey,
  type Package,
  useChangePackage,
  useCreatePackage,
  useGetPackage,
} from '@labos/api-client/catalog';
import { useOutcome } from '@labos/api-client/outcomes';
import { useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate, useParams, useRouterState } from '@tanstack/react-router';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { TESTS_FEATURE } from '../catalogue/permissions';
import { TestSetForm } from '../test-sets/test-set-form';
import { TestSetDetail } from '../test-sets/test-set-views';
import { PackagePermissions } from './permissions';

/** The lab admin makes a package; its prices are set on the rate cards. */
export function NewPackagePage() {
  const { t } = useTranslation('catalog');
  useDocumentTitle(t('packageForm.newTitle'));
  return (
    <ScreenAccess feature={TESTS_FEATURE} permission={PackagePermissions.manage}>
      <div className="flex flex-col gap-6">
        <BackToPackages />
        <NewPackage />
      </div>
    </ScreenAccess>
  );
}

/** One key covers the form, so a retry never makes the package twice. */
function NewPackage() {
  const navigate = useNavigate();
  const keep = useKeepPackage();
  const [idempotencyKey] = useState(newIdempotencyKey);
  const create = useCreatePackage({
    mutation: {
      onSuccess: (saved) => {
        keep(saved);
        void navigate({ to: '/packages/$packageId', params: { packageId: saved.id }, state: { packageMade: true } });
      },
    },
  });
  return (
    <TestSetForm
      kind="package"
      saving={create.isPending}
      error={create.error}
      onCreate={(data) => {
        create.mutate({ data, headers: { 'Idempotency-Key': idempotencyKey } });
      }}
      onCancel={() => void navigate({ to: '/packages' })}
    />
  );
}

export function PackagePage() {
  return (
    <ScreenAccess feature={TESTS_FEATURE} permission={PackagePermissions.view}>
      <div className="flex flex-col gap-6">
        <BackToPackages />
        <PackageDetail />
      </div>
    </ScreenAccess>
  );
}

function PackageDetail() {
  const { t } = useTranslation(['catalog', 'common']);
  const { packageId } = useParams({ from: '/packages/$packageId' });
  const canManage = useCan(PackagePermissions.manage);
  const pkg = useGetPackage(packageId);
  const [changing, setChanging] = useState(false);
  const made = useRouterState({ select: (state) => state.location.state.packageMade === true });
  const [notice, setNotice] = useOutcome();
  useDocumentTitle(pkg.data?.name ?? t('packages.title'));

  if (pkg.isError) return <ProblemAlert problem={pkg.error} onRetry={() => void pkg.refetch()} />;
  if (pkg.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  return (
    <TestSetDetail
      kind="package"
      set={pkg.data}
      onChange={
        canManage && !changing
          ? () => {
              setChanging(true);
              setNotice(undefined);
            }
          : undefined
      }
      form={
        changing ? (
          <ChangePackage
            pkg={pkg.data}
            onDone={(saved) => {
              setChanging(false);
              if (saved !== undefined) setNotice(t('packageForm.saved', { code: saved.code }));
            }}
          />
        ) : null
      }
      notice={notice ?? (made ? t('packages.made', { code: pkg.data.code }) : undefined)}
    />
  );
}

/** Changes [pkg] at the version it was opened at, then says what was saved; nothing when it was closed. */
function ChangePackage({ pkg, onDone }: { pkg: Package; onDone: (saved?: Package) => void }) {
  const keep = useKeepPackage();
  const change = useChangePackage({
    mutation: {
      onSuccess: (saved) => {
        keep(saved);
        onDone(saved);
      },
    },
  });
  return (
    <TestSetForm
      kind="package"
      set={pkg}
      saving={change.isPending}
      error={change.error}
      onChange={(data) => {
        change.mutate({ packageId: pkg.id, data, headers: { 'If-Match': `"${String(pkg.version)}"` } });
      }}
      onCancel={() => {
        onDone();
      }}
    />
  );
}

/** Keeps a saved package for its page, and has the list read again. */
function useKeepPackage() {
  const queryClient = useQueryClient();
  return (saved: Package) => {
    queryClient.setQueryData(getGetPackageQueryKey(saved.id), saved);
    void queryClient.invalidateQueries({ queryKey: getListPackagesQueryKey() });
  };
}

function BackToPackages() {
  const { t } = useTranslation('catalog');
  return (
    <Link to="/packages" className="w-fit text-sm text-muted-foreground underline-offset-4 hover:underline">
      {t('packages.back')}
    </Link>
  );
}
