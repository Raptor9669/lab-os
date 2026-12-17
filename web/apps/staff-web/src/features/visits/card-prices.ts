import type { ApiProblem } from '@labos/api-client';
import { type RateCardDetails, type RateItem, useGetRateCard } from '@labos/api-client/pricing';
import { useMemo } from 'react';

/** A rate card reference as the server takes it (server: RateCardReferences): 1–40 characters. */
export const RATE_CARD_REFERENCE = /^[A-Za-z0-9][A-Za-z0-9 ./-]{0,39}$/;

/** A test's price for a visit, and whether it is the walk-in price on a card that allows it. */
export interface CardPrice {
  amountPaise: number;
  atWalkInRate: boolean;
}

interface CardPrices {
  /** The card chosen, once loaded; absent at the walk-in rate. */
  card: RateCardDetails | undefined;
  /** The test's price now, or nothing when it can't be ordered at this rate. */
  of: (testId: string) => CardPrice | undefined;
  loading: boolean;
  error: ApiProblem | null;
}

/**
 * The prices the desk sees while choosing tests: the card's own, then the walk-in price where the
 * card charges it for a test it doesn't list (ADR-051), or the walk-in price with no card. The quote
 * the server gives stays the price the visit is made at.
 */
export function useCardPrices(cardId: string | undefined, walkIn: readonly RateItem[]): CardPrices {
  const details = useGetRateCard(cardId ?? '', { query: { enabled: cardId !== undefined } });
  const card = cardId === undefined ? undefined : details.data;
  const of = useMemo(() => {
    const walkInPrices = new Map(walkIn.map((item) => [item.testId, item.current?.amountPaise]));
    const cardPrices = new Map(card?.items.map((item) => [item.testId, item.current?.amountPaise]));
    const fallBack = card === undefined || card.unlistedTests === 'walk_in';
    return (testId: string): CardPrice | undefined => {
      const onCard = cardPrices.get(testId);
      if (onCard !== undefined) return { amountPaise: onCard, atWalkInRate: false };
      const atWalkIn = fallBack ? walkInPrices.get(testId) : undefined;
      return atWalkIn === undefined ? undefined : { amountPaise: atWalkIn, atWalkInRate: card !== undefined };
    };
  }, [card, walkIn]);
  return {
    card,
    of,
    loading: cardId !== undefined && details.isPending,
    error: cardId === undefined ? null : details.error,
  };
}
