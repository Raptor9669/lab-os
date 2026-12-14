import { newIdempotencyKey } from '@labos/api-client';
import {
  type ConsentCapture,
  type ConsentChoices,
  getGetNoticeQueryKey,
  getGetPatientConsentsQueryKey,
  MessageChannel,
  type MobileCheck,
  type NoticeVersion,
  useCaptureConsent,
  useSendMobileCheck,
} from '@labos/api-client/consent';
import { type Patient, useGetPatient } from '@labos/api-client/identity';
import { formatDateTime } from '@labos/i18n';
import { Alert, Badge, Button, ChoiceGroup, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link, useParams } from '@tanstack/react-router';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert, useProblemMessage } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { formatMobile, languageOfScript } from '../patients/format';
import { purposeTitles, useLatestNotice } from '../privacy-notice/latest-notice';
import { NoticeDocument } from '../privacy-notice/notice-document';
import { ConsentPermissions, PATIENT_NOTICE } from '../privacy-notice/permissions';
import { statusTones } from './patient-consents';

const CODE = /^[0-9]{6}$/;
const CODE_WRONG = 'CONSENT_CODE_WRONG';
const NOTICE_SUPERSEDED = 'CONSENT_NOTICE_VERSION_SUPERSEDED';

export function ConsentCapturePage() {
  const { patientId } = useParams({ from: '/patients/$patientId/consent' });
  return (
    <ScreenAccess permission={ConsentPermissions.captureConsent}>
      <Capture patientId={patientId} />
    </ScreenAccess>
  );
}

/**
 * The patient reads the lab's notice on the desk tablet, ticks the purposes they agree to, and
 * confirms with a code sent to a mobile number on their record (guide §19, 1a.2; ADR-030).
 */
function Capture({ patientId }: { patientId: string }) {
  const { t } = useTranslation(['consent', 'common']);
  const queryClient = useQueryClient();
  const patient = useGetPatient(patientId);
  const notice = useLatestNotice();
  // Kept here, so a code sent before a newer notice was published still confirms the new choices.
  const [check, setCheck] = useState<MobileCheck>();
  const [recorded, setRecorded] = useState<ConsentCapture>();
  const [superseded, setSuperseded] = useState(false);
  const heading = useRef<HTMLHeadingElement>(null);
  useDocumentTitle(t('consents.title'));

  // Lands keyboard and screen reader users on the screen, not on the record they came from.
  useEffect(() => {
    heading.current?.focus();
  }, []);

  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-col gap-1">
        <h1 ref={heading} tabIndex={-1} className="text-xl font-semibold outline-none">
          {t('consents.title')}
        </h1>
        {patient.data === undefined ? null : (
          <p>
            <span lang={languageOfScript(patient.data.nameScript)}>{patient.data.fullName}</span>{' '}
            <span className="font-mono text-sm text-muted-foreground">{patient.data.patientNumber}</span>
          </p>
        )}
      </header>
      {patient.isError ? (
        <ProblemAlert problem={patient.error} />
      ) : notice.status === 'failed' ? (
        <ProblemAlert problem={notice.problem} />
      ) : patient.isPending || notice.status === 'loading' ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : notice.status === 'unpublished' ? (
        <Alert tone="info">{t('notice.none')}</Alert>
      ) : recorded !== undefined ? (
        <Receipt capture={recorded} version={notice.version} />
      ) : patient.data.contacts.length === 0 ? (
        <Alert tone="warning">{t('capture.noMobile')}</Alert>
      ) : (
        <>
          {superseded ? <Alert tone="warning">{t(`common:errors.${NOTICE_SUPERSEDED}`)}</Alert> : null}
          <CaptureForm
            // A newer version starts the choices again: its purposes may differ.
            key={notice.version.number}
            patient={patient.data}
            version={notice.version}
            check={check}
            onSent={setCheck}
            onRecorded={(capture) => {
              void queryClient.invalidateQueries({ queryKey: getGetPatientConsentsQueryKey(patientId) });
              setRecorded(capture);
            }}
            onSuperseded={() => {
              setSuperseded(true);
              void queryClient.invalidateQueries({ queryKey: getGetNoticeQueryKey(PATIENT_NOTICE) });
            }}
          />
        </>
      )}
      <Button asChild variant="ghost" className="w-fit">
        <Link to="/patients/$patientId" params={{ patientId }}>
          {t('capture.back')}
        </Link>
      </Button>
    </div>
  );
}

