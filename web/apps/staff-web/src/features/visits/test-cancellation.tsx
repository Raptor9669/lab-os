import { newIdempotencyKey } from '@labos/api-client';
import { getGetVisitQueryKey, type OrderItem, useCancelTests, type Visit } from '@labos/api-client/orders';
import { Button, Field, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { VisitPermissions } from './permissions';

/** The longest reason the server takes (contract: TestCancellationRequest). */
const REASON_LENGTH = 500;

/** The statuses of a test with all its values: cancelling one needs approval (server: OrderItemStatus.resulted). */
const RESULTED: ReadonlySet<OrderItem['status']> = new Set(['resulted', 'technically_validated']);

/**
 * Cancelling the visit's tests (ADR-100), for staff who may: the tests that can still be cancelled,
 * each to tick, and why. A test with all its values is offered only to staff who may approve that.
 */
export function TestCancellation({ visit }: { visit: Visit }) {
  const { t } = useTranslation('orders');
  const mayCancel = useCan(VisitPermissions.cancelTests);
  const mayCancelResulted = useCan(VisitPermissions.cancelResultedTests);
  const [open, setOpen] = useState(false);
  const offered = visit.items.filter(
    (item) => item.cancellable === true && (mayCancelResulted || !RESULTED.has(item.status)),
  );
  if (!mayCancel || offered.length === 0) return null;
  return open ? (
    <CancellationForm
      visit={visit}
      offered={offered}
      onDone={() => {
        setOpen(false);
      }}
    />
  ) : (
    <Button
      variant="secondary"
      className="w-fit"
      onClick={() => {
        setOpen(true);
      }}
    >
      {t('cancellation.open')}
    </Button>
  );
}

function CancellationForm({ visit, offered, onDone }: { visit: Visit; offered: OrderItem[]; onDone: () => void }) {
  const { t } = useTranslation(['orders', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [chosen, setChosen] = useState<ReadonlySet<string>>(new Set());
  const [reason, setReason] = useState('');
  const [checked, setChecked] = useState(false);
  const cancel = useCancelTests({
    mutation: {
      onSuccess: (cancelled) => {
        const visitKey = getGetVisitQueryKey(visit.id);
        queryClient.setQueryData(visitKey, cancelled);
        // The visit's bill, samples and report each show the test differently now.
        void queryClient.invalidateQueries({ predicate: (query) => query.queryKey[0] !== visitKey[0] });
        onDone();
      },
    },
  });
  const typed = reason.trim();
  const noneChosen = checked && chosen.size === 0;
  const noReason = checked && typed === '';

  return (
    <form
      noValidate
      aria-label={t('cancellation.open')}
      className="flex flex-col gap-4 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        setChecked(true);
        if (chosen.size === 0 || typed === '') return;
        cancel.mutate({
          visitId: visit.id,
          data: { orderItemIds: offered.filter((item) => chosen.has(item.id)).map((item) => item.id), reason: typed },
          headers: { 'Idempotency-Key': newIdempotencyKey() },
        });
      }}
    >
      <p className="max-w-prose text-sm text-muted-foreground">{t('cancellation.intro')}</p>
      <fieldset className="flex flex-col gap-2">
        <legend className="mb-2 text-sm font-medium">{t('cancellation.tests')}</legend>
        {offered.map((item) => (
          <label key={item.id} className="flex items-center gap-3">
            <input
              type="checkbox"
              className="size-5 accent-primary"
              checked={chosen.has(item.id)}
              onChange={(event) => {
                const next = new Set(chosen);
                if (event.target.checked) next.add(item.id);
                else next.delete(item.id);
                setChosen(next);
              }}
            />
            <span>
              <span className="font-medium">{item.testCode}</span> {item.testName}{' '}
              <span className="text-sm text-muted-foreground">{t(`itemStatus.${item.status}`)}</span>
            </span>
          </label>
        ))}
        {noneChosen ? (
          <p role="alert" className="text-sm text-danger">
            {t('cancellation.testsRequired')}
          </p>
        ) : null}
      </fieldset>
      <Field
        id={`${id}-reason`}
        label={t('cancellation.reason')}
        error={noReason ? t('cancellation.reasonRequired') : undefined}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            value={reason}
            rows={2}
            maxLength={REASON_LENGTH}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      {cancel.error === null ? null : <ProblemAlert problem={cancel.error} />}
      <div className="flex gap-3">
        <Button type="submit" variant="danger" disabled={cancel.isPending}>
          {cancel.isPending ? t('cancellation.saving') : t('cancellation.save')}
        </Button>
        <Button variant="secondary" disabled={cancel.isPending} onClick={onDone}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}
