import { MutationObserver, QueryObserver } from '@tanstack/react-query';
import { createQueryClient } from './query-client';

describe('the query client', () => {
  it('has the next screen read again what was read before a change, but not what the change itself returned', async () => {
    const queryClient = createQueryClient(() => undefined);
    const isStale = (key: string) => new QueryObserver(queryClient, { queryKey: [key] }).getCurrentResult().isStale;
    queryClient.setQueryData(['report'], 'waits for validation');
    queryClient.setQueryData(['result'], 'entered');
    expect(isStale('report')).toBe(false);

    await new MutationObserver(queryClient, {
      mutationFn: () => Promise.resolve('validated'),
      onSuccess: (validated: string) => {
        queryClient.setQueryData(['result'], validated);
      },
    }).mutate();

    expect(isStale('report')).toBe(true);
    expect(isStale('result')).toBe(false);
  });
});
