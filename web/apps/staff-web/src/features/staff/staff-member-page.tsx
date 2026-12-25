import { ApiProblem } from '@labos/api-client';
import { useOutcome } from '@labos/api-client/outcomes';
import {
  getGetStaffMemberQueryKey,
  getListStaffQueryKey,
  type StaffMember,
  useChangeStaffRoles,
  useChangeStaffStatus,
  useGetStaffMember,
  useListSites,
} from '@labos/api-client/platform';
import { formatDateTime } from '@labos/i18n';
import { Alert, Badge, Button, Card, CardContent, CardHeader, CardTitle } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useRouterState } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { staffMemberRoute } from '../../app/router';
import { ScreenAccess } from '../../app/screen-access';
import { useCan, useSession } from '../../app/session';
import { NcahpRegistrationCard } from './ncahp-registration';
import { StaffPermissions } from './permissions';
import { type GrantKey, grantsOf, keysOf, sameGrants } from './roles';
import { RolesField } from './roles-field';
import { RoleList } from './staff-page';
import { StaffNameForm } from './staff-name';
import { StaffProfileCard } from './staff-profile';
import { StaffTrainingCard } from './staff-training';

export function StaffMemberPage() {
  return (
    <ScreenAccess permission={StaffPermissions.view}>
      <Member />
    </ScreenAccess>
  );
}

