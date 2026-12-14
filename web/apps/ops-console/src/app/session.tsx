import { OPS_SIGN_IN_AFRESH_PATH, type SignInProblem } from '@labos/api-client';
import { useGetOperatorSession } from '@labos/api-client/platform';
import { Button, Card, CardContent, CardHeader } from '@labos/ui';
import { createContext, type ReactNode, useContext } from 'react';
import { useTranslation } from 'react-i18next';
import { browser } from './browser';
import { ProblemAlert } from './problem-alert';
import { signInProblem } from './sign-in';

/** One of our team, signed in to the ops console (ADR-035). */
export interface OperatorSession {
  readonly displayName: string;
  readonly permissions: ReadonlySet<string>;
}

const SessionContext = createContext<OperatorSession | null>(null);

export function useOperator(): OperatorSession {
  const session = useContext(SessionContext);
  if (session === null) throw new Error('useOperator needs an OperatorGate around it');
  return session;
}

/** Whether the operator holds [permission]. The server checks it anyway. */
export function useCan(permission: string): boolean {
  return useOperator().permissions.has(permission);
}

/** Shows the console only to a signed-in operator, and sends anyone else to sign in. */
export function OperatorGate({ children }: { children: ReactNode }) {
  const { t } = useTranslation();
  const session = useGetOperatorSession({ query: { staleTime: 5 * 60_000 } });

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
  const operator: OperatorSession = {
    displayName: session.data.displayName,
    permissions: new Set(session.data.permissions),
  };
  return <SessionContext value={operator}>{children}</SessionContext>;
}

/** Says why signing in didn't work; signing in again asks for every factor afresh. */
function SignInDidNotWork({ problem }: { problem: SignInProblem }) {
  const { t } = useTranslation(['common', 'ops']);
  const title =
    problem === 'second-factor' ? t('session.secondFactorNeeded.title') : t('ops:session.signInFailed.title');
  const body = problem === 'second-factor' ? t('session.secondFactorNeeded.body') : t('ops:session.signInFailed.body');
  return (
    <FullPage>
      <Card>
        <CardHeader>
          <h1 className="text-lg font-semibold">{title}</h1>
        </CardHeader>
        <CardContent className="flex flex-col gap-4">
          <p>{body}</p>
          <Button
            className="w-fit"
            onClick={() => {
              browser.leaveFor(OPS_SIGN_IN_AFRESH_PATH);
            }}
          >
            {t('actions.signInAgain')}
          </Button>
        </CardContent>
      </Card>
    </FullPage>
  );
}

function FullPage({ busy = false, children }: { busy?: boolean; children: ReactNode }) {
  return (
    <main className="mx-auto flex min-h-screen max-w-md flex-col justify-center gap-4 p-6" aria-busy={busy}>
      {children}
    </main>
  );
}
