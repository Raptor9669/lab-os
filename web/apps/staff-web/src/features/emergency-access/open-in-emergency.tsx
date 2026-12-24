import { newIdempotencyKey } from '@labos/api-client';
import { type RestrictedRecordKind, useOpenInEmergency } from '@labos/api-client/platform';
import { Button, Field, Textarea } from '@labos/ui';
import { type SyntheticEvent, useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { EmergencyAccessPermissions } from './permissions';

/** As the server allows. */
const MIN_REASON = 10;
const MAX_REASON = 500;

interface OpenInEmergencyProps {
  recordKind: RestrictedRecordKind;
  recordId: string;
  onOpened: () => void;
}

/** Opens a record whose values the staff member's role withholds, for an hour, with a written reason (ADR-116). */
export function OpenInEmergency({ recordKind, recordId, onOpened }: OpenInEmergencyProps) {
  const { t } = useTranslation(['platform', 'common']);
  const id = useId();
  const allowed = useCan(EmergencyAccessPermissions.open);
  const [asking, setAsking] = useState(false);
  const [reason, setReason] = useState('');
  const [idempotencyKey] = useState(newIdempotencyKey);
  const open = useOpenInEmergency({ mutation: { onSuccess: onOpened } });
  if (!allowed) return null;
  if (!asking) {
    return (
      <Button
        variant="secondary"
        className="w-fit"
        onClick={() => {
          setAsking(true);
        }}
      >
        {t('emergencyAccess.open.start')}
      </Button>
    );
  }
  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    open.mutate({
      data: { recordKind, recordId, reason: reason.trim() },
      headers: { 'Idempotency-Key': idempotencyKey },
    });
  };
  return (
    <form className="flex max-w-xl flex-col gap-3" onSubmit={submit}>
      <Field
        id={`${id}-reason`}
        label={t('emergencyAccess.open.reason')}
        hint={t('emergencyAccess.open.hint')}
        required
      >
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
      {open.error === null ? null : <ProblemAlert problem={open.error} />}
      <div className="flex gap-2">
        <Button type="submit" variant="primary" disabled={reason.trim().length < MIN_REASON || open.isPending}>
          {t('emergencyAccess.open.submit')}
        </Button>
        <Button
          variant="ghost"
          onClick={() => {
            setAsking(false);
          }}
        >
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}
