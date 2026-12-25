import {
  getListOfflineAlertsQueryKey,
  type OfflineAlertList,
  type OfflineAlertSetting,
  type SiteOfflineAlerts,
  useListOfflineAlerts,
  useSetOfflineAlerts,
  Weekday,
} from '@labos/api-client/connect';
import { useOutcome } from '@labos/api-client/outcomes';
import { Alert, Button, Card, CardContent, CardHeader, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { ConnectPermissions } from './permissions';

const DAYS = Object.values(Weekday);

type Hours = Pick<OfflineAlertSetting, 'days' | 'opensAt' | 'closesAt'>;

/** Most labs open every day but Sunday, 8 to 8: only where the form starts. */
const FIRST_HOURS: Hours = {
  days: DAYS.filter((day) => day !== 'sun'),
  opensAt: '08:00',
  closesAt: '20:00',
};

/** Who hears when a site's PC stays offline while the site is open (ADR-121), and the form to change it. */
export function OfflineAlertsSection() {
  const { t } = useTranslation(['connect', 'common']);
  const id = useId();
  const canManage = useCan(ConnectPermissions.manageOfflineAlerts);
  const list = useListOfflineAlerts();
  const [editing, setEditing] = useState<string>();
  const [saved, setSaved] = useOutcome();
  return (
    <Card aria-labelledby={`${id}-title`} className="max-w-4xl">
      <CardHeader className="flex flex-col gap-1">
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('offlineAlerts.title')}
        </h2>
        <p className="text-muted-foreground">{t('offlineAlerts.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {saved === undefined ? null : <Alert tone="success">{t('offlineAlerts.saved', { site: saved })}</Alert>}
        {list.isError ? (
          <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p aria-busy className="text-muted-foreground">
            {t('common:status.loading')}
          </p>
        ) : (
          <ul className="flex flex-col gap-4">
            {list.data.items.map((item) => (
              <li key={item.site.id}>
                {editing === item.site.id ? (
                  <OfflineAlertForm
                    item={item}
                    onSaved={() => {
                      setEditing(undefined);
                      setSaved(item.site.name);
                    }}
                    onCancel={() => {
                      setEditing(undefined);
                    }}
                  />
                ) : (
                  <SiteAlert
                    item={item}
                    onEdit={
                      canManage
                        ? () => {
                            setSaved(undefined);
                            setEditing(item.site.id);
                          }
                        : undefined
                    }
                  />
                )}
              </li>
            ))}
          </ul>
        )}
      </CardContent>
    </Card>
  );
}

function SiteAlert({ item, onEdit }: { item: SiteOfflineAlerts; onEdit: (() => void) | undefined }) {
  const { t } = useTranslation('connect');
  const { site, alert } = item;
  return (
    <div className="flex flex-wrap items-center justify-between gap-3">
      <p className="flex flex-col">
        <span className="font-medium">{site.name}</span>
        {alert === undefined ? (
          <span className="text-sm font-medium text-warning">{t('offlineAlerts.none')}</span>
        ) : (
          <span className="text-sm text-muted-foreground">
            {t(alert.opensAt === alert.closesAt ? 'offlineAlerts.allDay' : 'offlineAlerts.hours', {
              email: alert.email,
              days: alert.days.map((day) => t(`offlineAlerts.days.${day}`)).join(', '),
              opens: alert.opensAt,
              closes: alert.closesAt,
            })}
          </span>
        )}
      </p>
      {onEdit === undefined ? null : (
        <Button
          size="sm"
          variant="secondary"
          aria-label={t('offlineAlerts.changeLabel', { site: site.name })}
          onClick={onEdit}
        >
          {t('offlineAlerts.change')}
        </Button>
      )}
    </div>
  );
}

interface OfflineAlertFormProps {
  item: SiteOfflineAlerts;
  onSaved: () => void;
  onCancel: () => void;
}

/** Sets the address and the site's hours; an empty address turns the site's alerts off. */
function OfflineAlertForm({ item, onSaved, onCancel }: OfflineAlertFormProps) {
  const { t } = useTranslation(['connect', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [email, setEmail] = useState(item.alert?.email ?? '');
  const [hours, setHours] = useState<Hours>(item.alert ?? FIRST_HOURS);
  const [checked, setChecked] = useState(false);
  const save = useSetOfflineAlerts({
    mutation: {
      onSuccess: (updated) => {
        queryClient.setQueryData<OfflineAlertList>(getListOfflineAlertsQueryKey(), (list) =>
          list === undefined
            ? list
            : { items: list.items.map((each) => (each.site.id === updated.site.id ? updated : each)) },
        );
        onSaved();
      },
    },
  });
  const address = email.trim();
  const off = address === '';
  const hoursMissing = hours.opensAt === '' || hours.closesAt === '';
  const daysError = checked && !off && hours.days.length === 0 ? t('offlineAlerts.form.daysRequired') : undefined;
  const hoursError = checked && !off && hoursMissing ? t('offlineAlerts.form.hoursRequired') : undefined;
  const emailError =
    save.error?.errorFor('alert.email') === undefined ? undefined : t('offlineAlerts.form.emailInvalid');
  return (
    <form
      noValidate
      aria-label={t('offlineAlerts.form.title', { site: item.site.name })}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        setChecked(true);
        if (!off && (hours.days.length === 0 || hoursMissing)) return;
        save.mutate({
          siteId: item.site.id,
          data: off
            ? {}
            : { alert: { email: address, days: hours.days, opensAt: hours.opensAt, closesAt: hours.closesAt } },
        });
      }}
    >
      {save.error === null || emailError !== undefined ? null : <ProblemAlert problem={save.error} />}
      <Field
        id={`${id}-email`}
        label={t('offlineAlerts.form.email')}
        hint={t('offlineAlerts.form.emailHint')}
        error={emailError}
        className="max-w-md"
      >
        {(control) => (
          <Input
            {...control}
            type="email"
            autoComplete="off"
            maxLength={254}
            value={email}
            onChange={(event) => {
              setEmail(event.target.value);
            }}
          />
        )}
      </Field>
      <fieldset className="flex flex-col gap-2" aria-describedby={daysError === undefined ? undefined : `${id}-days`}>
        <legend className="font-medium">{t('offlineAlerts.form.days')}</legend>
        <div className="flex flex-wrap gap-4">
          {DAYS.map((day) => (
            <label key={day} className="flex items-center gap-2">
              <input
                type="checkbox"
                className="size-4 accent-primary"
                checked={hours.days.includes(day)}
                onChange={(event) => {
                  const chosen = event.target.checked;
                  setHours((current) => ({
                    ...current,
                    days: DAYS.filter((each) => (each === day ? chosen : current.days.includes(each))),
                  }));
                }}
              />
              {t(`offlineAlerts.days.${day}`)}
            </label>
          ))}
        </div>
        {daysError === undefined ? null : (
          <p id={`${id}-days`} className="text-sm text-danger">
            {daysError}
          </p>
        )}
      </fieldset>
      <div className="flex flex-wrap items-start gap-4">
        <Field id={`${id}-opens`} label={t('offlineAlerts.form.opens')} error={hoursError} className="w-40">
          {(control) => (
            <Input
              {...control}
              type="time"
              value={hours.opensAt}
              onChange={(event) => {
                setHours({ ...hours, opensAt: event.target.value });
              }}
            />
          )}
        </Field>
        <Field
          id={`${id}-closes`}
          label={t('offlineAlerts.form.closes')}
          hint={t('offlineAlerts.form.closesHint')}
          className="w-64"
        >
          {(control) => (
            <Input
              {...control}
              type="time"
              value={hours.closesAt}
              onChange={(event) => {
                setHours({ ...hours, closesAt: event.target.value });
              }}
            />
          )}
        </Field>
      </div>
      <div className="flex gap-2">
        <Button type="submit" disabled={save.isPending}>
          {t('offlineAlerts.form.save')}
        </Button>
        <Button variant="secondary" disabled={save.isPending} onClick={onCancel}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}
