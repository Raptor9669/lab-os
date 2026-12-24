import { SIGN_IN_AFRESH_PATH, type SignInProblem } from '@labos/api-client';
import {
  type CurrentTenant,
  getGetSessionQueryKey,
  type StaffSession,
  type SupportSessionInfo,
  type TenantMembership,
  useGetSession,
  useSelectTenant,
} from '@labos/api-client/platform';
import { useGetEntitlements } from '@labos/api-client/saas';
import { Button, Card, CardContent, CardHeader } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { createContext, type ReactNode, useContext, useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { browser } from './browser';
import { ProblemAlert } from './problem-alert';
import { FullPage } from './full-page';
import { LockScreen, useThisDevice } from './shared-pc';
import { signInProblem, startSignIn } from './sign-in';
import { SignOutButton } from './sign-out';

/** The signed-in staff member, working for one lab. */
export interface CurrentSession {
  readonly displayName: string;
  readonly tenant: CurrentTenant;
  readonly memberships: readonly TenantMembership[];
  readonly permissions: ReadonlySet<string>;
  /** The features the lab's plan includes (guide §9.4). */
  readonly features: ReadonlySet<string>;
  /** The features the plan leaves out now but the lab once had: its records still open (ADR-152). */
  readonly readOnlyFeatures: ReadonlySet<string>;
  /** Opens the lab picker, to work for another lab. */
  readonly chooseLab: () => void;
  /** Set when this is our support team in a support session, seeing the lab read-only (ADR-089). */
  readonly support?: SupportSessionInfo;
}

/** The path the server sends a support entry link that didn't work to (ADR-089). */
export const SUPPORT_ENTRY_FAILED_PATH = '/support-entry-failed';

/**
 * Remembers, for this tab only, that it was in a support session, so a session that ends says so
 * instead of sending our support team to the lab's sign-in.
 */
const SUPPORT_MARK = 'labos.support-session';

const SessionContext = createContext<CurrentSession | null>(null);

export function useSession(): CurrentSession {
  const session = useContext(SessionContext);
  if (session === null) throw new Error('useSession needs a SessionGate around it');
  return session;
}

/** Whether the user holds [permission] in the current lab. The server checks it anyway. */
export function useCan(permission: string): boolean {
  return useSession().permissions.has(permission);
}

/** Whether the current lab's plan includes [feature]. The server checks it anyway (guide §9.4). */
export function useIncludes(feature: string): boolean {
  return useSession().features.has(feature);
}

/** Whether the lab's records of [feature] open: its plan includes it, or once did (ADR-152). */
export function useReadable(feature: string): boolean {
  const { features, readOnlyFeatures } = useSession();
  return features.has(feature) || readOnlyFeatures.has(feature);
}

export interface SessionGateProps {
  /** Called after the user starts working for another lab. */
  onLabChanged: () => void;
  children: (session: CurrentSession) => ReactNode;
}

/**
 * Shows the app only to someone signed in and working for a lab: it sends anyone else to sign in,
 * and asks someone who works for several labs which one first. It reads the lab's entitlements
 * once, and again only after a change of lab, which drops them with everything else cached.
 */
export function SessionGate({ onLabChanged, children }: SessionGateProps) {
  const { t } = useTranslation();
  const session = useGetSession({ query: { staleTime: 5 * 60_000, meta: { handlesSignIn: true } } });
  const [choosing, setChoosing] = useState(false);
  const inLab = session.data?.current !== undefined && !choosing;
  const entitlements = useGetEntitlements({ query: { enabled: inLab, staleTime: Infinity } });

  if (session.isPending) return <FullPage busy>{t('status.loading')}</FullPage>;
  if (session.isError) {
    if (!session.error.needsSignIn) {
      return (
        <FullPage>
          <ProblemAlert problem={session.error} onRetry={() => void session.refetch()} />
        </FullPage>
      );
    }
    return <SignedOut />;
  }

  const { displayName, memberships, current, permissions, support } = session.data;
  if (support === undefined) sessionStorage.removeItem(SUPPORT_MARK);
  else sessionStorage.setItem(SUPPORT_MARK, support.sessionId);
  if (memberships.length === 0) {
    return <Notice title={t('session.noLabs.title')} body={t('session.noLabs.body')} action={<SignOutButton />} />;
  }
  if (current === undefined || choosing) {
    return (
      <LabPicker
        session={session.data}
        onChosen={() => {
          setChoosing(false);
          onLabChanged();
        }}
        {...(current === undefined
          ? {}
          : {
              onCancel: () => {
                setChoosing(false);
              },
            })}
      />
    );
  }
  if (entitlements.isPending) return <FullPage busy>{t('status.loading')}</FullPage>;
  if (entitlements.isError) {
    return (
      <FullPage>
        <ProblemAlert problem={entitlements.error} onRetry={() => void entitlements.refetch()} />
      </FullPage>
    );
  }
  const working: CurrentSession = {
    displayName,
    tenant: current,
    memberships,
    permissions: new Set(permissions),
    features: new Set(entitlements.data.features),
    readOnlyFeatures: new Set(entitlements.data.readOnlyFeatures),
    chooseLab: () => {
      setChoosing(true);
    },
    ...(support === undefined ? {} : { support }),
  };
  return <SessionContext value={working}>{children(working)}</SessionContext>;
}

interface LabPickerProps {
  session: StaffSession;
  onChosen: () => void;
  onCancel?: () => void;
}

/** Lists the user's labs. Choosing one drops everything cached for the previous lab. */
function LabPicker({ session, onChosen, onCancel }: LabPickerProps) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const selectTenant = useSelectTenant({
    mutation: {
      onSuccess: (chosen) => {
        const [sessionKey] = getGetSessionQueryKey();
        queryClient.removeQueries({ predicate: (query) => query.queryKey[0] !== sessionKey });
        queryClient.getMutationCache().clear();
        queryClient.setQueryData(getGetSessionQueryKey(), chosen);
        onChosen();
      },
    },
  });
  return (
    <Notice
      title={t('session.chooseLab.title')}
      body={t('session.chooseLab.body')}
      action={
        onCancel === undefined ? (
          <SignOutButton />
        ) : (
          <Button variant="ghost" onClick={onCancel}>
            {t('actions.cancel')}
          </Button>
        )
      }
    >
      {selectTenant.error === null ? null : <ProblemAlert problem={selectTenant.error} />}
      <ul className="flex flex-col gap-2">
        {session.memberships.map((membership) => (
          <li key={membership.tenantId}>
            <Button
              variant={membership.tenantId === session.current?.tenantId ? 'primary' : 'secondary'}
              className="w-full justify-start"
              disabled={selectTenant.isPending}
              onClick={() => {
                selectTenant.mutate({ data: { tenantId: membership.tenantId } });
              }}
            >
              {membership.tenantName}
            </Button>
          </li>
        ))}
      </ul>
    </Notice>
  );
}

