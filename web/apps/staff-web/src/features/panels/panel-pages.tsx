import { newIdempotencyKey } from '@labos/api-client';
import {
  getGetPanelQueryKey,
  getListPanelsQueryKey,
  type Panel,
  useChangePanel,
  useCreatePanel,
  useGetPanel,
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
import { PanelPermissions } from './permissions';

/** The lab admin makes a panel, whose name heads its tests on the report. */
export function NewPanelPage() {
  const { t } = useTranslation('catalog');
  useDocumentTitle(t('panelForm.newTitle'));
  return (
    <ScreenAccess feature={TESTS_FEATURE} permission={PanelPermissions.manage}>
      <div className="flex flex-col gap-6">
        <BackToPanels />
        <NewPanel />
      </div>
    </ScreenAccess>
  );
}

/** One key covers the form, so a retry never makes the panel twice. */
function NewPanel() {
  const navigate = useNavigate();
  const keep = useKeepPanel();
  const [idempotencyKey] = useState(newIdempotencyKey);
  const create = useCreatePanel({
    mutation: {
      onSuccess: (saved) => {
        keep(saved);
        void navigate({ to: '/panels/$panelId', params: { panelId: saved.id }, state: { panelMade: true } });
      },
    },
  });
  return (
    <TestSetForm
      kind="panel"
      saving={create.isPending}
      error={create.error}
      onCreate={(data) => {
        create.mutate({ data, headers: { 'Idempotency-Key': idempotencyKey } });
      }}
      onCancel={() => void navigate({ to: '/panels' })}
    />
  );
}

export function PanelPage() {
  return (
    <ScreenAccess feature={TESTS_FEATURE} permission={PanelPermissions.view}>
      <div className="flex flex-col gap-6">
        <BackToPanels />
        <PanelDetail />
      </div>
    </ScreenAccess>
  );
}

function PanelDetail() {
  const { t } = useTranslation(['catalog', 'common']);
  const { panelId } = useParams({ from: '/panels/$panelId' });
  const canManage = useCan(PanelPermissions.manage);
  const panel = useGetPanel(panelId);
  const [changing, setChanging] = useState(false);
  const made = useRouterState({ select: (state) => state.location.state.panelMade === true });
  const [notice, setNotice] = useOutcome();
  useDocumentTitle(panel.data?.name ?? t('panels.title'));

  if (panel.isError) return <ProblemAlert problem={panel.error} onRetry={() => void panel.refetch()} />;
  if (panel.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  return (
    <TestSetDetail
      kind="panel"
      set={panel.data}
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
          <ChangePanel
            panel={panel.data}
            onDone={(saved) => {
              setChanging(false);
              if (saved !== undefined) setNotice(t('panelForm.saved', { code: saved.code }));
            }}
          />
        ) : null
      }
      notice={notice ?? (made ? t('panels.made', { code: panel.data.code }) : undefined)}
    />
  );
}

/** Changes [panel] at the version it was opened at, then says what was saved; nothing when it was closed. */
function ChangePanel({ panel, onDone }: { panel: Panel; onDone: (saved?: Panel) => void }) {
  const keep = useKeepPanel();
  const change = useChangePanel({
    mutation: {
      onSuccess: (saved) => {
        keep(saved);
        onDone(saved);
      },
    },
  });
  return (
    <TestSetForm
      kind="panel"
      set={panel}
      saving={change.isPending}
      error={change.error}
      onChange={(data) => {
        change.mutate({ panelId: panel.id, data, headers: { 'If-Match': `"${String(panel.version)}"` } });
      }}
      onCancel={() => {
        onDone();
      }}
    />
  );
}

/** Keeps a saved panel for its page, and has the list read again. */
function useKeepPanel() {
  const queryClient = useQueryClient();
  return (saved: Panel) => {
    queryClient.setQueryData(getGetPanelQueryKey(saved.id), saved);
    void queryClient.invalidateQueries({ queryKey: getListPanelsQueryKey() });
  };
}

function BackToPanels() {
  const { t } = useTranslation('catalog');
  return (
    <Link to="/panels" className="w-fit text-sm text-muted-foreground underline-offset-4 hover:underline">
      {t('panels.back')}
    </Link>
  );
}
