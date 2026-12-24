import { newIdempotencyKey } from '@labos/api-client';
import { type Bill, getGetBillQueryKey, useSendBillMessage } from '@labos/api-client/billing';
import { formatDateTime } from '@labos/i18n';
import { Button } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';

/** Telling the patient by WhatsApp or SMS what [bill] came to (ADR-159), and when they were last told. */
export function SendBill({ bill }: { bill: Bill }) {
  const { t } = useTranslation('billing');
  const clock = useLabClock();
  const queryClient = useQueryClient();
  // The same key until a send succeeds, so trying again after a lost answer can't send it twice.
  const [idempotencyKey, setIdempotencyKey] = useState(newIdempotencyKey);
  const send = useSendBillMessage({
    mutation: {
      onSuccess: (sent) => {
        queryClient.setQueryData(getGetBillQueryKey(bill.id), sent);
        setIdempotencyKey(newIdempotencyKey());
      },
    },
  });
  return (
    <div className="flex flex-col gap-2">
      <Button
        variant="secondary"
        className="w-fit"
        disabled={send.isPending}
        onClick={() => {
          send.mutate({ billId: bill.id, headers: { 'Idempotency-Key': idempotencyKey } });
        }}
      >
        {bill.message === undefined ? t('bill.send') : t('bill.sendAgain')}
      </Button>
      <p className="text-sm text-muted-foreground" aria-live="polite">
        {bill.message === undefined
          ? t('bill.sendHint')
          : t(`bill.sent.${bill.message.channel}`, { at: formatDateTime(bill.message.sentAt, clock) })}
      </p>
      {send.error === null ? null : <ProblemAlert problem={send.error} />}
    </div>
  );
}
