import { newIdempotencyKey } from '@labos/api-client';
import {
  getGetWalkInRatesQueryKey,
  type Price,
  type RateCard,
  type RateItem,
  useGetWalkInRates,
  useSetWalkInPrice,
} from '@labos/api-client/pricing';
import { formatDate, formatRupees, todayInIst } from '@labos/i18n';
import {
  Alert,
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
import { useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { Fragment, useEffect, useId, useState } from 'react';
import { Controller, useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { RATES_FEATURE, RatePermissions } from './permissions';
import {
  emptyPrice,
  isPriceValidationKey,
  type PriceChange,
  priceSchema,
  type PriceTiming,
  type PriceValues,
} from './price-form';

export function RatesPage() {
  const { t } = useTranslation('pricing');
  useDocumentTitle(t('rates.title'));
  return (
    <ScreenAccess feature={RATES_FEATURE} permission={RatePermissions.view}>
      <WalkInRates />
    </ScreenAccess>
  );
}

/** The day a price takes effect, in India: the date a rate list is read against. */
export function effectiveDate(price: Price): string {
  return formatDate(todayInIst(new Date(price.effectiveFrom)));
}

/**
 * Every test the lab can order, by code, with its walk-in price now and the next change scheduled.
 * The admin changes a price in place, from now or from a later day.
 */
function WalkInRates() {
  const { t } = useTranslation(['pricing', 'common']);
  const canManage = useCan(RatePermissions.manage);
  const rates = useGetWalkInRates();
  const [editing, setEditing] = useState<string>();
  const [notice, setNotice] = useState<string>();

  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex max-w-3xl flex-col gap-1">
          <h1 className="text-xl font-semibold">{t('rates.title')}</h1>
          <p className="text-muted-foreground">{t('rates.intro')}</p>
        </div>
        <Button asChild variant="secondary">
          <Link to="/rates/list">{t('rates.printList')}</Link>
        </Button>
      </header>
      {notice === undefined ? null : <Alert tone="success">{notice}</Alert>}
      {rates.isError ? (
        <ProblemAlert problem={rates.error} onRetry={() => void rates.refetch()} />
      ) : rates.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : rates.data.items.length === 0 ? (
        <p className="text-muted-foreground">{t('rates.empty')}</p>
      ) : (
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
            {rates.data.items.map((item) => (
              <Fragment key={item.testId}>
                <TableRow>
                  <TableCell className="font-medium">{item.code}</TableCell>
                  <TableCell>{item.name}</TableCell>
                  <TableCell>
                    {item.current === undefined ? (
                      <span className="text-muted-foreground">{t('rates.notPriced')}</span>
                    ) : (
                      <span className="flex flex-col">
                        <span>{formatRupees(item.current.amountPaise)}</span>
                        <span className="text-xs text-muted-foreground">
                          {t('rates.since', { date: effectiveDate(item.current) })}
                        </span>
                      </span>
                    )}
                  </TableCell>
                  <TableCell>
                    {item.next === undefined
                      ? null
                      : t('rates.nextChange', {
                          price: formatRupees(item.next.amountPaise),
                          date: effectiveDate(item.next),
                        })}
                  </TableCell>
                  {canManage ? (
                    <TableCell className="text-right">
                      {editing === item.testId ? null : (
                        <Button
                          variant="ghost"
                          aria-label={t('rates.changeOf', { code: item.code })}
                          onClick={() => {
                            setEditing(item.testId);
                            setNotice(undefined);
                          }}
                        >
                          {t('rates.change')}
                        </Button>
                      )}
                    </TableCell>
                  ) : null}
                </TableRow>
                {editing === item.testId ? (
                  <tr>
                    <TableCell colSpan={5} className="bg-muted/40">
                      <PriceForm
                        item={item}
                        onCancel={() => {
                          setEditing(undefined);
                        }}
                        onSaved={(message) => {
                          setEditing(undefined);
                          setNotice(message);
                        }}
                      />
                    </TableCell>
                  </tr>
                ) : null}
              </Fragment>
            ))}
          </TableBody>
        </Table>
      )}
    </div>
  );
}

interface PriceFormProps {
  item: RateItem;
  onCancel: () => void;
  onSaved: (message: string) => void;
}

/**
 * Sets a test's walk-in price from now or from the start of a later day. One idempotency key covers
 * the form, so a retry after a lost response never sets the price twice.
 */
function PriceForm({ item, onCancel, onSaved }: PriceFormProps) {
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
  const timing = useWatch({ control: form.control, name: 'timing' });
  const errors = form.formState.errors;
  const message = (key: string | undefined) =>
    key === undefined
      ? undefined
      : isPriceValidationKey(key)
        ? t(`price.validation.${key}`)
        : t('common:errors.fallback');

  const set = useSetWalkInPrice({
    mutation: {
      onSuccess: (saved) => {
        queryClient.setQueryData<RateCard>(getGetWalkInRatesQueryKey(), (card) =>
          card === undefined
            ? card
            : { items: card.items.map((each) => (each.testId === saved.testId ? saved : each)) },
        );
        const scheduled = form.getValues('timing') === 'day' ? saved.next : undefined;
        onSaved(
          scheduled === undefined
            ? t('price.savedNow', { code: saved.code, price: formatRupees(saved.current?.amountPaise ?? 0) })
            : t('price.savedLater', {
                code: saved.code,
                price: formatRupees(scheduled.amountPaise),
                date: effectiveDate(scheduled),
              }),
        );
      },
    },
  });

  useEffect(() => {
    form.setFocus('amount');
  }, [form]);

  const submit = form.handleSubmit((price) => {
    set.mutate({ data: { testId: item.testId, ...price }, headers: { 'Idempotency-Key': idempotencyKey } });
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
          error={message(errors.amount?.message)}
          required
        >
          {(control) => <Input {...control} {...form.register('amount')} inputMode="decimal" className="max-w-40" />}
        </Field>
        <Controller
          control={form.control}
          name="timing"
          render={({ field }) => (
            <ChoiceGroup<PriceTiming>
              name={`${id}-timing`}
              legend={t('price.when')}
              choices={[
                { value: 'now', label: t('price.now') },
                { value: 'day', label: t('price.onDay') },
              ]}
              value={field.value}
              onChange={field.onChange}
              inputRef={field.ref}
            />
          )}
        />
        {timing === 'day' ? (
          <Field
            id={`${id}-day`}
            label={t('price.day')}
            hint={t('price.dayHint')}
            error={message(errors.day?.message)}
            required
          >
            {(control) => <Input {...control} {...form.register('day')} inputMode="numeric" className="max-w-40" />}
          </Field>
        ) : null}
      </div>
      <div className="flex gap-3">
        <Button type="submit" disabled={set.isPending}>
          {set.isPending ? t('price.saving') : t('price.submit')}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t('price.cancel')}
        </Button>
      </div>
    </form>
  );
}
