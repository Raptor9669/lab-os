import type { PregnancyAnswer } from '@labos/api-client/orders';
import { ChoiceGroup, Field, Input } from '@labos/ui';
import { useId } from 'react';
import { useTranslation } from 'react-i18next';

/** What the desk typed of a pregnancy (ADR-110): whether, and for how many completed weeks if they are known. */
export interface PregnancyValues {
  answer: 'unknown' | 'no' | 'yes';
  weeks: string;
}

export const notAsked: PregnancyValues = { answer: 'unknown', weeks: '' };

const MAX_WEEKS = 42;
const WEEKS = /^\d{1,2}$/;

/** [values] as the server takes them, or undefined when the weeks aren't from 1 to 42. */
export function checkPregnancy({ answer, weeks }: PregnancyValues): PregnancyAnswer | undefined {
  if (answer === 'unknown') return {};
  if (answer === 'no') return { pregnant: false };
  const typed = weeks.trim();
  if (typed === '') return { pregnant: true };
  const gestationWeeks = WEEKS.test(typed) ? Number(typed) : 0;
  return gestationWeeks >= 1 && gestationWeeks <= MAX_WEEKS ? { pregnant: true, gestationWeeks } : undefined;
}

interface PregnancyFieldsProps {
  value: PregnancyValues;
  /** Whether the weeks last sent weren't from 1 to 42. */
  weeksProblem: boolean;
  onChange: (value: PregnancyValues) => void;
}

/** Whether the patient is pregnant and, if so, for how many weeks: reference ranges by trimester go by it. */
export function PregnancyFields({ value, weeksProblem, onChange }: PregnancyFieldsProps) {
  const { t } = useTranslation('orders');
  const id = useId();
  return (
    <div className="flex flex-col gap-4">
      <ChoiceGroup<PregnancyValues['answer']>
        name={`${id}-pregnancy`}
        legend={t('newVisit.pregnant')}
        choices={[
          { value: 'unknown', label: t('newVisit.pregnancy.unknown') },
          { value: 'no', label: t('newVisit.pregnancy.no') },
          { value: 'yes', label: t('newVisit.pregnancy.yes') },
        ]}
        value={value.answer}
        onChange={(answer) => {
          onChange({ ...value, answer });
        }}
      />
      {value.answer === 'yes' ? (
        <Field
          id={`${id}-weeks`}
          label={t('newVisit.pregnancy.weeks')}
          hint={t('newVisit.pregnancy.weeksHint')}
          error={weeksProblem ? t('newVisit.pregnancy.weeksProblem') : undefined}
          className="max-w-sm"
        >
          {(control) => (
            <Input
              {...control}
              value={value.weeks}
              inputMode="numeric"
              maxLength={2}
              autoComplete="off"
              onChange={(event) => {
                onChange({ ...value, weeks: event.target.value });
              }}
            />
          )}
        </Field>
      ) : null}
    </div>
  );
}
