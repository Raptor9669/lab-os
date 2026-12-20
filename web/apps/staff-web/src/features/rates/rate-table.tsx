import { newIdempotencyKey } from '@labos/api-client';
import {
  getGetRateCardQueryKey,
  getGetWalkInRatesQueryKey,
  type PackageRateItem,
  type Price,
  type RateCard,
  type RateCardDetails,
  type RateItem,
  type ScheduledPrice,
  useSetRateCardPackagePrice,
  useSetRateCardPrice,
  useSetWalkInPackagePrice,
  useSetWalkInPrice,
  useWithdrawRateCardPackagePrice,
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
import { Fragment, useEffect, useId, useMemo, useState } from 'react';
import { useForm, type UseFormRegisterReturn, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { registerOpeningField } from '../../app/forms';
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

/** What a row prices: a test, or a package of tests (ADR-052). */
export type RateKind = 'test' | 'package';

/** A test or a package on a card, with its price now and the next change. */
export interface RateRow {
  id: string;
  code: string;
  name: string;
  /** For a package, its tests' codes. */
  detail?: string;
  current?: Price;
  next?: ScheduledPrice;
}

export function testRow(item: RateItem): RateRow {
  return { id: item.testId, code: item.code, name: item.name, current: item.current, next: item.next };
}

export function packageRow(item: PackageRateItem): RateRow {
  return {
    id: item.packageId,
    code: item.code,
    name: item.name,
    detail: item.tests.map((test) => test.code).join(', '),
    current: item.current,
    next: item.next,
  };
}

interface RateTableProps {
  kind: RateKind;
  rows: readonly RateRow[];
  canManage: boolean;
  /** The rate card the prices are on; absent for the walk-in card. */
  cardId?: string;
  /** Says what was saved, or clears the last message when a form opens. */
  onNotice: (message: string | undefined) => void;
}

type Editing = { id: string; form: 'price' | 'withdrawal' } | undefined;

/** How many rows the table shows at first, and adds each time more are asked for. */
const PAGE_SIZE = 50;

/**
 * Every test, or every package, the lab can order, by code, with its price on a card now and the
 * next change scheduled. The admin changes a price in place, from now or from a later day, and
 * takes one off a named card. A lab's list runs to hundreds of rows, so it shows a page at a time;
 * the search above it finds the rest.
 */
export function RateTable({ kind, rows, canManage, cardId, onNotice }: RateTableProps) {
  const { t } = useTranslation(['pricing', 'common']);
  const [editing, setEditing] = useState<Editing>();
  const [shown, setShown] = useState(PAGE_SIZE);
  const open = (id: string, form: 'price' | 'withdrawal') => {
    setEditing({ id, form });
    onNotice(undefined);
  };
  const close = (message?: string) => {
    setEditing(undefined);
    if (message !== undefined) onNotice(message);
  };

  return (
    <>
      <Table>
        <TableHead>
          <tr>
            <TableHeader>{t('rates.columns.code')}</TableHeader>
            <TableHeader>{kind === 'test' ? t('rates.columns.name') : t('rates.columns.package')}</TableHeader>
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
          {rows.slice(0, shown).map((item) => (
            <Fragment key={item.id}>
              <TableRow>
                <TableCell className="font-medium">{item.code}</TableCell>
                <TableCell>
                  {item.detail === undefined ? (
                    item.name
                  ) : (
                    <span className="flex flex-col">
                      <span>{item.name}</span> <span className="text-xs text-muted-foreground">{item.detail}</span>
                    </span>
                  )}
                </TableCell>
                <TableCell>
                  {item.current === undefined ? (
                    <span className="text-muted-foreground">
                      {cardId === undefined ? t('rates.notPriced') : t('rates.notOnCard')}
                    </span>
                  ) : (
                    <span className="flex flex-col">
                      <span>{formatRupees(item.current.amountPaise)}</span>{' '}
                      <span className="text-xs text-muted-foreground">
                        {t('rates.since', { date: effectiveDate(item.current) })}
                      </span>
                    </span>
                  )}
                </TableCell>
                <TableCell>{item.next === undefined ? null : <NextChange next={item.next} />}</TableCell>
                {canManage ? (
                  <TableCell className="text-right">
                    {editing?.id === item.id ? null : (
                      <span className="flex justify-end gap-1">
                        <Button
                          variant="ghost"
                          aria-label={t('rates.changeOf', { code: item.code })}
                          onClick={() => {
                            open(item.id, 'price');
                          }}
                        >
                          {t('rates.change')}
                        </Button>
                        {cardId !== undefined &&
                        (item.current !== undefined || item.next?.amountPaise !== undefined) ? (
                          <Button
                            variant="ghost"
                            aria-label={t('rates.withdrawOf', { code: item.code })}
                            onClick={() => {
                              open(item.id, 'withdrawal');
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
              {editing?.id === item.id ? (
                <tr>
                  <TableCell colSpan={5} className="bg-muted/40">
                    {editing.form === 'price' ? (
                      <PriceForm kind={kind} item={item} cardId={cardId} onClose={close} />
                    ) : cardId === undefined ? null : (
                      <WithdrawalForm kind={kind} item={item} cardId={cardId} onClose={close} />
                    )}
                  </TableCell>
                </tr>
              ) : null}
            </Fragment>
          ))}
        </TableBody>
      </Table>
      {rows.length > shown ? (
        <div className="flex flex-wrap items-center gap-3">
          <Button
            variant="secondary"
            onClick={() => {
              setShown(shown + PAGE_SIZE);
            }}
          >
            {t('common:actions.showMore')}
          </Button>
          <p className="text-sm text-muted-foreground">{t('rates.showing', { shown, total: rows.length })}</p>
        </div>
      ) : null}
    </>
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

/** Changes the card the table shows with [change], so the page needs no reload. */
function updateCard(queryClient: QueryClient, cardId: string | undefined, change: <T extends RateCard>(card: T) => T) {
  if (cardId === undefined) {
    queryClient.setQueryData<RateCard>(getGetWalkInRatesQueryKey(), (card) =>
      card === undefined ? card : change(card),
    );
  } else {
    queryClient.setQueryData<RateCardDetails>(getGetRateCardQueryKey(cardId), (card) =>
      card === undefined ? card : change(card),
    );
  }
}

/** Puts [saved] in place of its test on the card the table shows. */
function rememberTest(queryClient: QueryClient, cardId: string | undefined, saved: RateItem) {
  updateCard(queryClient, cardId, (card) => ({
    ...card,
    items: card.items.map((each) => (each.testId === saved.testId ? saved : each)),
  }));
}

/** Puts [saved] in place of its package on the card the table shows. */
function rememberPackage(queryClient: QueryClient, cardId: string | undefined, saved: PackageRateItem) {
  updateCard(queryClient, cardId, (card) => ({
    ...card,
    packages: card.packages.map((each) => (each.packageId === saved.packageId ? saved : each)),
  }));
}

interface RowFormProps {
  kind: RateKind;
  item: RateRow;
  onClose: (message?: string) => void;
}

/**
 * Sets a test's or a package's price on a card, from now or from the start of a later day. One
 * idempotency key covers the form, so a retry after a lost response never sets the price twice.
 */
function PriceForm({ kind, item, cardId, onClose }: RowFormProps & { cardId: string | undefined }) {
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
  const onSuccess = (saved: RateRow) => {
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
  const testSaved = (saved: RateItem) => {
    rememberTest(queryClient, cardId, saved);
    onSuccess(testRow(saved));
  };
  const packageSaved = (saved: PackageRateItem) => {
    rememberPackage(queryClient, cardId, saved);
    onSuccess(packageRow(saved));
  };
  const testWalkIn = useSetWalkInPrice({ mutation: { onSuccess: testSaved } });
  const testOnCard = useSetRateCardPrice({ mutation: { onSuccess: testSaved } });
  const packageWalkIn = useSetWalkInPackagePrice({ mutation: { onSuccess: packageSaved } });
  const packageOnCard = useSetRateCardPackagePrice({ mutation: { onSuccess: packageSaved } });
  const set =
    kind === 'test'
      ? cardId === undefined
        ? testWalkIn
        : testOnCard
      : cardId === undefined
        ? packageWalkIn
        : packageOnCard;

  useEffect(() => {
    form.setFocus('amount');
  }, [form]);

  const submit = form.handleSubmit((price) => {
    const headers = { 'Idempotency-Key': idempotencyKey };
    if (kind === 'test') {
      const data = { testId: item.id, ...price };
      if (cardId === undefined) testWalkIn.mutate({ data, headers });
      else testOnCard.mutate({ rateCardId: cardId, data, headers });
    } else {
      const data = { packageId: item.id, ...price };
      if (cardId === undefined) packageWalkIn.mutate({ data, headers });
      else packageOnCard.mutate({ rateCardId: cardId, data, headers });
    }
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
          {(control) => (
            <Input {...control} {...registerOpeningField(form, 'amount')} inputMode="decimal" className="max-w-40" />
          )}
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

/** Takes a test or a package off a named card, from now or from the start of a later day. */
function WithdrawalForm({ kind, item, cardId, onClose }: RowFormProps & { cardId: string }) {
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
  const onSuccess = (saved: RateRow) => {
    const next = saved.next;
    onClose(
      saved.current === undefined
        ? t('withdrawal.savedNow', { code: saved.code })
        : t('withdrawal.savedLater', { code: saved.code, date: next === undefined ? '' : effectiveDate(next) }),
    );
  };
  const testWithdrawal = useWithdrawRateCardPrice({
    mutation: {
      onSuccess: (saved) => {
        rememberTest(queryClient, cardId, saved);
        onSuccess(testRow(saved));
      },
    },
  });
  const packageWithdrawal = useWithdrawRateCardPackagePrice({
    mutation: {
      onSuccess: (saved) => {
        rememberPackage(queryClient, cardId, saved);
        onSuccess(packageRow(saved));
      },
    },
  });
  const withdraw = kind === 'test' ? testWithdrawal : packageWithdrawal;

  const submit = form.handleSubmit((change) => {
    const headers = { 'Idempotency-Key': idempotencyKey };
    if (kind === 'test') testWithdrawal.mutate({ rateCardId: cardId, data: { testId: item.id, ...change }, headers });
    else packageWithdrawal.mutate({ rateCardId: cardId, data: { packageId: item.id, ...change }, headers });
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

interface PriceTablesProps {
  card: RateCard;
  canManage: boolean;
  cardId?: string;
  onNotice: (message: string | undefined) => void;
}

/** Whether [row] matches what was typed: by code, name, or a package's tests. */
function matches(row: RateRow, words: string): boolean {
  if (words === '') return true;
  return [row.code, row.name, row.detail ?? ''].some((text) => text.toLowerCase().includes(words));
}

/**
 * A card's tests, then its packages when the lab has any (ADR-052), with a search over both by code
 * or name, since a lab's list runs to hundreds of tests.
 */
export function PriceTables({ card, canManage, cardId, onNotice }: PriceTablesProps) {
  const { t } = useTranslation('pricing');
  const id = useId();
  const [query, setQuery] = useState('');
  const words = query.trim().toLowerCase();
  const tests = useMemo(() => card.items.map(testRow).filter((row) => matches(row, words)), [card.items, words]);
  const packages = useMemo(
    () => card.packages.map(packageRow).filter((row) => matches(row, words)),
    [card.packages, words],
  );
  if (card.items.length === 0 && card.packages.length === 0) {
    return <p className="text-muted-foreground">{t('rates.empty')}</p>;
  }
  return (
    <>
      <Field id={`${id}-find`} label={t('rates.find')} hint={t('rates.findHint')} className="max-w-md">
        {(control) => (
          <Input
            {...control}
            type="search"
            autoComplete="off"
            value={query}
            onChange={(event) => {
              setQuery(event.target.value);
            }}
          />
        )}
      </Field>
      {tests.length === 0 && packages.length === 0 ? (
        <p className="text-muted-foreground" aria-live="polite">
          {t('rates.noMatch')}
        </p>
      ) : null}
      {tests.length === 0 ? null : (
        <RateTable key={words} kind="test" rows={tests} canManage={canManage} cardId={cardId} onNotice={onNotice} />
      )}
      {packages.length === 0 ? null : (
        <section aria-labelledby={`${id}-packages`} className="flex flex-col gap-2">
          <h2 id={`${id}-packages`} className="text-lg font-semibold">
            {t('rates.packages')}
          </h2>
          <RateTable
            key={words}
            kind="package"
            rows={packages}
            canManage={canManage}
            cardId={cardId}
            onNotice={onNotice}
          />
        </section>
      )}
    </>
  );
}
