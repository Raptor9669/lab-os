import { useQueryClient, type UseMutationResult } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import type { ApiProblem } from './problem';

/**
 * What the last thing done on a screen came to, such as "Bag recorded", and how to say it. It goes
 * as soon as anything else is sent, so it never stands beside the next one's outcome or problem.
 */
export function useOutcome(): [outcome: string | undefined, setOutcome: (outcome: string | undefined) => void] {
  const queryClient = useQueryClient();
  const [outcome, setOutcome] = useState<string>();
  useEffect(
    () =>
      queryClient.getMutationCache().subscribe((event) => {
        if (event.type === 'updated' && event.action.type === 'pending') setOutcome(undefined);
      }),
    [queryClient],
  );
  return [outcome, setOutcome];
}

type Tried = Pick<UseMutationResult<unknown, ApiProblem, never>, 'error' | 'submittedAt'>;

/** The problem of whichever of [mutations] was sent last: an earlier one's no longer matters once another is sent. */
export function latestProblem(...mutations: [Tried, ...Tried[]]): ApiProblem | null {
  return mutations.reduce((last, each) => (each.submittedAt > last.submittedAt ? each : last)).error;
}
