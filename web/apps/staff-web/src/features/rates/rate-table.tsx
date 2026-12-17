import { newIdempotencyKey } from '@labos/api-client';
import {
  getGetRateCardQueryKey,
  getGetWalkInRatesQueryKey,
  type Price,
  type RateCard,
  type RateCardDetails,
  type RateItem,
  type ScheduledPrice,
  useSetRateCardPrice,
  useSetWalkInPrice,
  useWithdrawRateCardPrice,
} from '@labos/api-client/pricing';
import { formatDate, formatRupees, todayInIst } from '@labos/i18n';
import {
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
import { zodResolver } from '@hookform/resolvers/zod';
import { type QueryClient, useQueryClient } from '@tanstack/react-query';
import { Fragment, useEffect, useId, useState } from 'react';
import { useForm, type UseFormRegisterReturn, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import {
  emptyPrice,
  emptyWithdrawal,
  isPriceValidationKey,
  type PriceChange,
  priceSchema,
  type PriceTiming,
  type PriceValues,
  type WithdrawalChange,
  withdrawalSchema,
  type WithdrawalValues,
} from './price-form';

/** The day a price takes effect, in India: the date a rate list is read against. */
export function effectiveDate(price: Price | ScheduledPrice): string {
  return formatDate(todayInIst(new Date(price.effectiveFrom)));
}

interface RateTableProps {
  items: readonly RateItem[];
  canManage: boolean;
  /** The rate card the prices are on; absent for the walk-in card. */
  cardId?: string;
  /** Says what was saved, or clears the last message when a form opens. */
  onNotice: (message: string | undefined) => void;
}

type Editing = { testId: string; form: 'price' | 'withdrawal' } | undefined;

/**
 * Every test the lab can order, by code, with its price on a card now and the next change scheduled.
 * The admin changes a price in place, from now or from a later day, and takes a test off a named card.
 */
export function RateTable({ items, canManage, cardId, onNotice }: RateTableProps) {
  const { t } = useTranslation('pricing');
  const [editing, setEditing] = useState<Editing>();
  const open = (testId: string, form: 'price' | 'withdrawal') => {
    setEditing({ testId, form });
    onNotice(undefined);
  };
  const close = (message?: string) => {
    setEditing(undefined);
    if (message !== undefined) onNotice(message);
  };

  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('rates.columns.code')}</TableHeader>
          <TableHeader>{t('rates.columns.name')}</TableHeader>
          <TableHeader>{t('rates.columns.current')}</TableHeader>
          <TableHeader>{t('rates.columns.next')}</TableHeader>
          {canManage ? (
            <TableHeader>
              <span className="sr-only">{t('rates.columns.actions')}</span>
            </TableHeader>
          ) : null}
        </tr>
      </TableHead>
      <TableBody>
        {items.map((item) => (
          <Fragment key={item.testId}>
            <TableRow>
              <TableCell className="font-medium">{item.code}</TableCell>
              <TableCell>{item.name}</TableCell>
              <TableCell>
                {item.current === undefined ? (
                  <span className="text-muted-foreground">
                    {cardId === undefined ? t('rates.notPriced') : t('rates.notOnCard')}
                  </span>
                ) : (
                  <span className="flex flex-col">
                    <span>{formatRupees(item.current.amountPaise)}</span>
                    <span className="text-xs text-muted-foreground">
                      {t('rates.since', { date: effectiveDate(item.current) })}
                    </span>
                  </span>
                )}
              </TableCell>
              <TableCell>{item.next === undefined ? null : <NextChange next={item.next} />}</TableCell>
              {canManage ? (
                <TableCell className="text-right">
                  {editing?.testId === item.testId ? null : (
                    <span className="flex justify-end gap-1">
                      <Button
                        variant="ghost"
                        aria-label={t('rates.changeOf', { code: item.code })}
                        onClick={() => {
                          open(item.testId, 'price');
                        }}
                      >
                        {t('rates.change')}
                      </Button>
                      {cardId !== undefined && (item.current !== undefined || item.next?.amountPaise !== undefined) ? (
                        <Button
                          variant="ghost"
                          aria-label={t('rates.withdrawOf', { code: item.code })}
                          onClick={() => {
                            open(item.testId, 'withdrawal');
                          }}
                        >
                          {t('rates.withdraw')}
                        </Button>
                      ) : null}
                    </span>
                  )}
                </TableCell>
              ) : null}
            </TableRow>
            {editing?.testId === item.testId ? (
              <tr>
                <TableCell colSpan={5} className="bg-muted/40">
                  {editing.form === 'price' ? (
                    <PriceForm item={item} cardId={cardId} onClose={close} />
                  ) : cardId === undefined ? null : (
                    <WithdrawalForm item={item} cardId={cardId} onClose={close} />
                  )}
                </TableCell>
              </tr>
            ) : null}
          </Fragment>
        ))}
      </TableBody>
    </Table>
  );
}

