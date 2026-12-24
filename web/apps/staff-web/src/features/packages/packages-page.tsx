import { useListPackages } from '@labos/api-client/catalog';
import { Button } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { TESTS_FEATURE } from '../catalogue/permissions';
import { TestSetList } from '../test-sets/test-set-views';
import { PackagePermissions } from './permissions';

export function PackagesPage() {
  const { t } = useTranslation('catalog');
  useDocumentTitle(t('packages.title'));
  return (
    <ScreenAccess feature={TESTS_FEATURE} readable permission={PackagePermissions.view}>
      <PackageList />
    </ScreenAccess>
  );
}

/** The lab's packages by code, each with its tests; their prices are on the rate cards (ADR-052). */
function PackageList() {
  const { t } = useTranslation('catalog');
  const canManage = useCan(PackagePermissions.manage);
  const packages = useListPackages();
  return (
    <TestSetList
      kind="package"
      items={packages.data?.items}
      error={packages.error}
      onRetry={() => void packages.refetch()}
      newLink={
        canManage ? (
          <Button asChild variant="secondary">
            <Link to="/packages/new">{t('packages.new')}</Link>
          </Button>
        ) : null
      }
      linkTo={(item) => (
        <Link to="/packages/$packageId" params={{ packageId: item.id }} className="underline-offset-4 hover:underline">
          {item.code}
        </Link>
      )}
    />
  );
}
