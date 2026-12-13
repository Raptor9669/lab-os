import { SIGN_IN_AFRESH_PATH, type SignInProblem } from '@labos/api-client';
import {
  type CurrentTenant,
  getGetSessionQueryKey,
  type StaffSession,
  type TenantMembership,
  useGetSession,
  useSelectTenant,
} from '@labos/api-client/platform';
import { useGetEntitlements } from '@labos/api-client/saas';
import { Button, Card, CardContent, CardHeader } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { createContext, type ReactNode, useContext, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { browser } from './browser';
import { ProblemAlert } from './problem-alert';
import { signInProblem } from './sign-in';
import { SignOutButton } from './sign-out';

/** The signed-in staff member, working for one lab. */
export interface CurrentSession {
  readonly displayName: string;
  readonly tenant: CurrentTenant;
  readonly memberships: readonly TenantMembership[];
  readonly permissions: ReadonlySet<string>;
  /** The features the lab's plan includes (guide §9.4). */
  readonly features: ReadonlySet<string>;
  /** Opens the lab picker, to work for another lab. */
  readonly chooseLab: () => void;
}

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
  const session = useGetSession({ query: { staleTime: 5 * 60_000 } });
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
    // The query client has already sent the browser to sign in, unless signing in just failed.
    const problem = signInProblem();
    return problem === undefined ? (
      <FullPage busy>{t('status.redirectingToSignIn')}</FullPage>
    ) : (
      <SignInDidNotWork problem={problem} />
    );
  }

  const { displayName, memberships, current, permissions } = session.data;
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
    chooseLab: () => {
      setChoosing(true);
    },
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

function FullPage({ busy = false, children }: { busy?: boolean; children: ReactNode }) {
  return (
    <main className="mx-auto flex min-h-screen max-w-md flex-col justify-center gap-4 p-6" aria-busy={busy}>
      {children}
    </main>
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
