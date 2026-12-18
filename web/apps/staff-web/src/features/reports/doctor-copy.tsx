import { newIdempotencyKey } from '@labos/api-client';
import { useChangePractitionerMobile } from '@labos/api-client/identity';
import {
  DeliveryChannel,
  DeliveryLanguage,
  type DeliveryReferrer,
  getListDeliveriesQueryKey,
  useDeliverReportToDoctor,
} from '@labos/api-client/reporting';
import { Alert, Button, ChoiceGroup, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useCan } from '../../app/session';
import { ProblemAlert } from '../../app/problem-alert';
import { PractitionerPermissions } from '../practitioners/permissions';
import { languageName } from '../privacy-notice/notice-document';

/** The doctor's copy goes by WhatsApp or SMS, never by email (ADR-080, ADR-081). */
const DOCTOR_CHANNELS = [DeliveryChannel.whatsapp, DeliveryChannel.sms];

/** Ten digits starting 6 to 9, once spaces and hyphens are dropped (server: PractitionerTerms.mobile). */
const MOBILE = /^[6-9]\d{9}$/;

/**
 * The doctor's copy (REQ-REPT-022, ADR-080): at the patient's asking, the signed report's link goes to
 * the visit's referring doctor, at the number the lab has for them, and opens with a code sent there.
 * A report with a sensitive test isn't sent: its release is the patient's own. Until the lab has the
 * doctor's number, the desk can give it here.
 */
export function DoctorCopy({
  visitId,
  referrer,
  sensitive,
  language,
}: {
  visitId: string;
  referrer: DeliveryReferrer;
  sensitive: boolean;
  language: DeliveryLanguage;
}) {
  const { t } = useTranslation('reporting');
  const headingId = useId();
  const doctor = referrer.qualification === undefined ? referrer.name : `${referrer.name}, ${referrer.qualification}`;
  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-3">
      <h3 id={headingId} className="font-medium">
        {t('doctorCopy.title', { doctor })}
      </h3>
      {sensitive ? (
        <Alert tone="info">{t('doctorCopy.sensitive')}</Alert>
      ) : referrer.lastFour === undefined ? (
        <DoctorMobile visitId={visitId} referrer={referrer} />
      ) : (
        <SendToDoctor visitId={visitId} lastFour={referrer.lastFour} language={language} />
      )}
    </section>
  );
}

function DoctorMobile({ visitId, referrer }: { visitId: string; referrer: DeliveryReferrer }) {
  const { t } = useTranslation('reporting');
  const id = useId();
  const queryClient = useQueryClient();
  const canGive = useCan(PractitionerPermissions.register);
  const [mobile, setMobile] = useState('');
  const [invalid, setInvalid] = useState(false);
  const give = useChangePractitionerMobile({
    mutation: { onSuccess: () => void queryClient.invalidateQueries({ queryKey: getListDeliveriesQueryKey(visitId) }) },
  });
  if (!canGive) return <Alert tone="info">{t('doctorCopy.noMobile')}</Alert>;
  return (
    <form
      noValidate
      className="flex flex-col gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        const digits = mobile.replace(/[\s-]/g, '');
        setInvalid(!MOBILE.test(digits));
        if (!MOBILE.test(digits)) return;
        give.mutate({ practitionerId: referrer.practitionerId, data: { mobile: digits } });
      }}
    >
      <p className="text-muted-foreground">{t('doctorCopy.noMobile')}</p>
      <Field
        id={`${id}-mobile`}
        label={t('doctorCopy.mobile')}
        hint={t('doctorCopy.mobileHint')}
        error={invalid ? t('doctorCopy.mobileInvalid') : undefined}
        required
      >
        {(control) => (
          <Input
            {...control}
            inputMode="tel"
            autoComplete="off"
            className="max-w-48"
            value={mobile}
            onChange={(event) => {
              setMobile(event.target.value);
            }}
          />
        )}
      </Field>
      {give.error === null ? null : <ProblemAlert problem={give.error} />}
      <Button type="submit" variant="secondary" className="w-fit" disabled={give.isPending}>
        {t('doctorCopy.saveMobile')}
      </Button>
    </form>
  );
}

/** Each send is a new delivery with a link of its own, so each press gets its own idempotency key. */
function SendToDoctor({
  visitId,
  lastFour,
  language: initialLanguage,
}: {
  visitId: string;
  lastFour: string;
  language: DeliveryLanguage;
}) {
  const { t } = useTranslation('reporting');
  const id = useId();
  const queryClient = useQueryClient();
  const [channel, setChannel] = useState<DeliveryChannel>(DeliveryChannel.whatsapp);
  const [language, setLanguage] = useState<DeliveryLanguage>(initialLanguage);
  const [sent, setSent] = useState(false);
  const send = useDeliverReportToDoctor({
    mutation: {
      onSuccess: () => {
        setSent(true);
        void queryClient.invalidateQueries({ queryKey: getListDeliveriesQueryKey(visitId) });
      },
    },
  });
  return (
    <form
      noValidate
      className="flex flex-col gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        setSent(false);
        send.mutate({ visitId, data: { channel, language }, headers: { 'Idempotency-Key': newIdempotencyKey() } });
      }}
    >
      {sent ? <Alert tone="success">{t('doctorCopy.sent', { lastFour })}</Alert> : null}
      <p className="text-muted-foreground">{t('doctorCopy.intro', { lastFour })}</p>
      <ChoiceGroup
        name={`${id}-channel`}
        legend={t('delivery.send.channel')}
        choices={DOCTOR_CHANNELS.map((value) => ({ value, label: t(`delivery.channels.${value}`) }))}
        value={channel}
        onChange={setChannel}
      />
      <ChoiceGroup
        name={`${id}-language`}
        legend={t('delivery.send.language')}
        choices={Object.values(DeliveryLanguage).map((value) => ({
          value,
          label: <span lang={value}>{languageName(value)}</span>,
        }))}
        value={language}
        onChange={setLanguage}
      />
      {send.error === null ? null : <ProblemAlert problem={send.error} />}
      <Button type="submit" className="w-fit" disabled={send.isPending}>
        {send.isPending ? t('delivery.send.sending') : t('doctorCopy.send')}
      </Button>
    </form>
  );
}
