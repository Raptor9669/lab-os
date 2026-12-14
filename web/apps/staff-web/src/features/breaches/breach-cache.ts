import {
  type Breach,
  BreachNoticeKind,
  getGetBreachNoticeQueryKey,
  getGetBreachQueryKey,
  getListBreachesQueryKey,
} from '@labos/api-client/consent';
import { useQueryClient } from '@tanstack/react-query';

/**
 * Shows an incident as a change left it at once, and has everything made from it load again: the
 * register, and its notices, which are made from its latest assessment until they are sent.
 */
export function useBreachChanged(): (breach: Breach) => void {
  const queryClient = useQueryClient();
  return (breach) => {
    queryClient.setQueryData(getGetBreachQueryKey(breach.id), breach);
    void queryClient.invalidateQueries({ queryKey: getListBreachesQueryKey() });
    for (const notice of Object.values(BreachNoticeKind)) {
      void queryClient.invalidateQueries({ queryKey: getGetBreachNoticeQueryKey(breach.id, notice) });
    }
  };
}

/** The If-Match an assessment sends: the version of the latest one the admin saw, 0 before the first. */
export function assessmentTag(breach: Breach): string {
  return `"${String(breach.assessment?.version ?? 0)}"`;
}
