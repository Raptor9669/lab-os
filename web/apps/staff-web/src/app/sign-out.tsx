import { type ApiProblem, signOut } from '@labos/api-client';
import { Button } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { browser } from './browser';
import { useProblemMessage } from './problem-alert';

/**
 * Signs out here and at Keycloak, so the next person at a shared desk must sign in as themselves
 * (guide §8.2). Cached data goes first, so none of it stays in the page.
 */
export function SignOutButton() {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const problemMessage = useProblemMessage();
  const [state, setState] = useState<'idle' | 'signing-out' | ApiProblem>('idle');

  const start = async () => {
    setState('signing-out');
    try {
      const next = await signOut();
      queryClient.clear();
      browser.leaveFor(next);
    } catch (error) {
      setState(error as ApiProblem);
    }
  };

  return (
    <span className="inline-flex items-center gap-2">
      <Button variant="ghost" size="sm" disabled={state === 'signing-out'} onClick={() => void start()}>
        {state === 'signing-out' ? t('status.signingOut') : t('actions.signOut')}
      </Button>
      {typeof state === 'object' ? (
        <span role="alert" className="text-sm text-danger">
          {problemMessage(state)}
        </span>
      ) : null}
    </span>
  );
}