/** A scheduled change: a new price, or the test coming off the card, from a day. */
function NextChange({ next }: { next: ScheduledPrice }) {
  const { t } = useTranslation('pricing');
  const date = effectiveDate(next);
  return next.amountPaise === undefined
    ? t('rates.comesOff', { date })
    : t('rates.nextChange', { price: formatRupees(next.amountPaise), date });
}

/** Puts [saved] in place of its test on the card the table shows, so the page needs no reload. */
function remember(queryClient: QueryClient, cardId: string | undefined, saved: RateItem) {
  const replace = (items: RateItem[]) => items.map((each) => (each.testId === saved.testId ? saved : each));
  if (cardId === undefined) {
    queryClient.setQueryData<RateCard>(getGetWalkInRatesQueryKey(), (card) =>
      card === undefined ? card : { items: replace(card.items) },
    );
  } else {
    queryClient.setQueryData<RateCardDetails>(getGetRateCardQueryKey(cardId), (card) =>
      card === undefined ? card : { ...card, items: replace(card.items) },
    );
  }
}

interface RowFormProps {
  item: RateItem;
  onClose: (message?: string) => void;
}

/**
 * Sets a test's price on a card, from now or from the start of a later day. One idempotency key
 * covers the form, so a retry after a lost response never sets the price twice.
 */
