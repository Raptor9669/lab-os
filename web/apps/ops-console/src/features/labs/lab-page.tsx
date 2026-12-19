import {
  getGetLabQueryKey,
  getListLabsQueryKey,
  type Lab,
  useChangeLabPlan,
  useGetLab,
  useListPlans,
} from '@labos/api-client/saas';
import { formatDate, formatDateTime } from '@labos/i18n';
import { Alert, Badge, Button, Card, CardContent, CardHeader, CardTitle, Field, Select } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useRouterState } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { labRoute } from '../../app/router';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { LabPermissions } from './permissions';
import { LabServices } from './lab-services';
import { SupportSessions } from './support-sessions';

export function LabPage() {
  return (
    <ScreenAccess permission={LabPermissions.view}>
      <LabScreen />
    </ScreenAccess>
  );
}

/** One lab: who it is, the plan it is on, which an operator may change (ADR-035), and support sessions (ADR-089). */
function LabScreen() {
  const { t } = useTranslation(['ops', 'common']);
  const { labId } = labRoute.useParams();
  const justSetUp = useRouterState({ select: (state) => state.location.state.justSetUp === true });
  const lab = useGetLab(labId);
  useDocumentTitle(lab.data?.displayName ?? t('labs.title'));

  if (lab.isError) return <ProblemAlert problem={lab.error} onRetry={() => void lab.refetch()} />;
  if (lab.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  return (
    <div className="flex max-w-3xl flex-col gap-6">
      <header className="flex flex-wrap items-center gap-3">
        <h1 className="text-xl font-semibold">{lab.data.displayName}</h1>
        <Badge tone={lab.data.status === 'active' ? 'success' : 'warning'}>
          {t(`labs.statuses.${lab.data.status}`)}
        </Badge>
      </header>
      {justSetUp ? <Alert tone="success">{t('setUp.done', { name: lab.data.displayName })}</Alert> : null}
      <Details lab={lab.data} />
      <Plan lab={lab.data} />
      <SupportSessions lab={lab.data} />
      <LabServices labId={lab.data.id} />
    </div>
  );
}

function Details({ lab }: { lab: Lab }) {
  const { t } = useTranslation('ops');
  const headingId = useId();
  const rows: [string, string][] = [
    [t('lab.legalName'), lab.legalName],
    [t('lab.slug'), lab.slug],
    [t('lab.createdAt'), formatDateTime(lab.createdAt, '24h')],
  ];
  return (
    <Card aria-labelledby={headingId}>
      <CardHeader>
        <CardTitle id={headingId}>{t('lab.details')}</CardTitle>
      </CardHeader>
      <CardContent>
        <dl className="grid grid-cols-[max-content_1fr] gap-x-6 gap-y-2 text-sm">
          {rows.map(([term, value]) => (
            <div key={term} className="contents">
              <dt className="text-muted-foreground">{term}</dt>
              <dd>{value}</dd>
            </div>
          ))}
        </dl>
      </CardContent>
    </Card>
  );
}

/** The plan in force, the move waiting for renewal, and moving the lab to another plan. */
function Plan({ lab }: { lab: Lab }) {
  const { t } = useTranslation(['ops', 'common']);
  const headingId = useId();
  const queryClient = useQueryClient();
  const canChange = useCan(LabPermissions.changePlan);
  const plans = useListPlans({ query: { enabled: canChange } });
  const [choice, setChoice] = useState<string>();
  const [changed, setChanged] = useState(false);
  const change = useChangeLabPlan({
    mutation: {
      onSuccess: (updated) => {
        queryClient.setQueryData(getGetLabQueryKey(updated.id), updated);
        void queryClient.invalidateQueries({ queryKey: getListLabsQueryKey() });
        setChanged(true);
      },
    },
  });
  const current = lab.plan;
  const chosen = choice ?? current?.plan ?? plans.data?.items[0]?.plan ?? '';

  return (
    <Card aria-labelledby={headingId}>
      <CardHeader>
        <CardTitle id={headingId}>{t('lab.plan.title')}</CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {current === undefined ? (
          <p>{t('lab.plan.none')}</p>
        ) : (
          <div className="flex flex-col gap-1">
            <p>
              {t('lab.plan.current', {
                plan: current.plan,
                version: current.version,
                date: formatDateTime(current.effectiveFrom, '24h'),
              })}
            </p>
            <p className="text-sm text-muted-foreground">
              {t('lab.plan.renewsOn', { date: formatDate(current.renewsOn) })}
            </p>
            {current.next === undefined ? null : (
              <p className="text-sm">
                {t('lab.plan.next', {
                  plan: current.next.plan,
                  version: current.next.version,
                  date: formatDateTime(current.next.effectiveFrom, '24h'),
                })}
              </p>
            )}
          </div>
        )}
        {canChange && current !== undefined ? (
          <form
            className="flex flex-col gap-3"
            onSubmit={(event) => {
              event.preventDefault();
              setChanged(false);
              change.mutate({ labId: lab.id, data: { plan: chosen } });
            }}
          >
            <Field id="plan-choice" label={t('lab.plan.change')} hint={t('lab.plan.changeHint')}>
              {(control) => (
                <Select
                  {...control}
                  value={chosen}
                  disabled={plans.isPending}
                  onChange={(event) => {
                    setChoice(event.target.value);
                    setChanged(false);
                  }}
                >
                  {plans.data?.items.map((offer) => (
                    <option key={offer.plan} value={offer.plan}>
                      {t('setUp.planChoice', { plan: offer.plan, tier: offer.tier })}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
            {plans.isError ? <ProblemAlert problem={plans.error} onRetry={() => void plans.refetch()} /> : null}
            {change.error === null ? null : <ProblemAlert problem={change.error} />}
            {changed ? <Alert tone="success">{t('lab.plan.changed')}</Alert> : null}
            <Button type="submit" variant="secondary" className="w-fit" disabled={change.isPending || plans.isPending}>
              {change.isPending ? t('lab.plan.submitting') : t('lab.plan.submit')}
            </Button>
          </form>
        ) : null}
      </CardContent>
    </Card>
  );
}