/**
 * Someone signed out: a shared PC with people on shift shows its lock screen (ADR-060); anywhere
 * else the browser goes to sign in, unless signing in just failed, which is explained instead.
 */
function SignedOut() {
  const { t } = useTranslation();
  const [support] = useState(supportOutcome);
  const problem = signInProblem();
  const device = useThisDevice(problem === undefined && support === undefined);
  const lockScreen = device.data !== undefined && device.data.shifts.length > 0 ? device.data : undefined;
  const toSignIn =
    support === undefined && problem === undefined && lockScreen === undefined && (device.isError || device.isSuccess);
  useEffect(() => {
    if (toSignIn) startSignIn();
  }, [toSignIn]);

  if (support !== undefined) {
    return <Notice title={t(`session.${support}.title`)} body={t(`session.${support}.body`)} action={null} />;
  }
  if (problem !== undefined) return <SignInDidNotWork problem={problem} />;
  if (lockScreen !== undefined) return <LockScreen device={lockScreen} />;
  return <FullPage busy>{t('status.redirectingToSignIn')}</FullPage>;
}

/**
 * Why our support team has no session here, if they don't: their entry link didn't work, or the
 * tab's support session ended. Neither is a reason to sign in to the lab (ADR-089).
 */
function supportOutcome(): 'supportEntryFailed' | 'supportEnded' | undefined {
  if (window.location.pathname === SUPPORT_ENTRY_FAILED_PATH) return 'supportEntryFailed';
  if (sessionStorage.getItem(SUPPORT_MARK) === null) return undefined;
  sessionStorage.removeItem(SUPPORT_MARK);
  return 'supportEnded';
}

/** Says why signing in didn't work; signing in again asks for every factor afresh. */
function SignInDidNotWork({ problem }: { problem: SignInProblem }) {
  const { t } = useTranslation();
  const strings = problem === 'second-factor' ? 'session.secondFactorNeeded' : 'session.signInFailed';
  return (
    <Notice
      title={t(`${strings}.title`)}
      body={t(`${strings}.body`)}
      action={
        <Button
          onClick={() => {
            browser.leaveFor(SIGN_IN_AFRESH_PATH);
          }}
        >
          {t('actions.signInAgain')}
        </Button>
      }
    />
  );
}

interface NoticeProps {
  title: string;
  body: string;
  action: ReactNode;
  children?: ReactNode;
}

function Notice({ title, body, action, children }: NoticeProps) {
  return (
    <FullPage>
      <Card>
        <CardHeader>
          <h1 className="text-base font-semibold">{title}</h1>
        </CardHeader>
        <CardContent className="flex flex-col gap-4">
          <p className="text-sm text-muted-foreground">{body}</p>
          {children}
          <div>{action}</div>
        </CardContent>
      </Card>
    </FullPage>
  );
}
