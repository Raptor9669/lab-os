import { newIdempotencyKey } from '@labos/api-client';
import {
  getGetPatientConsentsQueryKey,
  type Invitation,
  InvitationChannel,
  type InvitationRequest,
  InvitationStatus,
  MessageChannel,
  type NoticeVersion,
  useGetInvitation,
  useGetPatientConsents,
  useInvitePatient,
} from '@labos/api-client/consent';
import { type Patient, useGetPatient } from '@labos/api-client/identity';
import { formatDateTime } from '@labos/i18n';
import { Alert, Button, ChoiceGroup } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link, useParams } from '@tanstack/react-router';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { formatMobile, languageOfScript } from '../patients/format';
import { useLatestNotice } from '../privacy-notice/latest-notice';
import { languageName } from '../privacy-notice/notice-document';
import { ConsentPermissions } from '../privacy-notice/permissions';
import { confirmingContacts } from './guardian';

/** How often the desk asks whether the patient has answered: often enough to feel immediate at the counter. */
const FOLLOW_EVERY_MS = 3000;

export function ConsentInvitationPage() {
  const { patientId } = useParams({ from: '/patients/$patientId/consent/phone' });
  return (
    <ScreenAccess permission={ConsentPermissions.captureConsent}>
      <Invite patientId={patientId} />
    </ScreenAccess>
  );
}

/**
 * The desk invites the patient to make their choices on their own phone (REQ-CONS-004, ADR-031):
 * by a QR code on this screen, or a link sent to a number on their record. The screen then follows
 * the invitation until the patient has recorded their choices.
 */
function Invite({ patientId }: { patientId: string }) {
  const { t } = useTranslation(['consent', 'common']);
  const patient = useGetPatient(patientId);
  const consents = useGetPatientConsents(patientId);
  const notice = useLatestNotice();
  const [issued, setIssued] = useState<Invitation>();
  const heading = useRef<HTMLHeadingElement>(null);
  useDocumentTitle(t('invite.title'));

  // Lands keyboard and screen reader users on the screen, not on the record they came from.
  useEffect(() => {
    heading.current?.focus();
  }, []);

  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-col gap-1">
        <h1 ref={heading} tabIndex={-1} className="text-xl font-semibold outline-none">
          {t('invite.title')}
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
      ) : consents.isError ? (
        <ProblemAlert problem={consents.error} />
      ) : notice.status === 'failed' ? (
        <ProblemAlert problem={notice.problem} />
      ) : patient.isPending || consents.isPending || notice.status === 'loading' ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : notice.status === 'unpublished' ? (
        <Alert tone="info">{t('notice.none')}</Alert>
      ) : patient.data.contacts.length === 0 ? (
        <Alert tone="warning">{t('capture.noMobile')}</Alert>
      ) : confirmingContacts(patient.data, consents.data.child).length === 0 ? (
        <Alert tone="warning">{t('guardian.noMobile')}</Alert>
      ) : issued === undefined ? (
        <InviteForm patient={patient.data} child={consents.data.child} version={notice.version} onIssued={setIssued} />
      ) : (
        <Following
          patientId={patientId}
          issued={issued}
          onAgain={() => {
            setIssued(undefined);
          }}
        />
      )}
      <Button asChild variant="ghost" className="w-fit">
        <Link to="/patients/$patientId" params={{ patientId }}>
          {t('invite.back')}
        </Link>
      </Button>
    </div>
  );
}

interface InviteFormProps {
  patient: Patient;
  /** Whether the patient may be under 18, so a parent or guardian answers for them (ADR-132). */
  child: boolean;
  version: NoticeVersion;
  onIssued: (invitation: Invitation) => void;
}

