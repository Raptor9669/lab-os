import { getGetSessionQueryKey } from '@labos/api-client/platform';
import { createI18n } from '@labos/i18n';
import { QueryClientProvider } from '@tanstack/react-query';
import { RouterProvider } from '@tanstack/react-router';
import { useState } from 'react';
import { I18nextProvider } from 'react-i18next';
import { storedLanguage } from './language';
import { createQueryClient } from './query-client';
import { createAppRouter } from './router';
import { ScreenMemory } from './screen-memory';
import { SessionGate } from './session';

/** The staff web: translations, the API cache, the session and then the screens. */
export function App() {
  const [i18n] = useState(() => createI18n(storedLanguage()));
  // A request that finds the session gone sends the gate back to the session, which decides how
  // to sign in again: the lock screen of a shared PC, or Keycloak.
  const [queryClient] = useState(() => {
    const client = createQueryClient(() => void client.resetQueries({ queryKey: getGetSessionQueryKey() }));
    return client;
  });
  const [router] = useState(() => createAppRouter());

  return (
    <I18nextProvider i18n={i18n}>
      <QueryClientProvider client={queryClient}>
        <SessionGate onLabChanged={() => void router.navigate({ to: '/patients' })}>
          {(session) => (
            // Everything below starts afresh in another lab.
            <ScreenMemory key={session.tenant.tenantId}>
              <RouterProvider router={router} />
            </ScreenMemory>
          )}
        </SessionGate>
      </QueryClientProvider>
    </I18nextProvider>
  );
}
