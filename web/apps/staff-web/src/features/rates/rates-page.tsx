import { useOutcome } from '@labos/api-client/outcomes';
import { type RateCardSummary, useGetWalkInRates, useListRateCards } from '@labos/api-client/pricing';
import { Alert, Badge, Button, Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { RATES_FEATURE, RatePermissions } from './permissions';
import { PriceTables } from './rate-table';

export function RatesPage() {
  const { t } = useTranslation('pricing');
  useDocumentTitle(t('rates.title'));
  return (
    <ScreenAccess feature={RATES_FEATURE} readable permission={RatePermissions.view}>
      <WalkInRates />
      <RateCards />
    </ScreenAccess>
  );
}

/**
 * Every test the lab can order, by code, with its walk-in price now and the next change scheduled.
 * The admin changes a price in place, from now or from a later day.
 */
function WalkInRates() {
  const { t } = useTranslation(['pricing', 'common']);
  const canManage = useCan(RatePermissions.manage);
  const rates = useGetWalkInRates();
  const [notice, setNotice] = useOutcome();

  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex max-w-3xl flex-col gap-1">
          <h1 className="text-xl font-semibold">{t('rates.title')}</h1>
          <p className="text-muted-foreground">{t('rates.intro')}</p>
        </div>
        <Button asChild variant="secondary">
          <Link to="/rates/list">{t('rates.printList')}</Link>
        </Button>
      </header>
      {notice === undefined ? null : <Alert tone="success">{notice}</Alert>}
      {rates.isError ? (
        <ProblemAlert problem={rates.error} onRetry={() => void rates.refetch()} />
      ) : rates.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : (
        <PriceTables card={rates.data} canManage={canManage} onNotice={setNotice} />
      )}
    </div>
  );
}

/** The lab's rate cards for schemes, companies, B2B clients and camps, in use first (ADR-051). */
function RateCards() {
  const { t } = useTranslation(['pricing', 'common']);
  const canManage = useCan(RatePermissions.manage);
  const cards = useListRateCards();
  const ordered = [...(cards.data?.items ?? [])].sort(
    (one, other) => Number(one.status === 'retired') - Number(other.status === 'retired'),
  );

  return (
    <section aria-labelledby="rate-cards-title" className="mt-10 flex flex-col gap-4">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex max-w-3xl flex-col gap-1">
          <h2 id="rate-cards-title" className="text-lg font-semibold">
            {t('cards.title')}
          </h2>
          <p className="text-muted-foreground">{t('cards.intro')}</p>
        </div>
        {canManage ? (
          <Button asChild variant="secondary">
            <Link to="/rates/cards/new">{t('cards.new')}</Link>
          </Button>
        ) : null}
      </header>
      {cards.isError ? (
        <ProblemAlert problem={cards.error} onRetry={() => void cards.refetch()} />
      ) : cards.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : ordered.length === 0 ? (
        <p className="text-muted-foreground">{t('cards.empty')}</p>
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('cards.columns.name')}</TableHeader>
              <TableHeader>{t('cards.columns.kind')}</TableHeader>
              <TableHeader>{t('cards.columns.unlisted')}</TableHeader>
              <TableHeader>{t('cards.columns.status')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {ordered.map((card) => (
              <CardRow key={card.id} card={card} />
            ))}
          </TableBody>
        </Table>
      )}
    </section>
  );
}

function CardRow({ card }: { card: RateCardSummary }) {
  const { t } = useTranslation('pricing');
  return (
    <TableRow>
      <TableCell className="font-medium">
        <Link
          to="/rates/cards/$rateCardId"
          params={{ rateCardId: card.id }}
          className="underline-offset-4 hover:underline"
        >
          {card.name}
        </Link>
      </TableCell>
      <TableCell>{t(`cards.kinds.${card.kind}`)}</TableCell>
      <TableCell>
        {t(`cards.unlisted.${card.unlistedTests}`)}
        {card.onCredit ? <span className="block text-sm text-muted-foreground">{t('cards.onCredit')}</span> : null}
      </TableCell>
      <TableCell>
        <Badge tone={card.status === 'active' ? 'success' : 'neutral'}>{t(`cards.statuses.${card.status}`)}</Badge>
      </TableCell>
    </TableRow>
  );
}
