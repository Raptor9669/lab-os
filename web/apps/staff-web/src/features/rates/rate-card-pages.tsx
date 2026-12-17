import { getGetRateCardQueryKey, getListRateCardsQueryKey, useGetRateCard } from '@labos/api-client/pricing';
import { Alert, Badge, Button } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from '@tanstack/react-router';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { RATES_FEATURE, RatePermissions } from './permissions';
import { RateCardForm } from './rate-card-form';
import { RateTable } from './rate-table';

/** The lab admin makes a rate card, then sets its prices on the card's own page. */
export function NewRateCardPage() {
  const { t } = useTranslation('pricing');
  useDocumentTitle(t('cardForm.newTitle'));
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  return (
    <ScreenAccess feature={RATES_FEATURE} permission={RatePermissions.manage}>
      <div className="flex flex-col gap-6">
        <BackToRates />
        <RateCardForm
          onSaved={(card) => {
            queryClient.setQueryData(getGetRateCardQueryKey(card.id), card);
            void queryClient.invalidateQueries({ queryKey: getListRateCardsQueryKey() });
            void navigate({ to: '/rates/cards/$rateCardId', params: { rateCardId: card.id } });
          }}
          onCancel={() => void navigate({ to: '/rates' })}
        />
      </div>
    </ScreenAccess>
  );
}

export function RateCardPage() {
  return (
    <ScreenAccess feature={RATES_FEATURE} permission={RatePermissions.view}>
      <RateCardDetail />
    </ScreenAccess>
  );
}

/** A rate card's settings and every test the lab can order with its price on the card (ADR-051). */
function RateCardDetail() {
  const { t } = useTranslation(['pricing', 'common']);
  const { rateCardId } = useParams({ from: '/rates/cards/$rateCardId' });
  const canManage = useCan(RatePermissions.manage);
  const queryClient = useQueryClient();
  const card = useGetRateCard(rateCardId);
  const [changing, setChanging] = useState(false);
  const [notice, setNotice] = useState<string>();
  useDocumentTitle(card.data?.name ?? t('cards.title'));

  if (card.isError) return <ProblemAlert problem={card.error} onRetry={() => void card.refetch()} />;
  if (card.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  const details = card.data;

  return (
    <div className="flex flex-col gap-6">
      <BackToRates />
      <header className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex max-w-3xl flex-col gap-1">
          <h1 className="flex items-center gap-3 text-xl font-semibold">
            {details.name}
            <Badge tone={details.status === 'active' ? 'success' : 'neutral'}>
              {t(`cards.statuses.${details.status}`)}
            </Badge>
          </h1>
          <p className="text-muted-foreground">
            {t(`cards.kinds.${details.kind}`)} · {t(`cards.unlisted.${details.unlistedTests}`)}
            {details.referenceLabel === undefined ? null : (
              <> · {t('cards.asksFor', { label: details.referenceLabel })}</>
            )}
          </p>
        </div>
        {canManage && !changing ? (
          <Button
            variant="secondary"
            onClick={() => {
              setChanging(true);
              setNotice(undefined);
            }}
          >
            {t('cards.change')}
          </Button>
        ) : null}
      </header>
      {changing ? (
        <RateCardForm
          card={details}
          onSaved={(saved) => {
            queryClient.setQueryData(getGetRateCardQueryKey(saved.id), saved);
            void queryClient.invalidateQueries({ queryKey: getListRateCardsQueryKey() });
            setChanging(false);
            setNotice(t('cardForm.saved', { name: saved.name }));
          }}
          onCancel={() => {
            setChanging(false);
          }}
        />
      ) : null}
      {notice === undefined ? null : <Alert tone="success">{notice}</Alert>}
      {details.status === 'retired' ? <Alert tone="info">{t('cards.retiredNote')}</Alert> : null}
      {details.items.length === 0 ? (
        <p className="text-muted-foreground">{t('rates.empty')}</p>
      ) : (
        <RateTable items={details.items} canManage={canManage} cardId={details.id} onNotice={setNotice} />
      )}
    </div>
  );
}

function BackToRates() {
  const { t } = useTranslation('pricing');
  return (
    <Link to="/rates" className="w-fit text-sm text-muted-foreground underline-offset-4 hover:underline">
      {t('list.back')}
    </Link>
  );
}