interface CaptureFormProps {
  patient: Patient;
  version: NoticeVersion;
  /** The latest code sent, whose code the patient enters. */
  check: MobileCheck | undefined;
  onSent: (check: MobileCheck) => void;
  onRecorded: (capture: ConsentCapture) => void;
  onSuperseded: () => void;
}

/**
 * Nothing is ticked until the patient ticks it. Each press of "send" sends a new code. A recording
 * keeps its idempotency key while the choices and code stay the same, so a retry after a lost reply
 * records once.
 */
function CaptureForm({ patient, version, check, onSent, onRecorded, onSuperseded }: CaptureFormProps) {
  const { t } = useTranslation(['consent', 'identity', 'common']);
  const clock = useLabClock();
  const message = useProblemMessage();
  const choicesId = useId();
  const confirmId = useId();
  const [language, setLanguage] = useState(version.texts[0]?.language ?? 'en');
  const [agreed, setAgreed] = useState<ReadonlySet<string>>(new Set());
  const [mobile, setMobile] = useState(patient.contacts[0]?.mobile);
  const [channel, setChannel] = useState<MessageChannel>(MessageChannel.sms);
  const [code, setCode] = useState('');
  const [codeInvalid, setCodeInvalid] = useState(false);
  const attempt = useRef<{ body: string; key: string }>(undefined);
  const codeInput = useRef<HTMLInputElement>(null);

  const send = useSendMobileCheck({
    mutation: {
      onSuccess: (sent) => {
        setCode('');
        setCodeInvalid(false);
        capture.reset();
        onSent(sent);
      },
    },
  });
  const capture = useCaptureConsent({
    mutation: {
      onSuccess: onRecorded,
      onError: (problem) => {
        if (problem.code === NOTICE_SUPERSEDED) onSuperseded();
        if (problem.code === CODE_WRONG) codeInput.current?.focus();
      },
    },
  });

  // The patient types the code as soon as it is sent.
  useEffect(() => {
    if (check !== undefined) codeInput.current?.focus();
  }, [check]);

  const toggle = (purpose: string, ticked: boolean) => {
    setAgreed((current) => {
      const next = new Set(current);
      if (ticked) next.add(purpose);
      else next.delete(purpose);
      return next;
    });
  };
  const sendCode = () => {
    if (mobile === undefined) return;
    send.mutate({
      patientId: patient.id,
      data: { mobile, channel, language },
      headers: { 'Idempotency-Key': newIdempotencyKey() },
    });
  };
  const record = () => {
    if (check === undefined) return;
    if (!CODE.test(code)) {
      setCodeInvalid(true);
      codeInput.current?.focus();
      return;
    }
    const purposes = (version.texts[0]?.purposes ?? []).map(({ code: purpose }) => purpose);
    const choices: ConsentChoices = {
      noticeVersion: version.number,
      language,
      purposes: purposes.filter((purpose) => agreed.has(purpose)),
      mobileCheckId: check.id,
      code,
    };
    const body = JSON.stringify(choices);
    if (attempt.current?.body !== body) attempt.current = { body, key: newIdempotencyKey() };
    capture.mutate({ patientId: patient.id, data: choices, headers: { 'Idempotency-Key': attempt.current.key } });
  };

  const wrongCode = capture.error?.code === CODE_WRONG ? message(capture.error) : undefined;
  const codeError = codeInvalid ? t('capture.codeInvalid') : wrongCode;

  return (
    <form
      noValidate
      className="flex flex-col gap-8"
      onSubmit={(event) => {
        event.preventDefault();
        record();
      }}
    >
      <p className="max-w-prose text-muted-foreground">{t('capture.intro')}</p>
      <section aria-labelledby={choicesId} className="flex flex-col gap-4">
        <h2 id={choicesId} className="text-lg font-semibold">
          {t('capture.choices')}
        </h2>
        <NoticeDocument
          texts={version.texts}
          headingLevel={3}
          language={language}
          onLanguageChange={setLanguage}
          purposeEnd={(purpose, shown) => (
            <label className="mt-2 flex cursor-pointer items-center gap-3 rounded-md bg-muted px-3 py-3 font-medium has-checked:bg-success-soft">
              <input
                type="checkbox"
                className="size-5 shrink-0 accent-primary"
                checked={agreed.has(purpose.code)}
                onChange={(event) => {
                  toggle(purpose.code, event.target.checked);
                }}
              />
              <span lang={shown}>{t('capture.agree', { lng: shown, purpose: purpose.title })}</span>
            </label>
          )}
        />
      </section>
      <section aria-labelledby={confirmId} className="flex max-w-2xl flex-col gap-4 border-t border-border pt-6">
        <h2 id={confirmId} className="text-lg font-semibold">
          {t('capture.confirm')}
        </h2>
        <ChoiceGroup
          name="mobile"
          legend={t('capture.mobile')}
          choices={patient.contacts.map((contact) => ({
            value: contact.mobile,
            label: `${formatMobile(contact.mobile)} (${t(`identity:relationship.${contact.relationship}`)})`,
          }))}
          value={mobile}
          onChange={setMobile}
        />
        <ChoiceGroup
          name="channel"
          legend={t('capture.channel')}
          choices={Object.values(MessageChannel).map((value) => ({ value, label: t(`capture.channels.${value}`) }))}
          value={channel}
          onChange={setChannel}
        />
        <Button
          variant={check === undefined ? 'primary' : 'secondary'}
          className="w-fit"
          disabled={send.isPending}
          onClick={sendCode}
        >
          {send.isPending ? t('capture.sending') : check === undefined ? t('capture.send') : t('capture.sendAgain')}
        </Button>
        {send.error === null ? null : <ProblemAlert problem={send.error} />}
        {check === undefined ? null : (
          <>
            <Alert tone="info">
              {t('capture.sent', {
                lastFour: check.mobileLastFour,
                channel: t(`capture.channels.${check.channel}`),
                time: formatDateTime(check.expiresAt, clock),
              })}
            </Alert>
            <Field
              id="code"
              label={t('capture.code')}
              hint={t('capture.codeHint')}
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
                    setCode(event.target.value.replace(/\D/g, ''));
                    setCodeInvalid(false);
                    if (wrongCode !== undefined) capture.reset();
                  }}
                  inputMode="numeric"
                  autoComplete="one-time-code"
                  maxLength={6}
                  className="font-mono tracking-widest"
                />
              )}
            </Field>
            {capture.error === null || wrongCode !== undefined || capture.error.code === NOTICE_SUPERSEDED ? null : (
              <ProblemAlert problem={capture.error} />
            )}
            <Button type="submit" size="lg" className="w-fit" disabled={capture.isPending}>
              {capture.isPending ? t('capture.recording') : t('capture.record')}
            </Button>
          </>
        )}
      </section>
    </form>
  );
}

