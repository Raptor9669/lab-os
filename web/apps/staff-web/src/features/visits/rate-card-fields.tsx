import type { RateCardSummary } from '@labos/api-client/pricing';
import { Field, Input, Select } from '@labos/ui';
import { useId } from 'react';
import { useTranslation } from 'react-i18next';

/** What can be wrong with the reference a card asks for. */
export type ReferenceProblem = 'required' | 'format';

interface RateCardFieldsProps {
  cards: readonly RateCardSummary[];
  /** The card chosen; empty for the walk-in rate. */
  cardId: string;
  reference: string;
  problem: ReferenceProblem | undefined;
  onChange: (cardId: string, reference: string) => void;
}

/** The rate card a visit is priced on, with the reference the card asks the desk for (ADR-051). */
export function RateCardFields({ cards, cardId, reference, problem, onChange }: RateCardFieldsProps) {
  const { t } = useTranslation('orders');
  const id = useId();
  const label = cards.find((card) => card.id === cardId)?.referenceLabel;
  return (
    <div className="flex flex-wrap items-start gap-4">
      <Field id={`${id}-card`} label={t('newVisit.rateCard')} hint={t('newVisit.rateCardHint')} className="max-w-sm">
        {(control) => (
          <Select
            {...control}
            value={cardId}
            onChange={(event) => {
              onChange(event.target.value, '');
            }}
          >
            <option value="">{t('newVisit.walkIn')}</option>
            {cards.map((card) => (
              <option key={card.id} value={card.id}>
                {card.name}
              </option>
            ))}
          </Select>
        )}
      </Field>
      {label === undefined ? null : (
        <Field
          id={`${id}-reference`}
          label={label}
          error={problem === undefined ? undefined : t(`newVisit.reference.${problem}`, { label })}
          required
          className="max-w-sm"
        >
          {(control) => (
            <Input
              {...control}
              value={reference}
              autoComplete="off"
              maxLength={60}
              onChange={(event) => {
                onChange(cardId, event.target.value);
              }}
            />
          )}
        </Field>
      )}
    </div>
  );
}