/** Each invitation is new, and replaces the patient's earlier one, so each press gets its own idempotency key. */
function InviteForm({ patient, child, version, onIssued }: InviteFormProps) {
  const { t } = useTranslation(['consent', 'identity']);
  const contacts = confirmingContacts(patient, child);
  const [way, setWay] = useState<InvitationChannel>(InvitationChannel.qr);
  const [mobile, setMobile] = useState(contacts[0]?.mobile);
  const [channel, setChannel] = useState<MessageChannel>(MessageChannel.sms);
  const [language, setLanguage] = useState(version.texts[0]?.language ?? 'en');
  const invite = useInvitePatient({ mutation: { onSuccess: onIssued } });

  const submit = () => {
    const data: InvitationRequest =
      way === InvitationChannel.qr ? { channel: way } : { channel: way, mobile, messageChannel: channel, language };
    invite.mutate({ patientId: patient.id, data, headers: { 'Idempotency-Key': newIdempotencyKey() } });
  };

  return (
    <form
      noValidate
      className="flex max-w-2xl flex-col gap-6"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      <p className="max-w-prose text-muted-foreground">{t('invite.intro')}</p>
      {child ? <Alert tone="info">{t('guardian.childInvite')}</Alert> : null}
      <ChoiceGroup
        name="way"
        legend={t('invite.way')}
        choices={Object.values(InvitationChannel).map((value) => ({ value, label: t(`invite.ways.${value}`) }))}
        value={way}
        onChange={setWay}
      />
      {way === InvitationChannel.web ? (
        <>
          <ChoiceGroup
            name="mobile"
            legend={t('invite.mobile')}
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
          {version.texts.length > 1 ? (
            <ChoiceGroup
              name="language"
              legend={t('invite.language')}
              choices={version.texts.map((text) => ({
                value: text.language,
                label: <span lang={text.language}>{languageName(text.language)}</span>,
              }))}
              value={language}
              onChange={setLanguage}
            />
          ) : null}
        </>
      ) : null}
      {invite.error === null ? null : <ProblemAlert problem={invite.error} />}
      <Button type="submit" size="lg" className="w-fit" disabled={invite.isPending}>
        {invite.isPending ? t('invite.issuing') : t(`invite.submit.${way}`)}
      </Button>
    </form>
  );
}

interface FollowingProps {
  patientId: string;
  /** The response that issued the invitation: the only one with its QR code. */
  issued: Invitation;
  onAgain: () => void;
}

/** The invitation as it stands, asked again every few seconds while it is open. */
function Following({ patientId, issued, onAgain }: FollowingProps) {
  const { t } = useTranslation('consent');
  const clock = useLabClock();
  const queryClient = useQueryClient();
  const followed = useGetInvitation(patientId, issued.id, {
    query: {
      refetchInterval: (query) =>
        (query.state.data?.status ?? InvitationStatus.open) === InvitationStatus.open ? FOLLOW_EVERY_MS : false,
    },
  });
  const invitation = followed.data ?? issued;
  const open = invitation.status === InvitationStatus.open;

  // The record's privacy choices are new once the patient has answered.
  useEffect(() => {
    if (invitation.status === InvitationStatus.answered) {
      void queryClient.invalidateQueries({ queryKey: getGetPatientConsentsQueryKey(patientId) });
    }
  }, [invitation.status, patientId, queryClient]);

  const until = formatDateTime(invitation.expiresAt, clock);
  return (
    <div className="flex max-w-2xl flex-col gap-4">
      {open && issued.qrCode !== undefined ? (
        <figure className="flex flex-col items-start gap-3">
          {/* The code holds the patient's link; it is drawn by the server, so it needs nothing third-party. */}
          <img
            src={`data:image/svg+xml;charset=utf-8,${encodeURIComponent(issued.qrCode)}`}
            alt={t('invite.qrAlt')}
            width={256}
            height={256}
            className="rounded-md border border-border bg-white"
          />
          <figcaption>{t('invite.scan', { time: until })}</figcaption>
        </figure>
      ) : null}
      {open && invitation.sentTo !== undefined ? (
        <Alert tone="info">
          {t('invite.sent', {
            lastFour: invitation.sentTo.mobileLastFour,
            channel: t(`code.channels.${invitation.sentTo.channel}`),
            date: until,
          })}
        </Alert>
      ) : null}
      <Alert tone={statusTones[invitation.status]}>{t(`invite.status.${invitation.status}`)}</Alert>
      {followed.isError && followed.data === undefined ? <ProblemAlert problem={followed.error} /> : null}
      {invitation.status === InvitationStatus.answered ? null : (
        <Button variant="secondary" className="w-fit" onClick={onAgain}>
          {t('invite.again')}
        </Button>
      )}
    </div>
  );
}

const statusTones = {
  open: 'info',
  answered: 'success',
  replaced: 'warning',
  expired: 'warning',
} as const satisfies Record<InvitationStatus, string>;