/** What was recorded, purpose by purpose, which the patient also gets as a receipt. */
function Receipt({ capture, version }: { capture: ConsentCapture; version: NoticeVersion }) {
  const { t, i18n } = useTranslation('consent');
  const clock = useLabClock();
  const done = useRef<HTMLDivElement>(null);
  const titles = purposeTitles(version, i18n.language);

  // The form is gone; the outcome takes the focus its button had.
  useEffect(() => {
    done.current?.focus();
  }, []);

  return (
    <div className="flex max-w-2xl flex-col gap-4">
      <Alert ref={done} tabIndex={-1} tone="success" className="outline-none">
        {t('capture.done', { date: formatDateTime(capture.capturedAt, clock), lastFour: capture.mobileLastFour })}
      </Alert>
      <dl className="flex flex-col divide-y divide-border">
        {capture.choices.map((choice) => {
          const status = choice.given ? 'given' : 'declined';
          return (
            <div key={choice.purpose} className="flex items-baseline justify-between gap-4 py-2">
              <dt>{titles.get(choice.purpose) ?? choice.purpose}</dt>
              <dd>
                <Badge tone={statusTones[status]}>{t(`consents.status.${status}`)}</Badge>
              </dd>
            </div>
          );
        })}
      </dl>
    </div>
  );
}
