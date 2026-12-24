import { zodResolver } from '@hookform/resolvers/zod';
import { ApiProblem } from '@labos/api-client';
import type { DayTakings, NewDayClose } from '@labos/api-client/billing';
import { formatSignedRupees } from '@labos/i18n';
import { Button, Field, Input, Textarea } from '@labos/ui';
import { type ReactNode, useEffect, useId } from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { typedRupees } from '../bills/payment-form';
import {
  cashLeft,
  type DayCloseValues,
  dayCloseSchema,
  differences,
  differs,
  isDayCloseValidationKey,
  MAX_CLOSE_REASON,
  MAX_HANDED_TO,
  serverDayCloseError,
} from './day-close-form';
import { Difference } from './takings';

interface CloseFormProps {
  siteId: string;
  date: string;
  takings: DayTakings;
  /** What the till is taken to have started with. */
  floatPaise: number;
  /** Whose day a supervisor closes, which always needs a reason (ADR-139); absent for one's own. */
  forName?: string;
  closing: boolean;
  problem: ApiProblem | null;
  onClose: (close: NewDayClose) => void;
}

const AMOUNTS = ['cash', 'upi', 'card'] as const;

/** What was counted, against what [takings] expect, and what became of the cash (ADR-056, ADR-139). */
export function CloseForm(props: CloseFormProps) {
  const { siteId, date, takings, floatPaise, forName, closing, problem, onClose } = props;
  const { t } = useTranslation(['billing', 'common']);
  const id = useId();
  const form = useForm<DayCloseValues, unknown, NewDayClose>({
    resolver: zodResolver(dayCloseSchema(siteId, date, takings, forName !== undefined)),
    defaultValues: {
      float: typedRupees(floatPaise),
      cash: '',
      upi: '',
      card: '',
      reason: '',
      banked: '',
      handedOver: '',
      handedOverTo: '',
    },
    mode: 'onTouched',
  });
  const { setError, register } = form;
  const values = useWatch({ control: form.control });
  const typed = { ...form.getValues(), ...values };
  const difference = differences(typed, takings);
  const left = cashLeft(typed);
  const errors = form.formState.errors;
  const message = (key: string | undefined) =>
    key === undefined
      ? undefined
      : isDayCloseValidationKey(key)
        ? t(`dayClose.validation.${key}`)
        : t('common:errors.fallback');
  const placed =
    problem instanceof ApiProblem && problem.errors.some((error) => serverDayCloseError(error.field, error.code));
  useEffect(() => {
    if (!(problem instanceof ApiProblem)) return;
    problem.errors.forEach((error) => {
      const at = serverDayCloseError(error.field, error.code);
      if (at !== null) setError(at.field, { message: at.message }, { shouldFocus: true });
    });
  }, [problem, setError]);
  const amount = (
    name: 'float' | 'cash' | 'upi' | 'card' | 'banked' | 'handedOver',
    hint?: ReactNode,
    required = false,
  ) => (
    <Field
      key={name}
      id={`${id}-${name}`}
      label={t(`dayClose.form.${name}`)}
      hint={hint}
      error={message(errors[name]?.message)}
      required={required}
    >
      {(control) => <Input {...control} {...register(name)} inputMode="decimal" className="max-w-40" />}
    </Field>
  );

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4"
      onSubmit={(event) => {
        void form.handleSubmit(onClose)(event);
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {forName === undefined ? t('dayClose.form.title') : t('dayClose.form.titleFor', { name: forName })}
      </h2>
      <p className="text-sm text-muted-foreground">{t('dayClose.form.hint')}</p>
      {problem === null || placed ? null : <ProblemAlert problem={problem} />}
      <div className="grid gap-4 sm:grid-cols-4">
        {amount('float', t('dayClose.form.floatHint'))}
        {AMOUNTS.map((name) => {
          const paise = difference[name];
          return amount(name, paise === undefined ? undefined : <Difference paise={paise} />, true);
        })}
      </div>
      {forName !== undefined || differs(typed, takings) ? (
        <Field
          id={`${id}-reason`}
          label={t(forName === undefined ? 'dayClose.form.reason' : 'dayClose.form.reasonFor')}
          hint={t('dayClose.form.reasonHint')}
          error={message(errors.reason?.message)}
          required
        >
          {(control) => <Textarea {...control} {...register('reason')} maxLength={MAX_CLOSE_REASON} rows={2} />}
        </Field>
      ) : null}
      <fieldset className="flex flex-col gap-4">
        <legend className="mb-2 font-medium">{t('dayClose.form.cashTitle')}</legend>
        <div className="grid gap-4 sm:grid-cols-3">
          {amount('banked')}
          {amount('handedOver')}
          <Field
            id={`${id}-handedOverTo`}
            label={t('dayClose.form.handedOverTo')}
            error={message(errors.handedOverTo?.message)}
          >
            {(control) => (
              <Input {...control} {...register('handedOverTo')} maxLength={MAX_HANDED_TO} autoComplete="off" />
            )}
          </Field>
        </div>
        {left === undefined ? null : (
          <p className="text-sm" aria-live="polite">
            {t('dayClose.form.left', { amount: formatSignedRupees(left) })}
          </p>
        )}
      </fieldset>
      <Button type="submit" className="w-fit" disabled={closing}>
        {closing ? t('dayClose.form.closing') : t('dayClose.form.submit')}
      </Button>
    </form>
  );
}
