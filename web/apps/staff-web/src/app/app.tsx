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
import { signInProblem, startSignIn } from './sign-in';

/** The staff web: translations, the API cache, the session and then the screens. */
export function App() {
  const [i18n] = useState(() => createI18n(storedLanguage()));
  const [queryClient] = useState(() =>
    createQueryClient(() => {
      if (signInProblem() === undefined) startSignIn();
    }),
  );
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
