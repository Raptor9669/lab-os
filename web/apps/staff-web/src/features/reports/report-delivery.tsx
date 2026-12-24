import { newIdempotencyKey } from '@labos/api-client';
import { useChangePatientEmail } from '@labos/api-client/identity';
import {
  type Delivery,
  DeliveryChannel,
  DeliveryLanguage,
  type DeliveryMobile,
  DeliveryStatus,
  getListDeliveriesQueryKey,
  type ReportDeliveries,
  useDeliverReport,
  useListDeliveries,
  useWithdrawDelivery,
} from '@labos/api-client/reporting';
import { formatDateTime, formatRupees } from '@labos/i18n';
import {
  Alert,
  Badge,
  Button,
  ChoiceGroup,
  Field,
  Input,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { PatientPermissions } from '../patients/permissions';
import { isEmail } from '../patients/registration-form';
import { languageName } from '../privacy-notice/notice-document';
import { DoctorCopy } from './doctor-copy';
import { VisitHandovers } from './handover';
import { ReportPermissions } from './permissions';
import { DELIVERY_STATUS_TONES } from './report-format';
import { ReportPrint } from './report-print';

/** How often the list asks again while a message waits for the provider, so its status shows as it changes. */
const FOLLOW_MS = 5000;

/**
 * Where a visit's signed report has gone, and sending it to the patient (REQ-REPT-012, ADR-050): a
 * link of its own by WhatsApp or SMS to a number on their record, or by email to their own address
 * (ADR-081), only by a channel they agreed to.
 * The report goes out on its own once signed, unless the lab turned that off or a test is sensitive;
 * here the desk sends it again, by another channel or to another number. While the lab holds reports
 * for dues and the visit isn't paid for, it says why and offers no sending (ADR-072). The visit's
 * referring doctor can be sent a copy too (ADR-080), and the report printed at its site (ADR-082).
 */
export function ReportDelivery({ visitId }: { visitId: string }) {
  const { t } = useTranslation(['reporting', 'common']);
  const canView = useCan(ReportPermissions.view);
  const deliveries = useListDeliveries(visitId, {
    query: {
      refetchInterval: (query) =>
        query.state.data?.items.some((each) => each.status === DeliveryStatus.queued) === true ? FOLLOW_MS : false,
    },
  });
  if (deliveries.isError) {
    return <ProblemAlert problem={deliveries.error} onRetry={() => void deliveries.refetch()} />;
  }
  if (deliveries.isPending)
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  const data = deliveries.data;
  if (data.reportStatus === undefined) return <p className="text-muted-foreground">{t('delivery.noReport')}</p>;
  const open =
    canView && data.reportId !== undefined ? (
      <Link
        to="/reports/$reportId"
        params={{ reportId: data.reportId }}
        className="self-start text-primary hover:underline"
      >
        {t('delivery.openReport')}
      </Link>
    ) : null;
  const waiting =
    data.reportStatus === 'cancelled'
      ? t('report.cancelled')
      : data.beingAmended === true
        ? t('delivery.beingAmended')
        : data.reportStatus !== 'authorised' && data.interim !== true
          ? t('delivery.notSigned')
          : undefined;
  if (waiting !== undefined)
    return (
      <div className="flex flex-col gap-2">
        <p className="text-muted-foreground">{waiting}</p>
        {/* A voided report is still told, while the visit waits for another. */}
        <VisitHandovers handovers={data.handovers.filter((each) => each.cause === 'voided')} />
        {open}
      </div>
    );
  return (
    <div className="flex flex-col gap-4">
      {open}
      {data.interim === true ? <Alert tone="info">{t('delivery.interim')}</Alert> : null}
      <VisitHandovers handovers={data.handovers} />
      {data.sensitive ? <Alert tone="warning">{t('delivery.sensitive')}</Alert> : null}
      {data.heldFor === undefined ? null : (
        <Alert tone="warning">
          {t(`delivery.held.${data.heldFor}`, { amount: formatRupees(data.heldForDuesPaise ?? 0) })}
        </Alert>
      )}
      <DeliveryList visitId={visitId} items={data.items} />
      {data.heldFor === undefined ? <SendForm visitId={visitId} options={data} /> : null}
      {data.heldFor === undefined && data.referrer !== undefined ? (
        <DoctorCopy visitId={visitId} referrer={data.referrer} sensitive={data.sensitive} language={data.language} />
      ) : null}
      {data.heldFor === undefined && data.siteId !== undefined ? (
        <ReportPrint
          visitId={visitId}
          siteId={data.siteId}
          sensitive={data.sensitive}
          letterhead={data.letterhead === true}
        />
      ) : null}
    </div>
  );
}

/**
 * The report's links, the latest first. One that still opens can be withdrawn, say because it went
 * to a wrong number (REQ-REPT-029): the press is asked for twice, since the patient loses the link.
 */
function DeliveryList({ visitId, items }: { visitId: string; items: Delivery[] }) {
  const { t } = useTranslation(['reporting', 'identity', 'common']);
  const clock = useLabClock();
  const queryClient = useQueryClient();
  const [asking, setAsking] = useState<string>();
  const withdraw = useWithdrawDelivery({
    mutation: {
      onSuccess: (deliveries) => {
        queryClient.setQueryData(getListDeliveriesQueryKey(visitId), deliveries);
        setAsking(undefined);
      },
    },
  });
  if (items.length === 0) return <p className="text-muted-foreground">{t('delivery.none')}</p>;
  return (
    <div className="flex flex-col gap-3">
      {withdraw.error === null ? null : <ProblemAlert problem={withdraw.error} />}
      <Table>
        <TableHead>
          <tr>
            <TableHeader>{t('delivery.columns.when')}</TableHeader>
            <TableHeader>{t('delivery.columns.to')}</TableHeader>
            <TableHeader>{t('delivery.columns.status')}</TableHeader>
            <TableHeader>{t('delivery.columns.opened')}</TableHeader>
            <TableHeader>{t('delivery.columns.by')}</TableHeader>
            <TableHeader>
              <span className="sr-only">{t('delivery.columns.actions')}</span>
            </TableHeader>
          </tr>
        </TableHead>
        <TableBody>
          {[...items].reverse().map((delivery) => (
            <TableRow key={delivery.id}>
              <TableCell>
                {formatDateTime(delivery.queuedAt, clock)}
                <span className="block text-sm text-muted-foreground">
                  {t('delivery.version', { number: delivery.versionNumber })}
                </span>
              </TableCell>
              <TableCell>
                {delivery.channel === DeliveryChannel.email
                  ? t('delivery.toEmail', { email: delivery.email })
                  : t('delivery.to', {
                      channel: t(`delivery.channels.${delivery.channel}`),
                      lastFour: delivery.lastFour,
                      relationship: t(`identity:relationship.${delivery.relationship}`, {
                        defaultValue: delivery.relationship,
                      }),
                    })}
              </TableCell>
              <TableCell>
                <Badge tone={DELIVERY_STATUS_TONES[delivery.status]}>{t(`delivery.statuses.${delivery.status}`)}</Badge>
              </TableCell>
              <TableCell>
                {delivery.openedAt === undefined ? t('delivery.notOpened') : formatDateTime(delivery.openedAt, clock)}
                <span className="block text-sm text-muted-foreground">
                  {delivery.withdrawnAt === undefined
                    ? t('delivery.expires', { at: formatDateTime(delivery.expiresAt, clock) })
                    : t('delivery.withdrawn', { at: formatDateTime(delivery.withdrawnAt, clock) })}
                </span>
              </TableCell>
              <TableCell>{delivery.automatic ? t('delivery.automatic') : (delivery.sentBy ?? '')}</TableCell>
              <TableCell>
                {delivery.withdrawnAt !== undefined || delivery.status === DeliveryStatus.failed ? null : asking ===
                  delivery.id ? (
                  <span className="flex flex-wrap items-center gap-2">
                    <Button
                      variant="danger"
                      size="sm"
                      disabled={withdraw.isPending}
                      onClick={() => {
                        withdraw.mutate({ visitId, deliveryId: delivery.id });
                      }}
                    >
                      {t('delivery.withdrawConfirm')}
                    </Button>
                    <Button
                      variant="ghost"
                      size="sm"
                      onClick={() => {
                        setAsking(undefined);
                      }}
                    >
                      {t('common:actions.cancel')}
                    </Button>
                  </span>
                ) : (
                  <Button
                    variant="ghost"
                    size="sm"
                    onClick={() => {
                      withdraw.reset();
                      setAsking(delivery.id);
                    }}
                  >
                    {t('delivery.withdraw')}
                  </Button>
                )}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </div>
  );
}

/** Each send is a new delivery with a link of its own, so each press gets its own idempotency key. */
function SendForm({ visitId, options }: { visitId: string; options: ReportDeliveries }) {
  const { t } = useTranslation(['reporting', 'identity']);
  const headingId = useId();
  const queryClient = useQueryClient();
  // A text message needs a number on the record; an email, the patient's own address, which the desk can add here.
  const offered = options.channels.filter((each) => each === DeliveryChannel.email || options.mobiles.length > 0);
  const [channel, setChannel] = useState<DeliveryChannel | undefined>(offered[0]);
  const [mobile, setMobile] = useState(String(firstMobile(options.mobiles)));
  const [language, setLanguage] = useState<DeliveryLanguage>(options.language);
  const [sent, setSent] = useState<string>();
  const send = useDeliverReport({
    mutation: {
      onSuccess: (delivery) => {
        setSent(
          delivery.channel === DeliveryChannel.email
            ? t('delivery.sentEmail', { email: delivery.email })
            : t('delivery.sent', { channel: t(`delivery.channels.${delivery.channel}`), lastFour: delivery.lastFour }),
        );
        void queryClient.invalidateQueries({ queryKey: getListDeliveriesQueryKey(visitId) });
      },
    },
  });
  const byEmail = channel === DeliveryChannel.email;

  const unavailable =
    offered.length === 0
      ? options.channels.length === 0
        ? t('delivery.noConsent')
        : t('delivery.noMobile')
      : undefined;

  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-3">
      <h3 id={headingId} className="font-medium">
        {t('delivery.send.title')}
      </h3>
      {sent === undefined ? null : <Alert tone="success">{sent}</Alert>}
      {unavailable === undefined ? (
        <form
          noValidate
          className="flex flex-col gap-4"
          onSubmit={(event) => {
            event.preventDefault();
            if (channel === undefined || (byEmail && options.email === undefined)) return;
            setSent(undefined);
            send.mutate({
              visitId,
              data: byEmail ? { channel, language } : { channel, mobile: Number(mobile), language },
              headers: { 'Idempotency-Key': newIdempotencyKey() },
            });
          }}
        >
          <ChoiceGroup
            name={`${headingId}-channel`}
            legend={t('delivery.send.channel')}
            choices={offered.map((value) => ({ value, label: t(`delivery.channels.${value}`) }))}
            value={channel}
            onChange={setChannel}
          />
          {byEmail ? (
            options.email === undefined ? (
              <PatientEmail visitId={visitId} patientId={options.patientId} />
            ) : (
              <p className="text-muted-foreground">{t('delivery.send.emailTo', { email: options.email })}</p>
            )
          ) : (
            <ChoiceGroup
              name={`${headingId}-mobile`}
              legend={t('delivery.send.mobile')}
              choices={options.mobiles.map((each) => ({
                value: String(each.index),
                label: t('delivery.send.number', {
                  lastFour: each.lastFour,
                  relationship: t(`identity:relationship.${each.relationship}`, { defaultValue: each.relationship }),
                }),
              }))}
              value={mobile}
              onChange={setMobile}
            />
          )}
          <ChoiceGroup
            name={`${headingId}-language`}
            legend={t('delivery.send.language')}
            choices={Object.values(DeliveryLanguage).map((value) => ({
              value,
              label: <span lang={value}>{languageName(value)}</span>,
            }))}
            value={language}
            onChange={setLanguage}
          />
          {send.error === null ? null : <ProblemAlert problem={send.error} />}
          <Button
            type="submit"
            className="w-fit"
            disabled={send.isPending || channel === undefined || (byEmail && options.email === undefined)}
          >
            {send.isPending ? t('delivery.send.sending') : t('delivery.send.submit')}
          </Button>
        </form>
      ) : (
        <Alert tone="info">{unavailable}</Alert>
      )}
    </section>
  );
}

/**
 * Adds the patient's own email address to their record, for a report by email (ADR-081), when the
 * staff member may register patients; otherwise says the record has none.
 */
function PatientEmail({ visitId, patientId }: { visitId: string; patientId: string | undefined }) {
  const { t } = useTranslation('reporting');
  const id = useId();
  const queryClient = useQueryClient();
  const canGive = useCan(PatientPermissions.register);
  const [email, setEmail] = useState('');
  const [invalid, setInvalid] = useState(false);
  const give = useChangePatientEmail({
    mutation: { onSuccess: () => void queryClient.invalidateQueries({ queryKey: getListDeliveriesQueryKey(visitId) }) },
  });
  if (!canGive || patientId === undefined) return <Alert tone="info">{t('delivery.email.missingNoPermission')}</Alert>;
  const save = () => {
    setInvalid(!isEmail(email));
    if (isEmail(email)) give.mutate({ patientId, data: { email: email.trim() } });
  };
  return (
    <div className="flex flex-col gap-3">
      <p className="text-muted-foreground">{t('delivery.email.missing')}</p>
      <Field
        id={`${id}-email`}
        label={t('delivery.email.label')}
        error={invalid ? t('delivery.email.invalid') : undefined}
        required
      >
        {(control) => (
          <Input
            {...control}
            type="email"
            inputMode="email"
            autoComplete="off"
            className="max-w-md"
            value={email}
            onChange={(event) => {
              setEmail(event.target.value);
            }}
            onKeyDown={(event) => {
              // Inside the send form: Enter saves the address rather than sending the report.
              if (event.key === 'Enter') {
                event.preventDefault();
                save();
              }
            }}
          />
        )}
      </Field>
      {give.error === null ? null : <ProblemAlert problem={give.error} />}
      <Button type="button" variant="secondary" className="w-fit" disabled={give.isPending} onClick={save}>
        {t('delivery.email.save')}
      </Button>
    </div>
  );
}

/** The patient's own number if the record has one, else its first. */
function firstMobile(mobiles: DeliveryMobile[]): number {
  return (mobiles.find((each) => each.relationship === 'self') ?? mobiles[0])?.index ?? 0;
}
