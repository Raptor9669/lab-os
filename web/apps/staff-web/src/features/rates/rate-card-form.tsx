import { type ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  type RateCardDetails,
  RateCardKind,
  RateCardStatus,
  UnlistedTests,
  useChangeRateCard,
  useCreateRateCard,
} from '@labos/api-client/pricing';
import { parseRupees } from '@labos/i18n';
import { Button, ChoiceGroup, Field, Input, Textarea } from '@labos/ui';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** The longest name and reference label the server takes (server: RateCardRules). */
const NAME_LENGTH = 60;
const LABEL_LENGTH = 40;

const CLIENT_NAME_LENGTH = 200;
const ADDRESS_LENGTH = 300;
const GSTIN_LENGTH = 15;

/** The least and most a credit limit may be, in paise (server: RateCardRules). */
const LIMIT_PAISE = { min: 100, max: 10_000_000_000 } as const;

type Problem = 'nameRequired' | 'nameTaken' | 'nameTooLong' | 'labelTooLong';
type ClientProblem = 'legalNameRequired' | 'address' | 'gstin';
type ClientProblems = Partial<Record<'legalName' | 'address' | 'gstin', ClientProblem>>;
type Problems = Partial<Record<'name' | 'referenceLabel', Problem>>;

interface RateCardFormProps {
  /** The card to change; absent to make one. */
  card?: RateCardDetails;
  onSaved: (card: RateCardDetails) => void;
  onCancel: () => void;
}

/**
 * The lab admin's settings of a rate card (ADR-051): its kind, fixed once made, its name, what the
 * desk must note for a visit on it, whom its bills are made out to, and what it does with a test it has no price for. A card is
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
  const [onCredit, setOnCredit] = useState(card?.onCredit ?? false);
  const [limit, setLimit] = useState(card?.creditLimitPaise === undefined ? '' : String(card.creditLimitPaise / 100));
  const [limitInvalid, setLimitInvalid] = useState(false);
  const [legalName, setLegalName] = useState(card?.client?.legalName ?? '');
  const [address, setAddress] = useState(card?.client?.address ?? '');
  const [gstin, setGstin] = useState(card?.client?.gstin ?? '');
  const [problems, setProblems] = useState<Problems>({});
  const [clientProblems, setClientProblems] = useState<ClientProblems>({});
  const onError = (error: ApiProblem) => {
    const taken = error.errors.some((each) => each.field === 'name' && each.code === 'Taken');
    if (taken) setProblems({ name: 'nameTaken' });
    const refused = (field: string) => error.errors.some((each) => each.field === field);
    setClientProblems({
      ...(refused('client.address') ? { address: 'address' } : {}),
      ...(refused('client.gstin') ? { gstin: 'gstin' } : {}),
    });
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
        const clientGiven = [legalName, address, gstin].some((each) => each.trim() !== '');
        const unnamed = clientGiven && legalName.trim() === '';
        const limited = onCredit && limit.trim() !== '';
        const limitPaise = limited ? parseRupees(limit) : undefined;
        const wrongLimit =
          limited && (limitPaise === undefined || limitPaise < LIMIT_PAISE.min || limitPaise > LIMIT_PAISE.max);
        setLimitInvalid(wrongLimit);
        const settings = {
          name: name.trim(),
          unlistedTests: unlisted,
          onCredit,
          ...(limitPaise === undefined ? {} : { creditLimitPaise: limitPaise }),
          ...(label.trim() === '' ? {} : { referenceLabel: label.trim() }),
          ...(clientGiven
            ? {
                client: {
                  legalName: legalName.trim(),
                  ...(address.trim() === '' ? {} : { address: address.trim() }),
                  ...(gstin.trim() === '' ? {} : { gstin: gstin.trim().toUpperCase() }),
                },
              }
            : {}),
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
        setClientProblems(unnamed ? { legalName: 'legalNameRequired' } : {});
        if (Object.keys(found).length > 0 || unnamed || wrongLimit) return;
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
      {error === null ||
      problems.name === 'nameTaken' ||
      clientProblems.address !== undefined ||
      clientProblems.gstin !== undefined ? null : (
        <ProblemAlert problem={error} />
      )}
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
      <fieldset className="flex flex-col gap-4">
        <legend className="mb-1 text-sm font-medium">{t('cardForm.client.title')}</legend>
        <p className="max-w-prose text-xs text-muted-foreground">{t('cardForm.client.hint')}</p>
        <Field
          id={`${id}-client-name`}
          label={t('cardForm.client.legalName')}
          error={
            clientProblems.legalName === undefined ? undefined : t(`cardForm.problems.${clientProblems.legalName}`)
          }
        >
          {(control) => (
            <Input
              {...control}
              value={legalName}
              autoComplete="off"
              maxLength={CLIENT_NAME_LENGTH}
              className="max-w-md"
              onChange={(event) => {
                setLegalName(event.target.value);
              }}
            />
          )}
        </Field>
        <Field
          id={`${id}-client-address`}
          label={t('cardForm.client.address')}
          error={clientProblems.address === undefined ? undefined : t(`cardForm.problems.${clientProblems.address}`)}
        >
          {(control) => (
            <Textarea
              {...control}
              value={address}
              rows={3}
              maxLength={ADDRESS_LENGTH}
              className="max-w-md"
              onChange={(event) => {
                setAddress(event.target.value);
              }}
            />
          )}
        </Field>
        <Field
          id={`${id}-client-gstin`}
          label={t('cardForm.client.gstin')}
          error={clientProblems.gstin === undefined ? undefined : t(`cardForm.problems.${clientProblems.gstin}`)}
        >
          {(control) => (
            <Input
              {...control}
              value={gstin}
              autoComplete="off"
              maxLength={GSTIN_LENGTH}
              className="max-w-48 font-mono uppercase"
              onChange={(event) => {
                setGstin(event.target.value);
              }}
            />
          )}
        </Field>
      </fieldset>
      <div className="flex flex-col gap-1">
        <label className="flex items-center gap-2 text-sm font-medium">
          <input
            type="checkbox"
            className="size-5 shrink-0 accent-primary"
            aria-describedby={`${id}-credit-hint`}
            checked={onCredit}
            onChange={(event) => {
              setOnCredit(event.target.checked);
            }}
          />
          {t('cardForm.onCredit')}
        </label>
        <p id={`${id}-credit-hint`} className="text-xs text-muted-foreground">
          {t('cardForm.onCreditHint')}
        </p>
      </div>
      {onCredit ? (
        <Field
          id={`${id}-limit`}
          label={t('cardForm.creditLimit')}
          hint={t('cardForm.creditLimitHint')}
          error={limitInvalid ? t('cardForm.problems.creditLimit') : undefined}
        >
          {(control) => (
            <Input
              {...control}
              value={limit}
              inputMode="decimal"
              autoComplete="off"
              className="max-w-48"
              onChange={(event) => {
                setLimit(event.target.value);
              }}
            />
          )}
        </Field>
      ) : null}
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
