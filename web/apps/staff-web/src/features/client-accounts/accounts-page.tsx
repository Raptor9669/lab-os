import { type ClientAccount, useListClientAccounts } from '@labos/api-client/billing';
import { formatDateTime, formatRupees } from '@labos/i18n';
import {
  Badge,
  Card,
  CardContent,
  CardHeader,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { BILLS_FEATURE } from '../bills/permissions';
import { RegisterPermissions } from '../registers/permissions';

/** What each client owes now, the most first, each with its statement (ADR-156). */
export function ClientAccountsPage() {
  const { t } = useTranslation('billing');
  useDocumentTitle(t('clientAccounts.title'));
  return (
    <ScreenAccess feature={BILLS_FEATURE} readable permission={RegisterPermissions.view}>
      <Card>
        <CardHeader className="flex flex-col gap-2">
          <h1 className="text-xl font-semibold">{t('clientAccounts.title')}</h1>
          <p className="max-w-prose text-muted-foreground">{t('clientAccounts.intro')}</p>
        </CardHeader>
        <CardContent>
          <Accounts />
        </CardContent>
      </Card>
    </ScreenAccess>
  );
}

function Accounts() {
  const { t } = useTranslation(['billing', 'common']);
  const accounts = useListClientAccounts();
  if (accounts.isError) return <ProblemAlert problem={accounts.error} onRetry={() => void accounts.refetch()} />;
  if (accounts.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  if (accounts.data.items.length === 0) return <p>{t('clientAccounts.none')}</p>;
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('clientAccounts.columns.client')}</TableHeader>
          <TableHeader className="text-right">{t('clientAccounts.columns.bills')}</TableHeader>
          <TableHeader>{t('clientAccounts.columns.oldest')}</TableHeader>
          <TableHeader className="text-right">{t('clientAccounts.columns.due')}</TableHeader>
          <TableHeader className="text-right">{t('clientAccounts.columns.limit')}</TableHeader>
        </tr>
      </TableHead>
      <TableBody>
        {accounts.data.items.map((account) => (
          <AccountRow key={account.rateCardId} account={account} />
        ))}
      </TableBody>
    </Table>
  );
}

function AccountRow({ account }: { account: ClientAccount }) {
  const { t } = useTranslation('billing');
  const clock = useLabClock();
  return (
    <TableRow>
      <TableCell>
        <Link
          to="/client-accounts/$rateCardId"
          params={{ rateCardId: account.rateCardId }}
          className="font-medium text-primary underline-offset-4 hover:underline"
        >
          {account.rateCard}
        </Link>
        {account.client === undefined ? null : (
          <span className="block text-sm text-muted-foreground">{account.client.legalName}</span>
        )}
      </TableCell>
      <TableCell className="text-right tabular-nums">{account.count}</TableCell>
      <TableCell>{account.oldestIssuedAt === undefined ? '' : formatDateTime(account.oldestIssuedAt, clock)}</TableCell>
      <TableCell className="text-right tabular-nums">{formatRupees(account.duePaise)}</TableCell>
      <TableCell className="text-right tabular-nums">
        {account.creditLimitPaise === undefined ? '' : formatRupees(account.creditLimitPaise)}
        {account.overLimit ? (
          <Badge tone="warning" className="ml-2">
            {t('clientAccounts.overLimit')}
          </Badge>
        ) : null}
      </TableCell>
    </TableRow>
  );
}
