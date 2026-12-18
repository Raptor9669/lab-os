import { ApiProblem } from '@labos/api-client';
import {
  getGetReportSettingsQueryKey,
  type ReportSettings,
  useChangeReportSettings,
  useGetReportSettings,
} from '@labos/api-client/reporting';
import { Alert, Button, Card, CardContent, CardHeader, ChoiceGroup } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { REPORTS_FEATURE, ReportPermissions } from './permissions';

/** How many earlier results a report can show (contract: ReportSettingsChange). */
const EARLIER_CHOICES = ['0', '1', '2', '3'] as const;
const PRECONDITION_FAILED = 412;

export function ReportSettingsPage() {
  const { t } = useTranslation('reporting');
  useDocumentTitle(t('reportSettings.title'));
  return (
    <ScreenAccess feature={REPORTS_FEATURE} permission={ReportPermissions.configure}>
      <Settings />
    </ScreenAccess>
  );
}

function Settings() {
  const { t } = useTranslation(['reporting', 'common']);
  const settings = useGetReportSettings();
  if (settings.isError) return <ProblemAlert problem={settings.error} onRetry={() => void settings.refetch()} />;
  if (settings.isPending)
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  return <SettingsForm settings={settings.data} onStale={() => void settings.refetch()} />;
}

/**
 * How the lab's reports print: for now, how many of the patient's earlier results of each test a
 * report shows beside the current one, a cumulative report (ADR-075).
 */
function SettingsForm({ settings, onStale }: { settings: ReportSettings; onStale: () => void }) {
  const { t } = useTranslation('reporting');
  const id = useId();
  const queryClient = useQueryClient();
  const [earlier, setEarlier] = useState(String(settings.earlierResults));
  const [saved, setSaved] = useState(false);
  const save = useChangeReportSettings({
    mutation: {
      onSuccess: (updated) => {
        queryClient.setQueryData(getGetReportSettingsQueryKey(), updated);
        setSaved(true);
      },
      onError: (error) => {
        if (error instanceof ApiProblem && error.status === PRECONDITION_FAILED) onStale();
      },
    },
  });

  return (
    <Card aria-labelledby={`${id}-title`} className="max-w-3xl">
      <CardHeader className="flex flex-col gap-1">
        <h1 id={`${id}-title`} className="text-xl font-semibold">
          {t('reportSettings.title')}
        </h1>
        <p className="max-w-prose text-muted-foreground">{t('reportSettings.intro')}</p>
      </CardHeader>
      <CardContent>
        <form
          noValidate
          className="flex flex-col gap-5"
          onSubmit={(event) => {
            event.preventDefault();
            setSaved(false);
            save.mutate({
              data: { earlierResults: Number(earlier) },
              headers: { 'If-Match': `"${String(settings.version)}"` },
            });
          }}
        >
          {saved ? <Alert tone="success">{t('reportSettings.saved')}</Alert> : null}
          {save.error === null ? null : <ProblemAlert problem={save.error} />}
          <div className="flex flex-col gap-1">
            <ChoiceGroup
              name={`${id}-earlier`}
              legend={t('reportSettings.earlier')}
              choices={EARLIER_CHOICES.map((count) => ({
                value: count,
                label:
                  count === '0'
                    ? t('reportSettings.earlierNone')
                    : t('reportSettings.earlierCount', { count: Number(count) }),
              }))}
              value={earlier}
              onChange={setEarlier}
            />
            <p className="max-w-prose text-sm text-muted-foreground">{t('reportSettings.earlierHint')}</p>
          </div>
          <Button type="submit" className="w-fit" disabled={save.isPending}>
            {save.isPending ? t('reportSettings.saving') : t('reportSettings.save')}
          </Button>
        </form>
      </CardContent>
    </Card>
  );
}