function PriceForm({ item, cardId, onClose }: RowFormProps & { cardId: string | undefined }) {
  const { t } = useTranslation(['pricing', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [today] = useState(todayInIst);
  const [idempotencyKey] = useState(newIdempotencyKey);
  const form = useForm<PriceValues, unknown, PriceChange>({
    resolver: zodResolver(priceSchema(today)),
    defaultValues: emptyPrice,
    mode: 'onTouched',
  });
  const errors = form.formState.errors;
  const onSuccess = (saved: RateItem) => {
    remember(queryClient, cardId, saved);
    const scheduled = form.getValues('timing') === 'day' ? saved.next : undefined;
    onClose(
      scheduled?.amountPaise === undefined
        ? t('price.savedNow', { code: saved.code, price: formatRupees(saved.current?.amountPaise ?? 0) })
        : t('price.savedLater', {
            code: saved.code,
            price: formatRupees(scheduled.amountPaise),
            date: effectiveDate(scheduled),
          }),
    );
  };
  const onWalkIn = useSetWalkInPrice({ mutation: { onSuccess } });
  const onCard = useSetRateCardPrice({ mutation: { onSuccess } });
  const set = cardId === undefined ? onWalkIn : onCard;

  useEffect(() => {
    form.setFocus('amount');
  }, [form]);

  const submit = form.handleSubmit((price) => {
    const data = { testId: item.testId, ...price };
    const headers = { 'Idempotency-Key': idempotencyKey };
    if (cardId === undefined) onWalkIn.mutate({ data, headers });
    else onCard.mutate({ rateCardId: cardId, data, headers });
  });

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4 py-2"
      onSubmit={(event) => void submit(event)}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {t('price.title', { code: item.code })}
      </h2>
      {set.error === null ? null : <ProblemAlert problem={set.error} />}
      <div className="flex flex-wrap items-start gap-6">
        <Field
          id={`${id}-amount`}
          label={t('price.amount')}
          hint={t('price.amountHint')}
          error={validationMessage(errors.amount?.message, t)}
          required
        >
          {(control) => <Input {...control} {...form.register('amount')} inputMode="decimal" className="max-w-40" />}
        </Field>
        <TimingFields
          id={id}
          timing={useWatch({ control: form.control, name: 'timing' })}
          onTiming={(timing) => {
            form.setValue('timing', timing);
          }}
          day={form.register('day')}
          dayError={validationMessage(errors.day?.message, t)}
        />
      </div>
      <div className="flex gap-3">
        <Button type="submit" disabled={set.isPending}>
          {set.isPending ? t('price.saving') : t('price.submit')}
        </Button>
        <Button
          type="button"
          variant="ghost"
          onClick={() => {
            onClose();
          }}
        >
          {t('price.cancel')}
        </Button>
      </div>
    </form>
  );
}

/** Takes a test off a named card, from now or from the start of a later day. */
function WithdrawalForm({ item, cardId, onClose }: RowFormProps & { cardId: string }) {
  const { t } = useTranslation(['pricing', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [today] = useState(todayInIst);
  const [idempotencyKey] = useState(newIdempotencyKey);
  const form = useForm<WithdrawalValues, unknown, WithdrawalChange>({
    resolver: zodResolver(withdrawalSchema(today)),
    defaultValues: emptyWithdrawal,
    mode: 'onTouched',
  });
  const withdraw = useWithdrawRateCardPrice({
    mutation: {
      onSuccess: (saved) => {
        remember(queryClient, cardId, saved);
        const next = saved.next;
        onClose(
          saved.current === undefined
            ? t('withdrawal.savedNow', { code: saved.code })
            : t('withdrawal.savedLater', { code: saved.code, date: next === undefined ? '' : effectiveDate(next) }),
        );
      },
    },
  });

  const submit = form.handleSubmit((change) => {
    withdraw.mutate({
      rateCardId: cardId,
      data: { testId: item.testId, ...change },
      headers: { 'Idempotency-Key': idempotencyKey },
    });
  });

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4 py-2"
      onSubmit={(event) => void submit(event)}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {t('withdrawal.title', { code: item.code })}
      </h2>
      <p className="max-w-prose text-sm text-muted-foreground">{t('withdrawal.intro')}</p>
      {withdraw.error === null ? null : <ProblemAlert problem={withdraw.error} />}
      <div className="flex flex-wrap items-start gap-6">
        <TimingFields
          id={id}
          timing={useWatch({ control: form.control, name: 'timing' })}
          onTiming={(timing) => {
            form.setValue('timing', timing);
          }}
          day={form.register('day')}
          dayError={validationMessage(form.formState.errors.day?.message, t)}
        />
      </div>
      <div className="flex gap-3">
        <Button type="submit" disabled={withdraw.isPending}>
          {withdraw.isPending ? t('withdrawal.saving') : t('withdrawal.submit')}
        </Button>
        <Button
          type="button"
          variant="ghost"
          onClick={() => {
            onClose();
          }}
        >
          {t('price.cancel')}
        </Button>
      </div>
    </form>
  );
}

interface TimingFieldsProps {
  id: string;
  timing: PriceTiming;
  onTiming: (timing: PriceTiming) => void;
  day: UseFormRegisterReturn;
  dayError: string | undefined;
}

/** Now, or from the start of a later day: the timing shared by a price and a withdrawal. */
function TimingFields({ id, timing, onTiming, day, dayError }: TimingFieldsProps) {
  const { t } = useTranslation('pricing');
  return (
    <>
      <ChoiceGroup<PriceTiming>
        name={`${id}-timing`}
        legend={t('price.when')}
        choices={[
          { value: 'now', label: t('price.now') },
          { value: 'day', label: t('price.onDay') },
        ]}
        value={timing}
        onChange={onTiming}
      />
      {timing === 'day' ? (
        <Field id={`${id}-day`} label={t('price.day')} hint={t('price.dayHint')} error={dayError} required>
          {(control) => <Input {...control} {...day} inputMode="numeric" className="max-w-40" />}
        </Field>
      ) : null}
    </>
  );
}

function validationMessage(key: string | undefined, t: ReturnType<typeof useTranslation<['pricing', 'common']>>['t']) {
  if (key === undefined) return undefined;
  return isPriceValidationKey(key) ? t(`price.validation.${key}`) : t('common:errors.fallback');
}
