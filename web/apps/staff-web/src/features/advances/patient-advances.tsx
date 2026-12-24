import { zodResolver } from '@hookform/resolvers/zod';
import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  getListDuesQueryKey,
  getListPatientAdvancesQueryKey,
  type MoneyMethod,
  type NewAdvance,
  useCreateAdvance,
  useListDues,
  useListPatientAdvances,
} from '@labos/api-client/billing';
import { type Site, useListSites } from '@labos/api-client/platform';
import { formatDateTime, formatRupees } from '@labos/i18n';
import {
  Button,
  Card,
  CardContent,
  CardHeader,
  ChoiceGroup,
  Field,
  Input,
  Select,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { Controller, useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { BillPermissions } from '../bills/permissions';
import { rememberedSite } from '../visits/visit-format';
import { takesReference } from '../bills/payment-reference';
import {
  ADVANCE_DEFAULTS,
  advanceSchema,
  type AdvanceValues,
  isAdvanceValidationKey,
  serverReferenceError,
} from './advance-form';

/**
 * The person's advances, on any of their records, with what is left of them, the bills they owe on,
 * and the way to take an advance (ADR-054, ADR-059); a record [merged] into another takes none.
 */
export function PatientAdvances({ patientId, merged = false }: { patientId: string; merged?: boolean }) {
  const { t } = useTranslation(['billing', 'common']);
  const titleId = useId();
  const canTake = useCan(BillPermissions.takePayment);
  const [taking, setTaking] = useState(false);

  return (
    <Card aria-labelledby={titleId}>
      <CardHeader className="flex flex-row flex-wrap items-center justify-between gap-3">
        <h2 id={titleId} className="text-lg font-semibold">
          {t('advances.title')}
        </h2>
        {canTake && !taking && !merged ? (
          <Button
            variant="secondary"
            onClick={() => {
              setTaking(true);
            }}
          >
            {t('advances.take')}
          </Button>
        ) : null}
      </CardHeader>
      <CardContent className="flex flex-col gap-6">
        {taking ? (
          <TakeAdvance
            patientId={patientId}
            onCancel={() => {
              setTaking(false);
            }}
          />
        ) : null}
        <AdvanceList patientId={patientId} />
        <PatientDues patientId={patientId} />
      </CardContent>
    </Card>
  );
}

function AdvanceList({ patientId }: { patientId: string }) {
  const { t } = useTranslation(['billing', 'common']);
  const clock = useLabClock();
  const advances = useListPatientAdvances({ patientId });

  if (advances.isError) return <ProblemAlert problem={advances.error} onRetry={() => void advances.refetch()} />;
  if (advances.isPending) return <p className="text-muted-foreground">{t('common:status.loading')}</p>;
  if (advances.data.items.length === 0) return <p className="text-muted-foreground">{t('advances.none')}</p>;
  return (
    <div className="flex flex-col gap-2">
      <p className="font-medium">{t('advances.left', { amount: formatRupees(advances.data.leftPaise) })}</p>
      <Table>
        <TableHead>
          <tr>
            <TableHeader>{t('advances.columns.number')}</TableHeader>
            <TableHeader>{t('advances.columns.receivedAt')}</TableHeader>
            <TableHeader>{t('advances.columns.method')}</TableHeader>
            <TableHeader className="text-right">{t('advances.columns.amount')}</TableHeader>
            <TableHeader className="text-right">{t('advances.columns.left')}</TableHeader>
          </tr>
        </TableHead>
        <TableBody>
          {advances.data.items.map((advance) => (
            <TableRow key={advance.id}>
              <TableCell>
                <Link
                  to="/advances/$advanceId"
                  params={{ advanceId: advance.id }}
                  className="font-mono font-medium text-primary underline-offset-4 hover:underline"
                >
                  {advance.number}
                </Link>
              </TableCell>
              <TableCell>{formatDateTime(advance.receivedAt, clock)}</TableCell>
              <TableCell>{t(`method.${advance.method}`)}</TableCell>
              <TableCell className="text-right tabular-nums">{formatRupees(advance.amountPaise)}</TableCell>
              <TableCell className="text-right tabular-nums">{formatRupees(advance.leftPaise)}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </div>
  );
}

function PatientDues({ patientId }: { patientId: string }) {
  const { t } = useTranslation(['billing', 'common']);
  const titleId = useId();
  const clock = useLabClock();
  const dues = useListDues({ patientId });

  if (dues.isError) return <ProblemAlert problem={dues.error} onRetry={() => void dues.refetch()} />;
  if (dues.isPending) return <p className="text-muted-foreground">{t('common:status.loading')}</p>;
  return (
    <section aria-labelledby={titleId} className="flex flex-col gap-2">
      <h3 id={titleId} className="font-medium">
        {dues.data.count === 0
          ? t('dues.noneForPatient')
          : t('dues.forPatient', { count: dues.data.count, amount: formatRupees(dues.data.totalDuePaise) })}
      </h3>
      {dues.data.count === 0 ? null : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('dues.columns.bill')}</TableHeader>
              <TableHeader>{t('dues.columns.issuedAt')}</TableHeader>
              <TableHeader className="text-right">{t('dues.columns.due')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {dues.data.items.map((due) => (
              <TableRow key={due.billId}>
                <TableCell>
                  <Link
                    to="/bills/$billId"
                    params={{ billId: due.billId }}
                    className="font-mono font-medium text-primary underline-offset-4 hover:underline"
                  >
                    {due.number}
                  </Link>
                </TableCell>
                <TableCell>{formatDateTime(due.issuedAt, clock)}</TableCell>
                <TableCell className="text-right tabular-nums">{formatRupees(due.duePaise)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </section>
  );
}

/** The sites the advance may be taken at, once known. */
function TakeAdvance({ patientId, onCancel }: { patientId: string; onCancel: () => void }) {
  const { t } = useTranslation('common');
  const sites = useListSites();
  if (sites.isError) return <ProblemAlert problem={sites.error} onRetry={() => void sites.refetch()} />;
  if (sites.isPending) return <p className="text-muted-foreground">{t('status.loading')}</p>;
  return (
    <AdvanceForm
      patientId={patientId}
      sites={sites.data.items.filter((site) => site.status === 'active')}
      onCancel={onCancel}
    />
  );
}

interface AdvanceFormProps {
  patientId: string;
  sites: readonly Site[];
  onCancel: () => void;
}

/**
 * Takes an advance in cash or by UPI at a site, and opens its receipt. One idempotency key covers the
 * form, so a retry after a lost response never takes the money twice.
 */
function AdvanceForm({ patientId, sites, onCancel }: AdvanceFormProps) {
  const { t } = useTranslation(['billing', 'common']);
  const id = useId();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [idempotencyKey] = useState(newIdempotencyKey);
  const [siteId, setSiteId] = useState(() => {
    const remembered = rememberedSite();
    return sites.find((site) => site.id === remembered)?.id ?? sites[0]?.id ?? '';
  });
  const form = useForm<AdvanceValues, unknown, NewAdvance>({
    resolver: zodResolver(advanceSchema(patientId, siteId)),
    defaultValues: ADVANCE_DEFAULTS,
    mode: 'onTouched',
  });
  const method = useWatch({ control: form.control, name: 'method' });
  const errors = form.formState.errors;
  const message = (key: string | undefined) =>
    key === undefined
      ? undefined
      : isAdvanceValidationKey(key)
        ? t(`advances.validation.${key}`)
        : t('common:errors.fallback');

  const take = useCreateAdvance({
    mutation: {
      onSuccess: (advance) => {
        void queryClient.invalidateQueries({ queryKey: getListPatientAdvancesQueryKey({ patientId }) });
        void queryClient.invalidateQueries({ queryKey: getListDuesQueryKey() });
        void navigate({
          to: '/advances/$advanceId',
          params: { advanceId: advance.id },
          state: { advanceTaken: true },
        });
      },
      onError: (problem) => {
        if (!(problem instanceof ApiProblem)) return;
        problem.errors.forEach((error) => {
          const key = serverReferenceError(error.field, error.code);
          if (key !== null) form.setError('reference', { message: key }, { shouldFocus: true });
        });
      },
    },
  });
  // A problem the form shows at its reference isn't repeated above it.
  const placed =
    take.error instanceof ApiProblem &&
    take.error.errors.some((error) => serverReferenceError(error.field, error.code));

  const submit = form.handleSubmit((advance) => {
    take.mutate({ data: advance, headers: { 'Idempotency-Key': idempotencyKey } });
  });

  return (
    <form
      noValidate
      aria-label={t('advances.formTitle')}
      className="flex flex-col gap-4 rounded-md border p-4"
      onSubmit={(event) => void submit(event)}
    >
      {take.error === null || placed ? null : <ProblemAlert problem={take.error} />}
      {sites.length > 1 ? (
        <Field id={`${id}-site`} label={t('advances.site')} className="max-w-sm">
          {(control) => (
            <Select
              {...control}
              value={siteId}
              onChange={(event) => {
                setSiteId(event.target.value);
              }}
            >
              {sites.map((site) => (
                <option key={site.id} value={site.id}>
                  {site.name}
                </option>
              ))}
            </Select>
          )}
        </Field>
      ) : null}
      <Controller
        control={form.control}
        name="method"
        render={({ field }) => (
          <ChoiceGroup<MoneyMethod>
            name={`${id}-method`}
            legend={t('payment.method')}
            choices={[
              { value: 'cash', label: t('method.cash') },
              { value: 'upi', label: t('method.upi') },
              { value: 'card', label: t('method.card') },
              { value: 'bank-transfer', label: t('method.bank-transfer') },
            ]}
            value={field.value}
            onChange={field.onChange}
            inputRef={field.ref}
          />
        )}
      />
      <div className="flex flex-wrap items-start gap-6">
        <Field id={`${id}-amount`} label={t('payment.amount')} error={message(errors.amount?.message)} required>
          {(control) => <Input {...control} {...form.register('amount')} inputMode="decimal" className="max-w-40" />}
        </Field>
        {takesReference(method) ? (
          <Field
            id={`${id}-reference`}
            label={t(`payment.references.${method}.label`)}
            hint={t(`payment.references.${method}.hint`)}
            error={message(errors.reference?.message)}
            required
          >
            {(control) => (
              <Input {...control} {...form.register('reference')} autoComplete="off" className="max-w-60 font-mono" />
            )}
          </Field>
        ) : null}
      </div>
      <div className="flex flex-wrap gap-3">
        <Button type="submit" disabled={take.isPending || siteId === ''}>
          {take.isPending ? t('payment.submitting') : t('advances.submit')}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t('advances.cancel')}
        </Button>
      </div>
    </form>
  );
}
