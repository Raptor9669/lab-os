import type { ApiProblem } from '@labos/api-client';

/** The longest reason a merge or its undoing takes (server: MergeTerms). */
export const MAX_MERGE_REASON = 500;

export type ReasonProblem = 'Required' | 'Size';

/** Why [entered] can't be a merge's reason, before it is sent; undefined when it can. */
export function reasonProblem(entered: string): ReasonProblem | undefined {
  const reason = entered.trim();
  if (reason === '') return 'Required';
  return reason.length > MAX_MERGE_REASON ? 'Size' : undefined;
}

/** The reason the server gave at [field] of an invalid merge, if it named one. */
export function mergeFieldProblem(problem: ApiProblem | null, field: string): string | undefined {
  if (problem?.code !== 'IDENTITY_MERGE_INVALID') return undefined;
  return problem.errors.find((error) => error.field === field)?.code;
}
