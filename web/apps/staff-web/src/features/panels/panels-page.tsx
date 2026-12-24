import { useListPanels } from '@labos/api-client/catalog';
import { Button } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { TESTS_FEATURE } from '../catalogue/permissions';
import { TestSetList } from '../test-sets/test-set-views';
import { PanelPermissions } from './permissions';

export function PanelsPage() {
  const { t } = useTranslation('catalog');
  useDocumentTitle(t('panels.title'));
  return (
    <ScreenAccess feature={TESTS_FEATURE} readable permission={PanelPermissions.view}>
      <PanelList />
    </ScreenAccess>
  );
}

/** The lab's panels by code, each with its tests (ADR-113). */
function PanelList() {
  const { t } = useTranslation('catalog');
  const canManage = useCan(PanelPermissions.manage);
  const panels = useListPanels();
  return (
    <TestSetList
      kind="panel"
      items={panels.data?.items}
      error={panels.error}
      onRetry={() => void panels.refetch()}
      newLink={
        canManage ? (
          <Button asChild variant="secondary">
            <Link to="/panels/new">{t('panels.new')}</Link>
          </Button>
        ) : null
      }
      linkTo={(item) => (
        <Link to="/panels/$panelId" params={{ panelId: item.id }} className="underline-offset-4 hover:underline">
          {item.code}
        </Link>
      )}
    />
  );
}
