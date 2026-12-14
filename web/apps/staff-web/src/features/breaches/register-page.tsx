import { type Breach, ListBreachesState, useListBreaches } from '@labos/api-client/consent';
import { formatDateTime } from '@labos/i18n';
import { Badge, Button, ChoiceGroup, Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { ConsentPermissions } from '../privacy-notice/permissions';
import { nextDuty, obligationTones } from './format';

export function BreachRegisterPage() {
  return (
    <ScreenAccess permission={ConsentPermissions.manageBreaches}>
      <Register />
    </ScreenAccess>
  );
}

/**
 * The lab's breach register (guide §19, 1a.4; ADR-034): the open incidents, the one the lab became
 * aware of first at the top, each with the duty to act on next; or the ones closed last.
 */
function Register() {
  const { t } = useTranslation(['consent', 'common']);
  const clock = useLabClock();
  const [state, setState] = useState<ListBreachesState>(ListBreachesState.open);
  const breaches = useListBreaches({ state });
  useDocumentTitle(t('breaches.register.title'));

  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-xl font-semibold">{t('breaches.register.title')}</h1>
        <Button asChild variant="secondary">
          <Link to="/breaches/new">{t('breaches.report.title')}</Link>
        </Button>
      </header>
      <ChoiceGroup
        name="state"
        legend={t('breaches.register.state')}
        choices={Object.values(ListBreachesState).map((value) => ({
          value,
          label: t(`breaches.register.states.${value}`),
        }))}
        value={state}
        onChange={setState}
      />
      {breaches.isError ? (
        <ProblemAlert problem={breaches.error} onRetry={() => void breaches.refetch()} />
      ) : breaches.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : breaches.data.items.length === 0 ? (
        <p className="text-muted-foreground">{t(`breaches.register.none.${state}`)}</p>
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('breaches.register.columns.incident')}</TableHeader>
              <TableHeader>{t('breaches.register.columns.aware')}</TableHeader>
              <TableHeader>{t('breaches.register.columns.next')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {breaches.data.items.map((breach) => (
              <TableRow key={breach.id}>
                <TableCell>
                  <span className="flex flex-wrap items-center gap-2">
                    <Link
                      to="/breaches/$breachId"
                      params={{ breachId: breach.id }}
                      className="font-medium text-primary underline-offset-4 hover:underline"
                    >
                      {breach.summary}
                    </Link>
                    {breach.drill ? <Badge tone="info">{t('breaches.drill')}</Badge> : null}
                  </span>
                </TableCell>
                <TableCell>{formatDateTime(breach.awareAt, clock)}</TableCell>
                <TableCell>
                  <NextDuty breach={breach} />
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </div>
  );
}

/** The duty to act on next and when it is due, or how the incident was closed. */
function NextDuty({ breach }: { breach: Breach }) {
  const { t } = useTranslation('consent');
  const clock = useLabClock();
  if (breach.closure !== undefined) {
    return <Badge>{t('breaches.closedOn', { date: formatDateTime(breach.closure.closedAt, clock) })}</Badge>;
  }
  const duty = nextDuty(breach);
  if (duty === undefined) return <Badge tone="success">{t('breaches.register.readyToClose')}</Badge>;
  return (
    <span className="flex flex-wrap items-center gap-2">
      <span>{t(`breaches.obligations.${duty.type}`)}</span>
      <Badge tone={obligationTones[duty.status]}>
        {duty.dueAt === undefined
          ? t(`breaches.status.${duty.status}`)
          : t(`breaches.dueBy.${duty.status === 'overdue' ? 'overdue' : 'due'}`, {
              date: formatDateTime(duty.dueAt, clock),
            })}
      </Badge>
    </span>
  );
}
