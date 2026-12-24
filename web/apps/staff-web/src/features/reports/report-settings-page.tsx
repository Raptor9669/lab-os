import { ApiProblem } from '@labos/api-client';
import {
  DepartmentLayout,
  getGetReportSettingsQueryKey,
  type ReportSettings,
  useChangeReportSettings,
  useGetReportSettings,
} from '@labos/api-client/reporting';
import { Alert, Button, Card, CardContent, CardHeader, ChoiceGroup, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { REPORTS_FEATURE, ReportPermissions } from './permissions';
import { AppearanceFields, appearanceOf, draftOf, LogoAndSample } from './report-appearance';

/** How many earlier results a report can show (contract: ReportSettingsChange). */
const EARLIER_CHOICES = ['0', '1', '2', '3'] as const;
const PRECONDITION_FAILED = 412;
const LAYOUTS = Object.values(DepartmentLayout);
const LAYOUT_LABELS = {
  together: 'reportSettings.layoutTogether',
  headed: 'reportSettings.layoutHeaded',
  'own-page': 'reportSettings.layoutOwnPage',
} as const satisfies Record<DepartmentLayout, string>;
/** The room a letterhead may take, in millimetres (contract: Letterhead). */
const TOP_MM = { min: 20, max: 120 } as const;
const BOTTOM_MM = { min: 15, max: 60 } as const;

/** A whole number of millimetres within [range], or undefined. */
function millimetres(typed: string, range: { min: number; max: number }): number | undefined {
  if (!/^\d+$/.test(typed.trim())) return undefined;
  const value = Number(typed);
  return value >= range.min && value <= range.max ? value : undefined;
}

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
  const onStale = () => void settings.refetch();
  return (
    <div className="flex flex-col gap-6">
      <SettingsForm settings={settings.data} onStale={onStale} />
      <LogoAndSample settings={settings.data} onStale={onStale} />
    </div>
  );
}

/**
 * How the lab's reports print: how many of the patient's earlier results of each test a report
 * shows beside the current one, a cumulative report (ADR-075), and the room the lab's pre-printed
 * letterhead takes, when it has some (ADR-077), whether tests print by department (ADR-078), and
 * how reports look (ADR-155).
 */
function SettingsForm({ settings, onStale }: { settings: ReportSettings; onStale: () => void }) {
  const { t } = useTranslation('reporting');
  const id = useId();
  const queryClient = useQueryClient();
  const [earlier, setEarlier] = useState(String(settings.earlierResults));
  const [layout, setLayout] = useState<string>(settings.departments ?? DepartmentLayout.together);
  const [paper, setPaper] = useState(settings.letterhead === undefined ? 'plain' : 'letterhead');
  const [top, setTop] = useState(String(settings.letterhead?.topMm ?? ''));
  const [bottom, setBottom] = useState(String(settings.letterhead?.bottomMm ?? ''));
  const [appearance, setAppearance] = useState(() => draftOf(settings.appearance));
  const [invalid, setInvalid] = useState({ top: false, bottom: false });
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
            const topMm = millimetres(top, TOP_MM);
            const bottomMm = millimetres(bottom, BOTTOM_MM);
            const onLetterhead = paper === 'letterhead';
            const wrong = { top: onLetterhead && topMm === undefined, bottom: onLetterhead && bottomMm === undefined };
            setInvalid(wrong);
            if (wrong.top || wrong.bottom) return;
            save.mutate({
              data: {
                earlierResults: Number(earlier),
                departments: LAYOUTS.find((value) => value === layout) ?? DepartmentLayout.together,
                appearance: appearanceOf(appearance),
                ...(onLetterhead && topMm !== undefined && bottomMm !== undefined
                  ? { letterhead: { topMm, bottomMm } }
                  : {}),
              },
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
          <div className="flex flex-col gap-1">
            <ChoiceGroup
              name={`${id}-layout`}
              legend={t('reportSettings.layout')}
              choices={LAYOUTS.map((value) => ({ value, label: t(LAYOUT_LABELS[value]) }))}
              value={layout}
              onChange={setLayout}
            />
            <p className="max-w-prose text-sm text-muted-foreground">{t('reportSettings.layoutHint')}</p>
          </div>
          <div className="flex flex-col gap-3">
            <ChoiceGroup
              name={`${id}-paper`}
              legend={t('reportSettings.paper')}
              choices={[
                { value: 'plain', label: t('reportSettings.paperPlain') },
                { value: 'letterhead', label: t('reportSettings.paperLetterhead') },
              ]}
              value={paper}
              onChange={setPaper}
            />
            <p className="max-w-prose text-sm text-muted-foreground">{t('reportSettings.paperHint')}</p>
            {paper === 'letterhead' ? (
              <div className="flex flex-wrap gap-4">
                <Field
                  id={`${id}-top`}
                  label={t('reportSettings.topMm')}
                  hint={t('reportSettings.mmRange', TOP_MM)}
                  error={invalid.top ? t('reportSettings.mmInvalid', TOP_MM) : undefined}
                  required
                >
                  {(control) => (
                    <Input
                      {...control}
                      inputMode="numeric"
                      className="max-w-24"
                      value={top}
                      onChange={(event) => {
                        setTop(event.target.value);
                      }}
                    />
                  )}
                </Field>
                <Field
                  id={`${id}-bottom`}
                  label={t('reportSettings.bottomMm')}
                  hint={t('reportSettings.mmRange', BOTTOM_MM)}
                  error={invalid.bottom ? t('reportSettings.mmInvalid', BOTTOM_MM) : undefined}
                  required
                >
                  {(control) => (
                    <Input
                      {...control}
                      inputMode="numeric"
                      className="max-w-24"
                      value={bottom}
                      onChange={(event) => {
                        setBottom(event.target.value);
                      }}
                    />
                  )}
                </Field>
              </div>
            ) : null}
          </div>
          <AppearanceFields draft={appearance} onChange={setAppearance} />
          <Button type="submit" className="w-fit" disabled={save.isPending}>
            {save.isPending ? t('reportSettings.saving') : t('reportSettings.save')}
          </Button>
        </form>
      </CardContent>
    </Card>
  );
}
