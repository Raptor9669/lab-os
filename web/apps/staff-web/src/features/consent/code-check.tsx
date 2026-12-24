import { newIdempotencyKey } from '@labos/api-client';
import { MessageChannel, type MobileCheck, useSendMobileCheck } from '@labos/api-client/consent';
import type { Patient } from '@labos/api-client/identity';
import { formatDateTime } from '@labos/i18n';
import { Alert, Button, ChoiceGroup, Field, Input } from '@labos/ui';
import { type RefObject, useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { formatMobile } from '../patients/format';

/** A one-time code is six digits. */
export const CODE = /^[0-9]{6}$/;
export const CODE_WRONG = 'CONSENT_CODE_WRONG';

export interface CodeCheckProps {
  patient: Patient;
  /** The numbers on their record the code may go to. */
  contacts: Patient['contacts'];
  /** The language the message with the code is written in. */
  language: string;
  /** The code sent last, once there is one. */
  check: MobileCheck | undefined;
  onSent: (check: MobileCheck) => void;
  code: string;
  /** Receives the code as typed, digits only. */
  onCodeChange: (code: string) => void;
  codeError: string | undefined;
  codeInput: RefObject<HTMLInputElement | null>;
}

/**
 * Sends the patient a one-time code to a number on their record, and takes the code they read out:
 * the step that confirms their consent, or their identity for a rights request (ADR-030, ADR-033).
 * The form around it submits the code.
 */
export function CodeCheck({
  patient,
  contacts,
  language,
  check,
  onSent,
  code,
  onCodeChange,
  codeError,
  codeInput,
}: CodeCheckProps) {
  const { t } = useTranslation(['consent', 'identity']);
  const clock = useLabClock();
  const [mobile, setMobile] = useState(contacts[0]?.mobile);
  const [channel, setChannel] = useState<MessageChannel>(MessageChannel.sms);
  const send = useSendMobileCheck({ mutation: { onSuccess: onSent } });

  // The patient reads out the code as soon as it is sent.
  useEffect(() => {
    if (check !== undefined) codeInput.current?.focus();
  }, [check, codeInput]);

  const sendCode = () => {
    if (mobile === undefined) return;
    send.mutate({
      patientId: patient.id,
      data: { mobile, channel, language },
      headers: { 'Idempotency-Key': newIdempotencyKey() },
    });
  };

  return (
    <>
      <ChoiceGroup
        name="mobile"
        legend={t('code.mobile')}
        choices={contacts.map((contact) => ({
          value: contact.mobile,
          label: `${formatMobile(contact.mobile)} (${t(`identity:relationship.${contact.relationship}`)})`,
        }))}
        value={mobile}
        onChange={setMobile}
      />
      <ChoiceGroup
        name="channel"
        legend={t('code.channel')}
        choices={Object.values(MessageChannel).map((value) => ({ value, label: t(`code.channels.${value}`) }))}
        value={channel}
        onChange={setChannel}
      />
      <Button
        variant={check === undefined ? 'primary' : 'secondary'}
        className="w-fit"
        disabled={send.isPending}
        onClick={sendCode}
      >
        {send.isPending ? t('code.sending') : check === undefined ? t('code.send') : t('code.sendAgain')}
      </Button>
      {send.error === null ? null : <ProblemAlert problem={send.error} />}
      {check === undefined ? null : (
        <>
          <Alert tone="info">
            {t('code.sent', {
              lastFour: check.mobileLastFour,
              channel: t(`code.channels.${check.channel}`),
              time: formatDateTime(check.expiresAt, clock),
            })}
          </Alert>
          <Field
            id="code"
            label={t('code.label')}
            hint={t('code.hint')}
            error={codeError}
            required
            className="max-w-xs"
          >
            {(control) => (
              <Input
                {...control}
                ref={codeInput}
                value={code}
                onChange={(event) => {
                  onCodeChange(event.target.value.replace(/\D/g, ''));
                }}
                inputMode="numeric"
                autoComplete="one-time-code"
                maxLength={6}
                className="font-mono tracking-widest"
              />
            )}
          </Field>
        </>
      )}
    </>
  );
}
