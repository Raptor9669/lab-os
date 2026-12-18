import { newIdempotencyKey } from '@labos/api-client';
import {
  type Delivery,
  type DeliveryChannel,
  DeliveryLanguage,
  type DeliveryMobile,
  DeliveryStatus,
  getListDeliveriesQueryKey,
  type ReportDeliveries,
  useDeliverReport,
  useListDeliveries,
} from '@labos/api-client/reporting';
import { formatDateTime, formatRupees } from '@labos/i18n';
import {
  Alert,
  Badge,
  Button,
  ChoiceGroup,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { languageName } from '../privacy-notice/notice-document';
import { DoctorCopy } from './doctor-copy';
import { DELIVERY_STATUS_TONES } from './report-format';

/** How often the list asks again while a message waits for the provider, so its status shows as it changes. */
const FOLLOW_MS = 5000;

/**
 * Where a visit's signed report has gone, and sending it to the patient (REQ-REPT-012, ADR-050): a
 * link of its own by WhatsApp or SMS, to a number on their record, only by a channel they agreed to.
 * The report goes out on its own once signed, unless the lab turned that off or a test is sensitive;
 * here the desk sends it again, by another channel or to another number. While the lab holds reports
 * for dues and the bill is due, it says what is due and offers no sending (ADR-072). The visit's
 * referring doctor can be sent a copy too (ADR-080).
 */
export function ReportDelivery({ visitId }: { visitId: string }) {
  const { t } = useTranslation(['reporting', 'common']);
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
  if (data.beingAmended === true) return <p className="text-muted-foreground">{t('delivery.beingAmended')}</p>;
  if (data.reportStatus !== 'authorised' && data.interim !== true)
    return <p className="text-muted-foreground">{t('delivery.notSigned')}</p>;
  return (
    <div className="flex flex-col gap-4">
      {data.interim === true ? <Alert tone="info">{t('delivery.interim')}</Alert> : null}
      {data.sensitive ? <Alert tone="warning">{t('delivery.sensitive')}</Alert> : null}
      {data.heldForDuesPaise === undefined ? null : (
        <Alert tone="warning">{t('delivery.heldForDues', { amount: formatRupees(data.heldForDuesPaise) })}</Alert>
      )}
      <DeliveryList items={data.items} />
      {data.heldForDuesPaise === undefined ? <SendForm visitId={visitId} options={data} /> : null}
      {data.heldForDuesPaise === undefined && data.referrer !== undefined ? (
        <DoctorCopy visitId={visitId} referrer={data.referrer} sensitive={data.sensitive} language={data.language} />
      ) : null}
    </div>
  );
}

function DeliveryList({ items }: { items: Delivery[] }) {
  const { t } = useTranslation(['reporting', 'identity']);
  const clock = useLabClock();
  if (items.length === 0) return <p className="text-muted-foreground">{t('delivery.none')}</p>;
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('delivery.columns.when')}</TableHeader>
          <TableHeader>{t('delivery.columns.to')}</TableHeader>
          <TableHeader>{t('delivery.columns.status')}</TableHeader>
          <TableHeader>{t('delivery.columns.opened')}</TableHeader>
          <TableHeader>{t('delivery.columns.by')}</TableHeader>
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
              {t('delivery.to', {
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
                {t('delivery.expires', { at: formatDateTime(delivery.expiresAt, clock) })}
              </span>
            </TableCell>
            <TableCell>{delivery.automatic ? t('delivery.automatic') : (delivery.sentBy ?? '')}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}

/** Each send is a new delivery with a link of its own, so each press gets its own idempotency key. */
function SendForm({ visitId, options }: { visitId: string; options: ReportDeliveries }) {
  const { t } = useTranslation(['reporting', 'identity']);
  const headingId = useId();
  const queryClient = useQueryClient();
  const [channel, setChannel] = useState<DeliveryChannel | undefined>(options.channels[0]);
  const [mobile, setMobile] = useState(String(firstMobile(options.mobiles)));
  const [language, setLanguage] = useState<DeliveryLanguage>(options.language);
  const [sent, setSent] = useState<string>();
  const send = useDeliverReport({
    mutation: {
      onSuccess: (delivery) => {
        setSent(
          t('delivery.sent', { channel: t(`delivery.channels.${delivery.channel}`), lastFour: delivery.lastFour }),
        );
        void queryClient.invalidateQueries({ queryKey: getListDeliveriesQueryKey(visitId) });
      },
    },
  });

  const unavailable =
    options.mobiles.length === 0
      ? t('delivery.noMobile')
      : options.channels.length === 0
        ? t('delivery.noConsent')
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
            if (channel === undefined) return;
            setSent(undefined);
            send.mutate({
              visitId,
              data: { channel, mobile: Number(mobile), language },
              headers: { 'Idempotency-Key': newIdempotencyKey() },
            });
          }}
        >
          <ChoiceGroup
            name={`${headingId}-channel`}
            legend={t('delivery.send.channel')}
            choices={options.channels.map((value) => ({ value, label: t(`delivery.channels.${value}`) }))}
            value={channel}
            onChange={setChannel}
          />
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
          <Button type="submit" className="w-fit" disabled={send.isPending || channel === undefined}>
            {send.isPending ? t('delivery.send.sending') : t('delivery.send.submit')}
          </Button>
        </form>
      ) : (
        <Alert tone="info">{unavailable}</Alert>
      )}
    </section>
  );
}

/** The patient's own number if the record has one, else its first. */
function firstMobile(mobiles: DeliveryMobile[]): number {
  return (mobiles.find((each) => each.relationship === 'self') ?? mobiles[0])?.index ?? 0;
}
