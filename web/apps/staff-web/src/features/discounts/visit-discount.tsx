import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  type Discount,
  getListVisitDiscountsQueryKey,
  useCreateDiscount,
  useWithdrawDiscount,
} from '@labos/api-client/billing';
import { useOutcome } from '@labos/api-client/outcomes';
import { formatRupees } from '@labos/i18n';
import { Alert, Badge, Button, ChoiceGroup, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import {
  type DiscountField,
  type DiscountKind,
  type DiscountProblem,
  MAX_NOTE,
  serverDiscountProblem,
  toNewDiscount,
} from './discount-terms';
import { DiscountPermissions } from './permissions';

/** The discount that waits or is approved, if the visit has one: at most one does. */
export function liveDiscount(discounts: readonly Discount[]): Discount | undefined {
  return discounts.find((discount) => discount.status === 'pending' || discount.status === 'approved');
}

/** A discount's amount, with the percent asked for when it was one: "₹89.50 (15%)". */
export function DiscountAmount({ discount }: { discount: Discount }) {
  return (
    <span className="tabular-nums">
      {formatRupees(discount.amountPaise)}
      {discount.percent === undefined ? null : ` (${String(discount.percent)}%)`}
    </span>
  );
}

interface VisitDiscountProps {
  visitId: string;
  /** The visit's total, which a discount is a part of. */
  subtotalPaise: number;
  /** The visit's discounts, newest first. */
  discounts: readonly Discount[];
}

/**
 * A visit's discount before its bill (ADR-053): the one that waits or is approved, with a way to
 * withdraw it, or else the way to ask for one, and why the last was refused.
 */
export function VisitDiscount({ visitId, subtotalPaise, discounts }: VisitDiscountProps) {
  const { t } = useTranslation('billing');
  const canRequest = useCan(DiscountPermissions.request);
  const [asking, setAsking] = useState(false);
  const [message, setMessage] = useOutcome();
  const live = liveDiscount(discounts);
  const last = discounts[0];

  return (
    <div className="flex flex-col gap-3">
      {message === undefined ? null : <Alert tone="success">{message}</Alert>}
      {live === undefined ? (
        <>
          {last?.status === 'refused' ? (
            <p>
              {t('discount.refused', { by: last.decidedBy ?? '' })} <q>{last.note}</q>
            </p>
          ) : null}
          {!canRequest ? null : asking ? (
            <DiscountForm
              visitId={visitId}
              subtotalPaise={subtotalPaise}
              onCancel={() => {
                setAsking(false);
              }}
              onAsked={(discount) => {
                setAsking(false);
                setMessage(t(discount.status === 'approved' ? 'discount.approvedNow' : 'discount.sent'));
              }}
            />
          ) : (
            <Button
              variant="secondary"
              className="w-fit"
              onClick={() => {
                setMessage(undefined);
                setAsking(true);
              }}
            >
              {t('discount.give')}
            </Button>
          )}
        </>
      ) : (
        <LiveDiscount
          visitId={visitId}
          discount={live}
          canWithdraw={canRequest}
          onWithdrawn={() => {
            setMessage(t('discount.withdrawn'));
          }}
        />
      )}
    </div>
  );
}

interface LiveDiscountProps {
  visitId: string;
  discount: Discount;
  canWithdraw: boolean;
  onWithdrawn: () => void;
}

function LiveDiscount({ visitId, discount, canWithdraw, onWithdrawn }: LiveDiscountProps) {
  const { t } = useTranslation('billing');
  const queryClient = useQueryClient();
  const withdraw = useWithdrawDiscount({
    mutation: {
      onSuccess: () => {
        void queryClient.invalidateQueries({ queryKey: getListVisitDiscountsQueryKey({ visitId }) });
        onWithdrawn();
      },
    },
  });
  const pending = discount.status === 'pending';

  return (
    <div className="flex flex-col gap-2">
      <p className="flex flex-wrap items-center gap-2">
        <span>{t('discount.label')}</span> <DiscountAmount discount={discount} />{' '}
        <Badge tone={pending ? 'warning' : 'success'}>{t(`discountStatus.${discount.status}`)}</Badge>{' '}
        <span className="text-muted-foreground">{discount.reason}</span>
      </p>
      {pending ? <p className="text-sm text-muted-foreground">{t('discount.waits')}</p> : null}
      {withdraw.error === null ? null : <ProblemAlert problem={withdraw.error} />}
      {canWithdraw ? (
        <Button
          variant="ghost"
          size="sm"
          className="w-fit"
          disabled={withdraw.isPending}
          onClick={() => {
            withdraw.mutate({ discountId: discount.id, headers: { 'If-Match': `"${String(discount.version)}"` } });
          }}
        >
          {withdraw.isPending ? t('discount.withdrawing') : t('discount.withdraw')}
        </Button>
      ) : null}
    </div>
  );
}

interface DiscountFormProps {
  visitId: string;
  subtotalPaise: number;
  onCancel: () => void;
  onAsked: (discount: Discount) => void;
}

function DiscountForm({ visitId, subtotalPaise, onCancel, onAsked }: DiscountFormProps) {
  const { t } = useTranslation('billing');
  const id = useId();
  const queryClient = useQueryClient();
  const valueInput = useRef<HTMLInputElement>(null);
  const reasonInput = useRef<HTMLInputElement>(null);
  const [idempotencyKey] = useState(newIdempotencyKey);
  const [kind, setKind] = useState<DiscountKind>('percent');
  const [value, setValue] = useState('');
  const [reason, setReason] = useState('');
  const [problems, setProblems] = useState<Partial<Record<DiscountField, DiscountProblem>>>({});
  const create = useCreateDiscount({
    mutation: {
      onSuccess: (discount) => {
        void queryClient.invalidateQueries({ queryKey: getListVisitDiscountsQueryKey({ visitId }) });
        onAsked(discount);
      },
      onError: (error) => {
        if (!(error instanceof ApiProblem)) return;
        const placed: Partial<Record<DiscountField, DiscountProblem>> = {};
        for (const each of error.errors) {
          const found = serverDiscountProblem(each.field, each.code);
          if (found !== null) placed[found.field] ??= found.problem;
        }
        setProblems(placed);
        focusFirst(placed);
      },
    },
  });
  const placed = Object.keys(problems).length > 0;

  function focusFirst(found: Partial<Record<DiscountField, DiscountProblem>>) {
    if (found.value !== undefined) valueInput.current?.focus();
    else if (found.reason !== undefined) reasonInput.current?.focus();
  }

  useEffect(() => {
    valueInput.current?.focus();
  }, []);

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        const checked = toNewDiscount(visitId, { kind, value, reason }, subtotalPaise);
        if ('problems' in checked) {
          setProblems(checked.problems);
          focusFirst(checked.problems);
          return;
        }
        setProblems({});
        create.mutate({ data: checked.data, headers: { 'Idempotency-Key': idempotencyKey } });
      }}
    >
      <h3 id={`${id}-title`} className="font-medium">
        {t('discount.form.title', { total: formatRupees(subtotalPaise) })}
      </h3>
      {create.error === null || placed ? null : <ProblemAlert problem={create.error} />}
      <ChoiceGroup
        name={`${id}-kind`}
        legend={t('discount.form.kind')}
        choices={[
          { value: 'percent', label: t('discount.form.percent') },
          { value: 'amount', label: t('discount.form.amount') },
        ]}
        value={kind}
        onChange={(next) => {
          setKind(next);
          setProblems(({ reason: reasonProblem }) => (reasonProblem === undefined ? {} : { reason: reasonProblem }));
        }}
      />
      <Field
        id={`${id}-value`}
        label={kind === 'percent' ? t('discount.form.percentLabel') : t('discount.form.amountLabel')}
        hint={kind === 'percent' ? t('discount.form.percentHint') : t('discount.form.amountHint')}
        error={problems.value === undefined ? undefined : t(`discount.validation.${problems.value}`)}
        required
      >
        {(control) => (
          <Input
            {...control}
            ref={valueInput}
            value={value}
            inputMode="decimal"
            autoComplete="off"
            className="max-w-32 tabular-nums"
            onChange={(event) => {
              setValue(event.target.value);
            }}
          />
        )}
      </Field>
      <Field
        id={`${id}-reason`}
        label={t('discount.form.reason')}
        hint={t('discount.form.reasonHint')}
        error={problems.reason === undefined ? undefined : t(`discount.validation.${problems.reason}`)}
        required
      >
        {(control) => (
          <Input
            {...control}
            ref={reasonInput}
            value={reason}
            maxLength={MAX_NOTE}
            autoComplete="off"
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="flex gap-3">
        <Button type="submit" disabled={create.isPending}>
          {create.isPending ? t('discount.form.asking') : t('discount.form.submit')}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t('discount.form.cancel')}
        </Button>
      </div>
    </form>
  );
}
