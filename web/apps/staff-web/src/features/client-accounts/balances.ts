import type { ClientStatement, ClientStatementEntry } from '@labos/api-client/billing';

/** Each entry of [statement] with what the client owed once it had happened, from the opening balance on. */
export function withBalances(
  statement: Pick<ClientStatement, 'openingPaise' | 'items'>,
): { entry: ClientStatementEntry; balancePaise: number }[] {
  let balancePaise = statement.openingPaise;
  return statement.items.map((entry) => {
    balancePaise += entry.amountPaise;
    return { entry, balancePaise };
  });
}
