import { newIdempotencyKey } from '@labos/api-client';
import { getListLegalHoldsQueryKey, type NewLegalHold, usePlaceLegalHold } from '@labos/api-client/platform';
import { Button, Field, Input, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { type ReactNode, type SyntheticEvent, useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** As the server allows. */
export const MAX_REASON = 500;
const MAX_REFERENCE = 100;

interface HoldFormProps {
  /** What the hold is on; undefined until it is chosen. */
  on: Pick<NewLegalHold, 'patientId'> | Pick<NewLegalHold, 'scheduleKey'> | undefined;
  /** The field that chooses it, where the screen doesn't already say. */
  children?: ReactNode;
  onPlaced?: () => void;
}

/** Places a legal hold (ADR-115), with a reason and the case's number if it has one. */
export function HoldForm({ on, children, onPlaced }: HoldFormProps) {
  const { t } = useTranslation('platform');
  const id = useId();
  const queryClient = useQueryClient();
  const [reason, setReason] = useState('');
  const [reference, setReference] = useState('');
  const [idempotencyKey, setIdempotencyKey] = useState(newIdempotencyKey);
  const place = usePlaceLegalHold({
    mutation: {
      onSuccess: () => {
        setReason('');
        setReference('');
        setIdempotencyKey(newIdempotencyKey());
        void queryClient.invalidateQueries({ queryKey: getListLegalHoldsQueryKey() });
        onPlaced?.();
      },
    },
  });

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    if (on === undefined) return;
    const number = reference.trim();
    place.mutate({
      data: { ...on, reason: reason.trim(), ...(number === '' ? {} : { reference: number }) },
      headers: { 'Idempotency-Key': idempotencyKey },
    });
  };

  return (
    <form className="flex max-w-xl flex-col gap-4" onSubmit={submit}>
      {children}
      <Field id={`${id}-reason`} label={t('legalHolds.place.reason')} hint={t('legalHolds.place.reasonHint')} required>
        {(control) => (
          <Textarea
            {...control}
            value={reason}
            maxLength={MAX_REASON}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      <Field id={`${id}-reference`} label={t('legalHolds.place.reference')}>
        {(control) => (
          <Input
            {...control}
            value={reference}
            maxLength={MAX_REFERENCE}
            autoComplete="off"
            onChange={(event) => {
              setReference(event.target.value);
            }}
          />
        )}
      </Field>
      {place.error === null ? null : <ProblemAlert problem={place.error} />}
      <div>
        <Button type="submit" variant="primary" disabled={on === undefined || reason.trim() === '' || place.isPending}>
          {t('legalHolds.place.submit')}
        </Button>
      </div>
    </form>
  );
}
