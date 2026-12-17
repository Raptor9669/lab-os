import { type ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  type RateCardDetails,
  RateCardKind,
  RateCardStatus,
  UnlistedTests,
  useChangeRateCard,
  useCreateRateCard,
} from '@labos/api-client/pricing';
import { Button, ChoiceGroup, Field, Input } from '@labos/ui';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** The longest name and reference label the server takes (server: RateCardRules). */
const NAME_LENGTH = 60;
const LABEL_LENGTH = 40;

type Problem = 'nameRequired' | 'nameTaken' | 'nameTooLong' | 'labelTooLong';
type Problems = Partial<Record<'name' | 'referenceLabel', Problem>>;

interface RateCardFormProps {
  /** The card to change; absent to make one. */
  card?: RateCardDetails;
  onSaved: (card: RateCardDetails) => void;
  onCancel: () => void;
}

/**
 * The lab admin's settings of a rate card (ADR-051): its kind, fixed once made, its name, what the
 * desk must note for a visit on it, and what it does with a test it has no price for. A card is
 * retired, never deleted. One key covers a new card's form, so a retry never makes it twice.
 */
export function RateCardForm({ card, onSaved, onCancel }: RateCardFormProps) {
  const { t } = useTranslation(['pricing', 'common']);
  const id = useId();
  const nameInput = useRef<HTMLInputElement>(null);
  const [idempotencyKey] = useState(newIdempotencyKey);
  const [kind, setKind] = useState<RateCardKind>(card?.kind ?? RateCardKind.scheme);
  const [name, setName] = useState(card?.name ?? '');
  const [label, setLabel] = useState(card?.referenceLabel ?? '');
  const [unlisted, setUnlisted] = useState<UnlistedTests>(card?.unlistedTests ?? UnlistedTests.refused);
  const [status, setStatus] = useState<RateCardStatus>(card?.status ?? RateCardStatus.active);
  const [problems, setProblems] = useState<Problems>({});
  const onError = (error: ApiProblem) => {
    const taken = error.errors.some((each) => each.field === 'name' && each.code === 'Taken');
    if (taken) setProblems({ name: 'nameTaken' });
  };
  const create = useCreateRateCard({ mutation: { onSuccess: onSaved, onError } });
  const change = useChangeRateCard({ mutation: { onSuccess: onSaved, onError } });
  const error = card === undefined ? create.error : change.error;
  const saving = create.isPending || change.isPending;

  useEffect(() => {
    nameInput.current?.focus();
  }, []);

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex max-w-3xl flex-col gap-4 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const settings = {
          name: name.trim(),
          unlistedTests: unlisted,
          ...(label.trim() === '' ? {} : { referenceLabel: label.trim() }),
        };
        const found: Problems = {
          ...(settings.name === ''
            ? { name: 'nameRequired' }
            : settings.name.length > NAME_LENGTH
              ? { name: 'nameTooLong' }
              : {}),
          ...((settings.referenceLabel?.length ?? 0) > LABEL_LENGTH ? { referenceLabel: 'labelTooLong' } : {}),
        };
        setProblems(found);
        if (Object.keys(found).length > 0) return;
        if (card === undefined) {
          create.mutate({ data: { ...settings, kind }, headers: { 'Idempotency-Key': idempotencyKey } });
        } else {
          change.mutate({
            rateCardId: card.id,
            data: { ...settings, status },
            headers: { 'If-Match': `"${String(card.version)}"` },
          });
        }
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {card === undefined ? t('cardForm.newTitle') : t('cardForm.changeTitle', { name: card.name })}
      </h2>
      {error === null || problems.name === 'nameTaken' ? null : <ProblemAlert problem={error} />}
      {card === undefined ? (
        <ChoiceGroup<RateCardKind>
          name={`${id}-kind`}
          legend={t('cardForm.kind')}
          choices={Object.values(RateCardKind).map((each) => ({ value: each, label: t(`cards.kinds.${each}`) }))}
          value={kind}
          onChange={setKind}
        />
      ) : null}
      <Field
        id={`${id}-name`}
        label={t('cardForm.name')}
        hint={t('cardForm.nameHint')}
        error={problems.name === undefined ? undefined : t(`cardForm.problems.${problems.name}`)}
        required
      >
        {(control) => (
          <Input
            {...control}
            ref={nameInput}
            value={name}
            autoComplete="off"
            className="max-w-md"
            onChange={(event) => {
              setName(event.target.value);
            }}
          />
        )}
      </Field>
      <Field
        id={`${id}-label`}
        label={t('cardForm.referenceLabel')}
        hint={t('cardForm.referenceLabelHint')}
        error={problems.referenceLabel === undefined ? undefined : t(`cardForm.problems.${problems.referenceLabel}`)}
      >
        {(control) => (
          <Input
            {...control}
            value={label}
            autoComplete="off"
            className="max-w-md"
            onChange={(event) => {
              setLabel(event.target.value);
            }}
          />
        )}
      </Field>
      <ChoiceGroup<UnlistedTests>
        name={`${id}-unlisted`}
        legend={t('cardForm.unlisted')}
        choices={Object.values(UnlistedTests).map((each) => ({
          value: each,
          label: t(`cardForm.unlistedChoices.${each}`),
        }))}
        value={unlisted}
        onChange={setUnlisted}
      />
      {card === undefined ? null : (
        <ChoiceGroup<RateCardStatus>
          name={`${id}-status`}
          legend={t('cardForm.status')}
          choices={Object.values(RateCardStatus).map((each) => ({
            value: each,
            label: t(`cardForm.statusChoices.${each}`),
          }))}
          value={status}
          onChange={setStatus}
        />
      )}
      <div className="flex gap-3">
        <Button type="submit" disabled={saving}>
          {saving ? t('cardForm.saving') : card === undefined ? t('cardForm.create') : t('cardForm.save')}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t('price.cancel')}
        </Button>
      </div>
    </form>
  );
}
