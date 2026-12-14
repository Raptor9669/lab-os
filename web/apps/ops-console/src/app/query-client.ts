import { ApiProblem } from '@labos/api-client';
import { MutationCache, QueryCache, QueryClient } from '@tanstack/react-query';

const MAX_RETRIES = 2;
const TRANSIENT_STATUSES = new Set([0, 502, 503, 504]);

/** Retries what may work next time, an unreachable or overloaded server, and nothing else. */
function shouldRetry(failureCount: number, error: unknown): boolean {
  return error instanceof ApiProblem && TRANSIENT_STATUSES.has(error.status) && failureCount < MAX_RETRIES;
}

/**
 * The console's query client. Any request that finds the session gone calls [onSignInNeeded].
 * Changes are never retried on their own: the operator retries, with the same idempotency key.
 */
export function createQueryClient(onSignInNeeded: () => void): QueryClient {
  const handle = (error: unknown) => {
    if (error instanceof ApiProblem && error.needsSignIn) onSignInNeeded();
  };
  return new QueryClient({
    queryCache: new QueryCache({ onError: handle }),
    mutationCache: new MutationCache({ onError: handle }),
    defaultOptions: {
      queries: { retry: shouldRetry, staleTime: 30_000, refetchOnWindowFocus: false },
      mutations: { retry: false },
    },
  });
}

declare module '@tanstack/react-query' {
  interface Register {
    // apiFetch throws nothing else.
    defaultError: ApiProblem;
  }
}
