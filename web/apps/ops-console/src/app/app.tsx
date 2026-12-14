import { createI18n } from '@labos/i18n';
import { QueryClientProvider } from '@tanstack/react-query';
import { RouterProvider } from '@tanstack/react-router';
import { useState } from 'react';
import { I18nextProvider } from 'react-i18next';
import { createQueryClient } from './query-client';
import { createAppRouter } from './router';
import { OperatorGate } from './session';
import { signInProblem, startSignIn } from './sign-in';

/**
 * The ops console, our own team's app (ADR-035): translations, the API cache, the operator's
 * session and then the screens. Our team works in English.
 */
export function App() {
  const [i18n] = useState(() => createI18n('en'));
  const [queryClient] = useState(() =>
    createQueryClient(() => {
      if (signInProblem() === undefined) startSignIn();
    }),
  );
  const [router] = useState(() => createAppRouter());

  return (
    <I18nextProvider i18n={i18n}>
      <QueryClientProvider client={queryClient}>
        <OperatorGate>
          <RouterProvider router={router} />
        </OperatorGate>
      </QueryClientProvider>
    </I18nextProvider>
  );
}
