import { ApiProblem } from '@labos/api-client';
import {
  type DeliverySettings,
  getGetDeliverySettingsQueryKey,
  useChangeDeliverySettings,
  useGetDeliverySettings,
} from '@labos/api-client/reporting';
import { Alert, Button, Card, CardContent, CardHeader, ChoiceGroup, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { REPORTS_FEATURE, ReportPermissions } from './permissions';

const MIN_DAYS = 1;
const MAX_DAYS = 90;
const PRECONDITION_FAILED = 412;

export function DeliverySettingsPage() {
  const { t } = useTranslation('reporting');
  useDocumentTitle(t('deliverySettings.title'));
  return (
    <ScreenAccess feature={REPORTS_FEATURE} permission={ReportPermissions.configureDelivery}>
      <Settings />
    </ScreenAccess>
  );
}

function Settings() {
  const { t } = useTranslation(['reporting', 'common']);
  const settings = useGetDeliverySettings();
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
 * How the lab sends its signed reports (ADR-050): on their own once signed, to patients who agreed to
 * reports by WhatsApp or SMS, for how many days a report's link opens, whether a report waits for
 * its bill to be paid (ADR-072), the hours in which a routine one waits (ADR-151), and whether the
 * link shows the results on its page too (ADR-158).
 */
function SettingsForm({ settings, onStale }: { settings: DeliverySettings; onStale: () => void }) {
  const { t } = useTranslation('reporting');
  const id = useId();
  const queryClient = useQueryClient();
  const [automatic, setAutomatic] = useState(settings.automatic ? 'on' : 'off');
  const [days, setDays] = useState(String(settings.linkDays));
  const [hold, setHold] = useState(settings.holdForDues === true ? 'on' : 'off');
  const [quiet, setQuiet] = useState(settings.quietHours === undefined ? 'off' : 'on');
  const [quietFrom, setQuietFrom] = useState(settings.quietHours?.from ?? '22:00');
  const [quietUntil, setQuietUntil] = useState(settings.quietHours?.until ?? '07:00');
  const [results, setResults] = useState(settings.resultsOnPage === true ? 'on' : 'off');
  const [quietInvalid, setQuietInvalid] = useState(false);
  const [invalid, setInvalid] = useState(false);
  const [saved, setSaved] = useState(false);
  const save = useChangeDeliverySettings({
    mutation: {
      onSuccess: (updated) => {
        queryClient.setQueryData(getGetDeliverySettingsQueryKey(), updated);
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
          {t('deliverySettings.title')}
        </h1>
        <p className="max-w-prose text-muted-foreground">{t('deliverySettings.intro')}</p>
      </CardHeader>
      <CardContent>
        <form
          noValidate
          className="flex flex-col gap-5"
          onSubmit={(event) => {
            event.preventDefault();
            setSaved(false);
            const linkDays = Number(days);
            const valid = /^\d+$/.test(days.trim()) && linkDays >= MIN_DAYS && linkDays <= MAX_DAYS;
            const hours = quiet === 'on' ? { from: quietFrom, until: quietUntil } : undefined;
            const validHours =
              hours === undefined || (hours.from !== '' && hours.until !== '' && hours.from !== hours.until);
            setInvalid(!valid);
            setQuietInvalid(!validHours);
            if (!valid || !validHours) return;
            save.mutate({
              data: {
                automatic: automatic === 'on',
                linkDays,
                holdForDues: hold === 'on',
                resultsOnPage: results === 'on',
                ...(hours === undefined ? {} : { quietHours: hours }),
              },
              headers: { 'If-Match': `"${String(settings.version)}"` },
            });
          }}
        >
          {saved ? <Alert tone="success">{t('deliverySettings.saved')}</Alert> : null}
          {save.error === null ? null : <ProblemAlert problem={save.error} />}
          <ChoiceGroup
            name={`${id}-automatic`}
            legend={t('deliverySettings.automatic')}
            choices={[
              { value: 'on', label: t('deliverySettings.automaticOn') },
              { value: 'off', label: t('deliverySettings.automaticOff') },
            ]}
            value={automatic}
            onChange={setAutomatic}
          />
          <div className="flex flex-col gap-1">
            <ChoiceGroup
              name={`${id}-hold`}
              legend={t('deliverySettings.holdForDues')}
              choices={[
                { value: 'on', label: t('deliverySettings.holdForDuesOn') },
                { value: 'off', label: t('deliverySettings.holdForDuesOff') },
              ]}
              value={hold}
              onChange={setHold}
            />
            <p className="text-sm text-muted-foreground">{t('deliverySettings.holdForDuesHint')}</p>
          </div>
          <div className="flex flex-col gap-3">
            <ChoiceGroup
              name={`${id}-quiet`}
              legend={t('deliverySettings.quiet')}
              choices={[
                { value: 'off', label: t('deliverySettings.quietOff') },
                { value: 'on', label: t('deliverySettings.quietOn') },
              ]}
              value={quiet}
              onChange={setQuiet}
            />
            <p className="text-sm text-muted-foreground">{t('deliverySettings.quietHint')}</p>
            {quiet === 'on' ? (
              <div className="flex flex-wrap gap-4">
                <Field id={`${id}-quiet-from`} label={t('deliverySettings.quietFrom')} required>
                  {(control) => (
                    <Input
                      {...control}
                      type="time"
                      value={quietFrom}
                      onChange={(event) => {
                        setQuietFrom(event.target.value);
                      }}
                    />
                  )}
                </Field>
                <Field
                  id={`${id}-quiet-until`}
                  label={t('deliverySettings.quietUntil')}
                  error={quietInvalid ? t('deliverySettings.quietInvalid') : undefined}
                  required
                >
                  {(control) => (
                    <Input
                      {...control}
                      type="time"
                      value={quietUntil}
                      onChange={(event) => {
                        setQuietUntil(event.target.value);
                      }}
                    />
                  )}
                </Field>
              </div>
            ) : null}
          </div>
          <div className="flex flex-col gap-1">
            <ChoiceGroup
              name={`${id}-results`}
              legend={t('deliverySettings.results')}
              choices={[
                { value: 'off', label: t('deliverySettings.resultsOff') },
                { value: 'on', label: t('deliverySettings.resultsOn') },
              ]}
              value={results}
              onChange={setResults}
            />
            <p className="max-w-prose text-sm text-muted-foreground">{t('deliverySettings.resultsHint')}</p>
          </div>
          <Field
            id={`${id}-days`}
            label={t('deliverySettings.linkDays')}
            hint={t('deliverySettings.linkDaysHint')}
            error={invalid ? t('deliverySettings.linkDaysInvalid') : undefined}
            required
          >
            {(control) => (
              <Input
                {...control}
                inputMode="numeric"
                className="max-w-24"
                value={days}
                onChange={(event) => {
                  setDays(event.target.value);
                }}
              />
            )}
          </Field>
          <Button type="submit" className="w-fit" disabled={save.isPending}>
            {save.isPending ? t('deliverySettings.saving') : t('deliverySettings.save')}
          </Button>
        </form>
      </CardContent>
    </Card>
  );
}