/** One staff member: who they are, what they may do, and whether they still work for the lab. */
function Member() {
  const { t } = useTranslation(['platform', 'common']);
  const { userId } = staffMemberRoute.useParams();
  const justAdded = useRouterState({ select: (state) => state.location.state.justAdded === true });
  const member = useGetStaffMember(userId);
  const canManage = useCan(StaffPermissions.manage);
  // Which version the roles were saved as, so the form, started afresh from it, can say so.
  const [rolesSavedAs, setRolesSavedAs] = useState<number>();
  useDocumentTitle(member.data?.displayName ?? t('staff.title'));

  if (member.isError) return <ProblemAlert problem={member.error} onRetry={() => void member.refetch()} />;
  if (member.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  const current = member.data;
  const reload = () => void member.refetch();
  return (
    <div className="flex max-w-3xl flex-col gap-6">
      <header className="flex flex-wrap items-center gap-3">
        <h1 className="text-xl font-semibold">{current.displayName}</h1>
        <Badge tone={current.status === 'active' ? 'success' : 'neutral'}>
          {t(`staff.statuses.${current.status}`)}
        </Badge>
      </header>
      {justAdded ? <Alert tone="success">{t('member.added', { name: current.displayName })}</Alert> : null}
      <Details member={current} canManage={canManage} onReload={reload} />
      {/* The roles start from the version loaded, so a change made meanwhile starts the form afresh. */}
      <Roles
        key={current.version}
        member={current}
        canManage={canManage}
        saved={rolesSavedAs === current.version}
        onSaved={setRolesSavedAs}
        onReload={reload}
      />
      {/* Signatories are registered so the signatory engine can tell which reports they sign (ADR-047). */}
      {current.profile !== undefined || current.roles.some((grant) => grant.role === 'signatory') ? (
        <StaffProfileCard member={current} canManage={canManage} onReload={reload} />
      ) : null}
      {/* Technologists register with the allied and healthcare council, and train to keep it (ADR-117). */}
      {current.ncahpRegistration !== undefined || current.roles.some((grant) => grant.role === 'technologist') ? (
        <>
          <NcahpRegistrationCard member={current} canManage={canManage} onReload={reload} />
          <StaffTrainingCard member={current} canManage={canManage} />
        </>
      ) : null}
      {canManage ? <Access member={current} onReload={reload} /> : null}
    </div>
  );
}

interface DetailsProps {
  member: StaffMember;
  canManage: boolean;
  onReload: () => void;
}

/** Who they are to the lab, with the correction of their name for whoever manages staff. */
function Details({ member, canManage, onReload }: DetailsProps) {
  const { t } = useTranslation('platform');
  const headingId = useId();
  // Which version the name was saved as, so the form, started afresh from it, can say so.
  const [nameSavedAs, setNameSavedAs] = useState<number>();
  return (
    <Card aria-labelledby={headingId}>
      <CardHeader>
        <CardTitle id={headingId}>{t('member.details')}</CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <dl className="grid grid-cols-[max-content_1fr] gap-x-6 gap-y-2 text-sm">
          <dt className="text-muted-foreground">{t('member.email')}</dt>
          <dd>{member.email ?? ''}</dd>
          <dt className="text-muted-foreground">{t('member.addedOn')}</dt>
          <dd>{formatDateTime(member.addedAt, '24h')}</dd>
        </dl>
        {canManage ? (
          <StaffNameForm
            key={member.version}
            member={member}
            saved={nameSavedAs === member.version}
            onSaved={setNameSavedAs}
            onReload={onReload}
          />
        ) : null}
      </CardContent>
    </Card>
  );
}

interface RolesProps {
  member: StaffMember;
  canManage: boolean;
  /** Whether this version of the account is the one the roles were saved as. */
  saved: boolean;
  onSaved: (version: number) => void;
  /** Loads the account again, after someone else changed it. */
  onReload: () => void;
}

/** The roles the account holds, which the lab admin changes against the version they loaded. */
function Roles({ member, canManage, saved, onSaved, onReload }: RolesProps) {
  const { t } = useTranslation('platform');
  const headingId = useId();
  const queryClient = useQueryClient();
  const sites = useListSites();
  const held = keysOf(member.roles);
  const [roles, setRoles] = useState<ReadonlySet<GrantKey>>(held);
  const [problem, setProblem] = useState<string>();
  const change = useChangeStaffRoles({
    mutation: {
      onSuccess: (updated) => {
        onSaved(updated.version);
        queryClient.setQueryData(getGetStaffMemberQueryKey(updated.id), updated);
        void queryClient.invalidateQueries({ queryKey: getListStaffQueryKey() });
      },
    },
  });

  return (
    <Card aria-labelledby={headingId}>
      <CardHeader>
        <CardTitle id={headingId}>{t('member.roles')}</CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {canManage ? (
          <form
            noValidate
            className="flex flex-col gap-4"
            onSubmit={(event) => {
              event.preventDefault();
              if (roles.size === 0) {
                setProblem(t('rolesField.required'));
                return;
              }
              setProblem(undefined);
              change.mutate({
                userId: member.id,
                data: { roles: grantsOf(roles) },
                headers: { 'If-Match': `"${String(member.version)}"` },
              });
            }}
          >
            {sites.isError ? <ProblemAlert problem={sites.error} onRetry={() => void sites.refetch()} /> : null}
            <RolesField
              sites={sites.data?.items ?? []}
              value={roles}
              onChange={setRoles}
              error={problem}
              disabled={sites.isPending || change.isPending}
            />
            <ChangeProblem error={change.error} onReload={onReload} />
            {saved && sameGrants(roles, held) ? <Alert tone="success">{t('member.rolesSaved')}</Alert> : null}
            <Button
              type="submit"
              variant="secondary"
              className="w-fit"
              disabled={change.isPending || sameGrants(roles, held)}
            >
              {change.isPending ? t('member.savingRoles') : t('member.saveRoles')}
            </Button>
          </form>
        ) : (
          <RoleList roles={member.roles} sites={sites.data?.items ?? []} />
        )}
      </CardContent>
    </Card>
  );
}

/** Deactivating someone who has left, after a check, or reactivating them. Nobody deactivates themselves. */
function Access({ member, onReload }: { member: StaffMember; onReload: () => void }) {
  const { t } = useTranslation(['platform', 'common']);
  const headingId = useId();
  const queryClient = useQueryClient();
  const session = useSession();
  const [confirming, setConfirming] = useState(false);
  const [done, setDone] = useOutcome();
  const change = useChangeStaffStatus({
    mutation: {
      onSuccess: (updated) => {
        queryClient.setQueryData(getGetStaffMemberQueryKey(updated.id), updated);
        void queryClient.invalidateQueries({ queryKey: getListStaffQueryKey() });
        setConfirming(false);
        setDone(
          updated.status === 'active'
            ? t('member.reactivated', { name: updated.displayName })
            : t('member.deactivated', { name: updated.displayName }),
        );
      },
    },
  });
  const changeTo = (status: StaffMember['status']) => {
    setDone(undefined);
    change.mutate({ userId: member.id, data: { status }, headers: { 'If-Match': `"${String(member.version)}"` } });
  };
  const self = member.id === session.tenant.userId;
  const name = member.displayName;

  return (
    <Card aria-labelledby={headingId}>
      <CardHeader>
        <CardTitle id={headingId}>{t('member.access')}</CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <p>{member.status === 'active' ? t('member.activeBody', { name }) : t('member.deactivatedBody', { name })}</p>
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        <ChangeProblem error={change.error} onReload={onReload} />
        {member.status === 'deactivated' ? (
          <Button
            variant="secondary"
            className="w-fit"
            disabled={change.isPending}
            onClick={() => {
              changeTo('active');
            }}
          >
            {change.isPending ? t('member.reactivating') : t('member.reactivate')}
          </Button>
        ) : self ? (
          <p className="text-sm text-muted-foreground">{t('member.self')}</p>
        ) : confirming ? (
          <div role="group" aria-labelledby={`${headingId}-confirm`} className="flex flex-col gap-3">
            <p id={`${headingId}-confirm`} className="font-medium">
              {t('member.confirmDeactivate', { name })}
            </p>
            <div className="flex gap-3">
              <Button
                variant="danger"
                disabled={change.isPending}
                onClick={() => {
                  changeTo('deactivated');
                }}
              >
                {change.isPending ? t('member.deactivating') : t('member.confirm')}
              </Button>
              <Button
                variant="secondary"
                disabled={change.isPending}
                onClick={() => {
                  setConfirming(false);
                }}
              >
                {t('common:actions.cancel')}
              </Button>
            </div>
          </div>
        ) : (
          <Button
            variant="secondary"
            className="w-fit"
            onClick={() => {
              setConfirming(true);
              setDone(undefined);
            }}
          >
            {t('member.deactivate')}
          </Button>
        )}
      </CardContent>
    </Card>
  );
}

/** Why a change was refused; when someone else changed the account first, a way to load theirs. */
function ChangeProblem({ error, onReload }: { error: unknown; onReload: () => void }) {
  if (!(error instanceof ApiProblem)) return null;
  return <ProblemAlert problem={error} {...(error.code === STALE_VERSION ? { onRetry: onReload } : {})} />;
}

const STALE_VERSION = 'PLATFORM_STALE_VERSION';
