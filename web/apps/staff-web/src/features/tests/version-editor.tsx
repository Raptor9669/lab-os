import type { ApiProblem } from '@labos/api-client';
import { CollectionTimingMoment, Department, RangeSex, Trimester, Tube } from '@labos/api-client/catalog';
import { formatUnit } from '@labos/i18n';
import { Button, ChoiceGroup, Field, Input, Select, Textarea } from '@labos/ui';
import { useId, useState } from 'react';
import { Controller, type FieldError, useFieldArray, type UseFormReturn, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { BaseTestDetails } from '../catalogue/base-test-details';
import { BaseTestPicker } from '../catalogue/base-test-picker';
import { FieldMessage } from './field-message';
import { ReflexFields } from './reflex-fields';
import {
  AGE_UNITS,
  countsFrom,
  emptyAnswer,
  emptyParameter,
  ENTRIES,
  type Entry,
  emptyRange,
  isServerErrorCode,
  isValidationKey,
  limits,
  noCalculation,
  noDelta,
  noPossible,
  type VersionValues,
} from './version-form';

const PARAMETER_CODE = /^[A-Z][A-Z0-9-]{0,15}$/;

/** The message for a field: the form's own rule it breaks, or else what the server said of it. */
export type Message = (error: FieldError | undefined, serverField: string) => string | undefined;

function useMessage(problem: ApiProblem | null): Message {
  const { t } = useTranslation(['catalog', 'common']);
  return (error, serverField) => {
    const key = error?.message;
    if (key !== undefined && key !== '')
      return isValidationKey(key) ? t(`tests.validation.${key}`) : t('common:errors.fallback');
    const code = problem?.errorFor(serverField);
    if (code === undefined) return undefined;
    return isServerErrorCode(code) ? t(`tests.serverErrors.${code}`) : t('common:errors.fallback');
  };
}

interface VersionFieldsProps<Output> {
  form: UseFormReturn<VersionValues, unknown, Output>;
  /** The last save's problem, whose field errors are shown at their fields. */
  problem: ApiProblem | null;
  disabled: boolean;
}

/**
 * The fields of a version of a test: what it is, and its parameters, each a base test with its
 * decimals and reference ranges (ADR-037). Ages are typed in years, months or days and sent in days.
 */
export function VersionFields<Output>({ form, problem, disabled }: VersionFieldsProps<Output>) {
  const { t } = useTranslation('catalog');
  const id = useId();
  const message = useMessage(problem);
  const { errors } = form.formState;
  const { register } = form;
  const parameters = useFieldArray({ control: form.control, name: 'parameters' });
  const moment = useWatch({ control: form.control, name: 'timing.moment' });
  const parametersError = errors.parameters?.root ?? (errors.parameters as FieldError | undefined);

  return (
    <div className="flex flex-col gap-6">
      <div className="grid gap-4 sm:grid-cols-2">
        <Field id={`${id}-name`} label={t('tests.editor.name')} error={message(errors.name, 'name')} required>
          {(control) => <Input {...control} {...register('name')} maxLength={limits.name} autoComplete="off" />}
        </Field>
        <Field
          id={`${id}-department`}
          label={t('tests.editor.department')}
          hint={t('tests.editor.departmentHint')}
          error={message(errors.department, 'department')}
          required
        >
          {(control) => (
            <Select {...control} {...register('department')}>
              <option value="">{t('tests.editor.chooseDepartment')}</option>
              {Object.values(Department).map((department) => (
                <option key={department} value={department}>
                  {t(`tests.departments.${department}`)}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <Field id={`${id}-method`} label={t('tests.editor.method')} error={message(errors.method, 'method')}>
          {(control) => <Input {...control} {...register('method')} maxLength={limits.method} autoComplete="off" />}
        </Field>
        <Field id={`${id}-tube`} label={t('tests.editor.tube')} error={message(errors.tube, 'tube')} required>
          {(control) => (
            <Select {...control} {...register('tube')}>
              <option value="">{t('tests.editor.chooseTube')}</option>
              {Object.values(Tube).map((tube) => (
                <option key={tube} value={tube}>
                  {t(`tests.tubes.${tube}`)}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <div className="grid grid-cols-2 gap-4">
          <Field
            id={`${id}-routine`}
            label={t('tests.editor.routineHours')}
            error={message(errors.routineHours, 'turnaroundHours.routine')}
            required
          >
            {(control) => <Input {...control} {...register('routineHours')} inputMode="numeric" maxLength={3} />}
          </Field>
          <Field
            id={`${id}-urgent`}
            label={t('tests.editor.urgentHours')}
            error={message(errors.urgentHours, 'turnaroundHours.urgent')}
          >
            {(control) => <Input {...control} {...register('urgentHours')} inputMode="numeric" maxLength={3} />}
          </Field>
        </div>
        <Field
          id={`${id}-preparation`}
          label={t('tests.editor.preparation')}
          error={message(errors.preparation, 'preparation')}
          className="sm:col-span-2"
        >
          {(control) => <Textarea {...control} {...register('preparation')} rows={2} maxLength={limits.preparation} />}
        </Field>
        <div className="flex flex-col gap-1 sm:col-span-2">
          <label className="flex w-fit cursor-pointer items-center gap-3 font-medium">
            <input type="checkbox" className="size-5 shrink-0 accent-primary" {...register('sensitive')} />
            {t('tests.editor.sensitive')}
          </label>
          <p className="text-xs text-muted-foreground">{t('tests.editor.sensitiveHint')}</p>
        </div>
        <Field
          id={`${id}-timing`}
          label={t('tests.editor.timing')}
          hint={t('tests.editor.timingHint')}
          error={message(errors.timing?.moment, 'timing.moment')}
        >
          {(control) => (
            <Select {...control} {...register('timing.moment')}>
              <option value="">{t('tests.editor.anyTime')}</option>
              {Object.values(CollectionTimingMoment).map((each) => (
                <option key={each} value={each}>
                  {t(`tests.editor.moments.${each}`)}
                </option>
              ))}
            </Select>
          )}
        </Field>
        {countsFrom(moment) ? (
          <Field
            id={`${id}-timing-minutes`}
            label={t('tests.editor.timingMinutes')}
            error={message(errors.timing?.minutesAfter, 'timing.minutesAfter')}
            required
          >
            {(control) => <Input {...control} {...register('timing.minutesAfter')} inputMode="numeric" maxLength={4} />}
          </Field>
        ) : null}
        <fieldset className="flex flex-col gap-3 sm:col-span-2">
          <legend className="mb-1 text-sm font-medium">{t('tests.editor.stability')}</legend>
          <p className="max-w-prose text-sm text-muted-foreground">{t('tests.editor.stabilityHint')}</p>
          <div className="grid gap-4 sm:grid-cols-3">
            {(['roomHours', 'fridgeHours', 'frozenHours'] as const).map((field) => (
              <Field
                key={field}
                id={`${id}-stability-${field}`}
                label={t(`tests.editor.stabilityHours.${field}`)}
                error={message(errors.stability?.[field], `stability.${field}`)}
              >
                {(control) => (
                  <Input {...control} {...register(`stability.${field}`)} inputMode="numeric" maxLength={4} />
                )}
              </Field>
            ))}
          </div>
          <Field
            id={`${id}-stability-source`}
            label={t('tests.editor.stabilitySource')}
            error={message(errors.stability?.source, 'stability.source')}
          >
            {(control) => (
              <Input {...control} {...register('stability.source')} maxLength={limits.source} autoComplete="off" />
            )}
          </Field>
        </fieldset>
        <fieldset className="flex flex-col gap-3 sm:col-span-2">
          <legend className="mb-1 text-sm font-medium">{t('tests.editor.reportComment')}</legend>
          <p className="max-w-prose text-sm text-muted-foreground">{t('tests.editor.reportCommentHint')}</p>
          <Field
            id={`${id}-report-comment`}
            label={t('tests.editor.reportCommentText')}
            error={message(errors.reportComment?.text, 'reportComment.text')}
          >
            {(control) => (
              <Textarea {...control} {...register('reportComment.text')} rows={3} maxLength={limits.reportComment} />
            )}
          </Field>
          <Field
            id={`${id}-report-comment-source`}
            label={t('tests.editor.reportCommentSource')}
            error={message(errors.reportComment?.source, 'reportComment.source')}
          >
            {(control) => (
              <Input {...control} {...register('reportComment.source')} maxLength={limits.source} autoComplete="off" />
            )}
          </Field>
        </fieldset>
      </div>

      <fieldset className="flex flex-col gap-4">
        <legend className="mb-2 text-lg font-semibold">{t('tests.editor.parameters')}</legend>
        {parameters.fields.map((parameter, index) => (
          <ParameterFields
            key={parameter.id}
            form={form}
            index={index}
            message={message}
            disabled={disabled}
            onRemove={() => {
              parameters.remove(index);
            }}
          />
        ))}
        <FieldMessage text={message(parametersError, 'parameters')} />
        {parameters.fields.length < limits.parameters ? (
          <Button
            variant="secondary"
            size="sm"
            className="w-fit"
            disabled={disabled}
            onClick={() => {
              // Focus stays here: the new parameter starts with its base test, which fills in its code
              // and name, and leaving an empty code focused would mark it before it is filled in.
              parameters.append(emptyParameter(), { shouldFocus: false });
            }}
          >
            {t('tests.editor.addParameter')}
          </Button>
        ) : null}
      </fieldset>
    </div>
  );
}

interface ParameterFieldsProps<Output> {
  form: UseFormReturn<VersionValues, unknown, Output>;
  index: number;
  message: Message;
  disabled: boolean;
  onRemove: () => void;
}

function ParameterFields<Output>({ form, index, message, disabled, onRemove }: ParameterFieldsProps<Output>) {
  const { t } = useTranslation('catalog');
  const id = useId();
  const { register } = form;
  const errors = form.formState.errors.parameters?.[index];
  const at = `parameters[${String(index)}]`;
  const number = index + 1;
  const [picking, setPicking] = useState(false);
  const baseTest = useWatch({ control: form.control, name: `parameters.${index}.baseTest` });
  const name = useWatch({ control: form.control, name: `parameters.${index}.name` });
  const ranges = useFieldArray({ control: form.control, name: `parameters.${index}.ranges` });
  const rangesError = errors?.ranges?.root ?? (errors?.ranges as FieldError | undefined);
  const measured = baseTest?.unit !== undefined;

  return (
    <fieldset className="flex flex-col gap-4 rounded-md border border-border p-4">
      <legend className="px-1 font-medium">{t('tests.editor.parameter', { number })}</legend>
      <div className="grid gap-4 sm:grid-cols-[10rem_1fr]">
        <Field
          id={`${id}-code`}
          label={t('tests.editor.parameterCode')}
          error={message(errors?.code, `${at}.code`)}
          required
        >
          {(control) => (
            <Input
              {...control}
              {...register(`parameters.${index}.code`)}
              maxLength={limits.code}
              autoComplete="off"
              spellCheck={false}
              className="uppercase"
            />
          )}
        </Field>
        <Field
          id={`${id}-name`}
          label={t('tests.editor.parameterName')}
          error={message(errors?.name, `${at}.name`)}
          required
        >
          {(control) => (
            <Input {...control} {...register(`parameters.${index}.name`)} maxLength={limits.name} autoComplete="off" />
          )}
        </Field>
      </div>

      <Controller
        control={form.control}
        name={`parameters.${index}.baseTest`}
        render={({ field, fieldState }) => (
          <div className="flex flex-col gap-2">
            <span id={`${id}-base-test`} className="text-sm font-medium">
              {t('tests.editor.baseTest')}
            </span>
            {picking ? (
              <BaseTestPicker
                labName={name.trim() === '' ? t('tests.editor.parameter', { number }) : name}
                disabled={disabled}
                onCancel={() => {
                  setPicking(false);
                }}
                onPick={(picked) => {
                  field.onChange(picked);
                  // A rule reads the base test it was written for.
                  form.setValue(`parameters.${index}.reflexes`, []);
                  form.setValue(`parameters.${index}.displayUnit`, '');
                  // A result without a unit is text: it has no decimals and no ranges.
                  if (picked.unit === undefined) {
                    form.setValue(`parameters.${index}.decimals`, '');
                    form.setValue(`parameters.${index}.delta`, noDelta());
                    form.setValue(`parameters.${index}.possible`, noPossible());
                    form.setValue(`parameters.${index}.calculation`, noCalculation());
                    ranges.replace([]);
                  } else {
                    // A result in a unit is a number: it has no answer list and is no narrative.
                    form.setValue(`parameters.${index}.entry`, 'text');
                    form.setValue(`parameters.${index}.answers`, []);
                  }
                  // A new parameter takes its name and code from the base test it is.
                  if (form.getValues(`parameters.${index}.name`).trim() === '') {
                    form.setValue(`parameters.${index}.name`, picked.name);
                  }
                  if (form.getValues(`parameters.${index}.code`).trim() === '' && PARAMETER_CODE.test(picked.code)) {
                    form.setValue(`parameters.${index}.code`, picked.code);
                  }
                  setPicking(false);
                }}
              />
            ) : (
              <div className="flex flex-wrap items-center gap-3" aria-labelledby={`${id}-base-test`} role="group">
                {field.value === null ? (
                  <span className="text-sm text-muted-foreground">{t('tests.editor.noBaseTest')}</span>
                ) : (
                  <BaseTestDetails baseTest={field.value} />
                )}
                <Button
                  variant="secondary"
                  size="sm"
                  disabled={disabled}
                  aria-label={`${t(field.value === null ? 'tests.editor.chooseBaseTest' : 'tests.editor.changeBaseTest')}: ${t('tests.editor.parameter', { number })}`}
                  onClick={() => {
                    setPicking(true);
                  }}
                >
                  {t(field.value === null ? 'tests.editor.chooseBaseTest' : 'tests.editor.changeBaseTest')}
                </Button>
              </div>
            )}
            <FieldMessage text={message(fieldState.error, `${at}.baseTest`)} />
          </div>
        )}
      />

      {baseTest === null ? null : measured ? (
        <>
          <Field
            id={`${id}-decimals`}
            label={t('tests.editor.decimals')}
            hint={t('tests.editor.decimalsHint')}
            error={message(errors?.decimals, `${at}.decimals`)}
            className="max-w-xs"
            required
          >
            {(control) => (
              <Input {...control} {...register(`parameters.${index}.decimals`)} inputMode="numeric" maxLength={1} />
            )}
          </Field>
          {baseTest.displayUnits === undefined ? null : (
            <Field
              id={`${id}-display-unit`}
              label={t('tests.editor.displayUnit')}
              hint={t('tests.editor.displayUnitHint', { unit: formatUnit(baseTest.unit ?? '') })}
              error={message(errors?.displayUnit, `${at}.displayUnit`)}
              className="max-w-xs"
            >
              {(control) => (
                <Select {...control} {...register(`parameters.${index}.displayUnit`)}>
                  <option value="">{formatUnit(baseTest.unit ?? '')}</option>
                  {baseTest.displayUnits?.map((unit) => (
                    <option key={unit} value={unit}>
                      {unit}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
          )}
          <fieldset className="flex flex-col gap-3">
            <legend className="mb-1 text-sm font-medium">{t('tests.editor.ranges')}</legend>
            {ranges.fields.length === 0 ? (
              <p className="text-sm text-muted-foreground">{t('tests.editor.noRanges')}</p>
            ) : null}
            {ranges.fields.map((range, rangeIndex) => (
              <RangeFields
                key={range.id}
                form={form}
                parameter={index}
                index={rangeIndex}
                message={message}
                disabled={disabled}
                onRemove={() => {
                  ranges.remove(rangeIndex);
                }}
              />
            ))}
            <FieldMessage text={message(rangesError, `${at}.ranges`)} />
            {ranges.fields.length < limits.ranges ? (
              <Button
                variant="secondary"
                size="sm"
                className="w-fit"
                disabled={disabled}
                onClick={() => {
                  ranges.append(emptyRange());
                }}
              >
                {t('tests.editor.addRange')}
              </Button>
            ) : null}
          </fieldset>
          <CalculationFields form={form} index={index} message={message} />
          <PossibleFields form={form} index={index} unit={baseTest.unit ?? ''} message={message} />
          <DeltaFields form={form} index={index} unit={baseTest.unit ?? ''} message={message} />
          <ReflexFields form={form} index={index} unit={baseTest.unit} message={message} disabled={disabled} />
        </>
      ) : (
        <EntryFields form={form} index={index} message={message} disabled={disabled} />
      )}

      <Button variant="ghost" size="sm" className="w-fit" disabled={disabled} onClick={onRemove}>
        {t('tests.editor.removeParameter', { number })}
      </Button>
    </fieldset>
  );
}

interface CalculationFieldsProps<Output> {
  form: UseFormReturn<VersionValues, unknown, Output>;
  index: number;
  message: Message;
}

/** A parameter's formula on others of the version (ADR-071), when it is calculated. */
function CalculationFields<Output>({ form, index, message }: CalculationFieldsProps<Output>) {
  const { t } = useTranslation('catalog');
  const id = useId();
  const { register } = form;
  const on = useWatch({ control: form.control, name: `parameters.${index}.calculation.on` });
  const errors = form.formState.errors.parameters?.[index]?.calculation;
  const at = `parameters[${String(index)}].calculation`;
  return (
    <div className="flex flex-col gap-3">
      <div className="flex flex-col gap-1">
        <label className="flex w-fit cursor-pointer items-center gap-3 text-sm font-medium">
          <input
            type="checkbox"
            className="size-5 shrink-0 accent-primary"
            {...register(`parameters.${index}.calculation.on`)}
          />
          {t('tests.editor.calculated')}
        </label>
        <p className="text-xs text-muted-foreground">{t('tests.editor.calculatedHint')}</p>
      </div>
      {on ? (
        <fieldset className="flex flex-col gap-3 rounded-md border border-border p-3">
          <legend className="px-1 text-sm font-medium">{t('tests.editor.calculation')}</legend>
          <Field
            id={`${id}-formula`}
            label={t('tests.editor.formula')}
            hint={t('tests.editor.formulaHint')}
            error={message(errors?.formula, `${at}.formula`) ?? message(undefined, at)}
            required
          >
            {(control) => (
              <Input
                {...control}
                {...register(`parameters.${index}.calculation.formula`)}
                maxLength={limits.formula}
                autoComplete="off"
                spellCheck={false}
                className="font-mono"
              />
            )}
          </Field>
          <Field
            id={`${id}-source`}
            label={t('tests.editor.source')}
            hint={t('tests.editor.calculationSourceHint')}
            error={message(errors?.source, `${at}.source`)}
            required
          >
            {(control) => (
              <Input {...control} {...register(`parameters.${index}.calculation.source`)} maxLength={limits.source} />
            )}
          </Field>
        </fieldset>
      ) : null}
    </div>
  );
}

interface DeltaFieldsProps<Output> {
  form: UseFormReturn<VersionValues, unknown, Output>;
  index: number;
  unit: string;
  message: Message;
}

/** A parameter's delta rule (ADR-070): how much a value may change from the patient's last before it is looked at. */
function DeltaFields<Output>({ form, index, unit, message }: DeltaFieldsProps<Output>) {
  const { t } = useTranslation('catalog');
  const id = useId();
  const { register } = form;
  const on = useWatch({ control: form.control, name: `parameters.${index}.delta.on` });
  const errors = form.formState.errors.parameters?.[index]?.delta;
  const at = `parameters[${String(index)}].delta`;
  return (
    <div className="flex flex-col gap-3">
      <div className="flex flex-col gap-1">
        <label className="flex w-fit cursor-pointer items-center gap-3 text-sm font-medium">
          <input
            type="checkbox"
            className="size-5 shrink-0 accent-primary"
            {...register(`parameters.${index}.delta.on`)}
          />
          {t('tests.editor.delta')}
        </label>
        <p className="text-xs text-muted-foreground">{t('tests.editor.deltaHint')}</p>
      </div>
      {on ? (
        <fieldset className="flex flex-col gap-3 rounded-md border border-border p-3">
          <legend className="px-1 text-sm font-medium">{t('tests.editor.deltaRule')}</legend>
          <div className="grid gap-3 sm:grid-cols-3">
            <Field
              id={`${id}-change`}
              label={t('tests.editor.deltaChange', { unit })}
              error={message(errors?.maxChange, `${at}.maxChange`) ?? message(undefined, at)}
            >
              {(control) => (
                <Input
                  {...control}
                  {...register(`parameters.${index}.delta.maxChange`)}
                  inputMode="decimal"
                  maxLength={15}
                />
              )}
            </Field>
            <Field
              id={`${id}-percent`}
              label={t('tests.editor.deltaPercent')}
              error={message(errors?.maxPercent, `${at}.maxPercent`)}
            >
              {(control) => (
                <Input
                  {...control}
                  {...register(`parameters.${index}.delta.maxPercent`)}
                  inputMode="numeric"
                  maxLength={4}
                />
              )}
            </Field>
            <Field
              id={`${id}-days`}
              label={t('tests.editor.deltaDays')}
              error={message(errors?.withinDays, `${at}.withinDays`)}
              required
            >
              {(control) => (
                <Input
                  {...control}
                  {...register(`parameters.${index}.delta.withinDays`)}
                  inputMode="numeric"
                  maxLength={3}
                />
              )}
            </Field>
          </div>
          <Field
            id={`${id}-source`}
            label={t('tests.editor.source')}
            hint={t('tests.editor.deltaSourceHint')}
            error={message(errors?.source, `${at}.source`)}
            required
          >
            {(control) => (
              <Input {...control} {...register(`parameters.${index}.delta.source`)} maxLength={limits.source} />
            )}
          </Field>
        </fieldset>
      ) : null}
    </div>
  );
}

/**
 * What a parameter's value can't be beyond in anyone (ADR-160), so a slipped decimal point is caught as
 * it is typed. A calculated parameter has none: its value follows from others that do.
 */
function PossibleFields<Output>({ form, index, unit, message }: DeltaFieldsProps<Output>) {
  const { t } = useTranslation('catalog');
  const id = useId();
  const { register } = form;
  const on = useWatch({ control: form.control, name: `parameters.${index}.possible.on` });
  const calculated = useWatch({ control: form.control, name: `parameters.${index}.calculation.on` });
  const errors = form.formState.errors.parameters?.[index]?.possible;
  const at = `parameters[${String(index)}].possible`;
  if (calculated) return null;
  return (
    <div className="flex flex-col gap-3">
      <div className="flex flex-col gap-1">
        <label className="flex w-fit cursor-pointer items-center gap-3 text-sm font-medium">
          <input
            type="checkbox"
            className="size-5 shrink-0 accent-primary"
            {...register(`parameters.${index}.possible.on`)}
          />
          {t('tests.editor.possible')}
        </label>
        <p className="text-xs text-muted-foreground">{t('tests.editor.possibleHint')}</p>
      </div>
      {on ? (
        <fieldset className="flex flex-col gap-3 rounded-md border border-border p-3">
          <legend className="px-1 text-sm font-medium">{t('tests.editor.possibleRule')}</legend>
          <div className="grid gap-3 sm:grid-cols-3">
            <Field
              id={`${id}-low`}
              label={t('tests.editor.possibleLow', { unit })}
              error={message(errors?.low, `${at}.low`) ?? message(undefined, at)}
            >
              {(control) => (
                <Input
                  {...control}
                  {...register(`parameters.${index}.possible.low`)}
                  inputMode="decimal"
                  maxLength={15}
                />
              )}
            </Field>
            <Field
              id={`${id}-high`}
              label={t('tests.editor.possibleHigh', { unit })}
              error={message(errors?.high, `${at}.high`)}
            >
              {(control) => (
                <Input
                  {...control}
                  {...register(`parameters.${index}.possible.high`)}
                  inputMode="decimal"
                  maxLength={15}
                />
              )}
            </Field>
          </div>
          <Field
            id={`${id}-source`}
            label={t('tests.editor.source')}
            hint={t('tests.editor.possibleSourceHint')}
            error={message(errors?.source, `${at}.source`)}
            required
          >
            {(control) => (
              <Input {...control} {...register(`parameters.${index}.possible.source`)} maxLength={limits.source} />
            )}
          </Field>
        </fieldset>
      ) : null}
    </div>
  );
}

interface EntryFieldsProps<Output> {
  form: UseFormReturn<VersionValues, unknown, Output>;
  index: number;
  message: Message;
  disabled: boolean;
}

/**
 * How the bench enters a parameter without a unit (ADR-067): as free text, from an answer list the
 * pathologist approves with the version, each answer marked abnormal or not, or as a narrative.
 */
function EntryFields<Output>({ form, index, message, disabled }: EntryFieldsProps<Output>) {
  const { t } = useTranslation('catalog');
  const id = useId();
  const { register } = form;
  const errors = form.formState.errors.parameters?.[index];
  const at = `parameters[${String(index)}]`;
  const number = index + 1;
  const answers = useFieldArray({ control: form.control, name: `parameters.${index}.answers` });
  const answersError = errors?.answers?.root ?? (errors?.answers as FieldError | undefined);
  const entry = useWatch({ control: form.control, name: `parameters.${index}.entry` });

  return (
    <div className="flex flex-col gap-3">
      <p className="text-sm text-muted-foreground">{t('tests.editor.noUnit')}</p>
      <Controller
        control={form.control}
        name={`parameters.${index}.entry`}
        render={({ field }) => (
          <ChoiceGroup<Entry>
            name={`${id}-entry`}
            legend={t('tests.editor.entry')}
            choices={ENTRIES.map((value) => ({ value, label: t(`tests.editor.entries.${value}`) }))}
            value={field.value}
            disabled={disabled}
            onChange={(entry) => {
              field.onChange(entry);
              // An answer list starts with two answers to fill in, the fewest it takes.
              if (entry === 'answers' && answers.fields.length === 0) answers.replace([emptyAnswer(), emptyAnswer()]);
            }}
          />
        )}
      />
      {entry === 'answers' ? (
        <fieldset className="flex flex-col gap-3">
          <legend className="mb-1 text-sm font-medium">{t('tests.editor.answers')}</legend>
          <p className="text-sm text-muted-foreground">{t('tests.editor.answersHint')}</p>
          {answers.fields.map((answer, answerIndex) => (
            <div key={answer.id} className="flex flex-wrap items-end gap-3">
              <Field
                id={`${id}-answer-${String(answerIndex)}`}
                label={t('tests.editor.answer', { number: answerIndex + 1 })}
                error={message(errors?.answers?.[answerIndex]?.label, `${at}.answers[${String(answerIndex)}].label`)}
                className="w-64"
                required
              >
                {(control) => (
                  <Input
                    {...control}
                    {...register(`parameters.${index}.answers.${answerIndex}.label`)}
                    maxLength={limits.answer}
                    autoComplete="off"
                  />
                )}
              </Field>
              <label className="flex items-center gap-2 pb-2 text-sm">
                <input
                  type="checkbox"
                  className="size-5 shrink-0 accent-primary"
                  disabled={disabled}
                  aria-label={t('tests.editor.abnormalLabel', { number: answerIndex + 1 })}
                  {...register(`parameters.${index}.answers.${answerIndex}.abnormal`)}
                />
                {t('tests.editor.abnormal')}
              </label>
              <Button
                variant="ghost"
                size="sm"
                disabled={disabled}
                aria-label={t('tests.editor.removeAnswerLabel', { number: answerIndex + 1, parameter: number })}
                onClick={() => {
                  answers.remove(answerIndex);
                }}
              >
                {t('tests.editor.removeAnswer')}
              </Button>
            </div>
          ))}
          <FieldMessage text={message(answersError, `${at}.answers`)} />
          {answers.fields.length < limits.maxAnswers ? (
            <Button
              variant="secondary"
              size="sm"
              className="w-fit"
              disabled={disabled}
              onClick={() => {
                answers.append(emptyAnswer());
              }}
            >
              {t('tests.editor.addAnswer')}
            </Button>
          ) : null}
        </fieldset>
      ) : null}
      {entry === 'answers' ? (
        <ReflexFields form={form} index={index} unit={undefined} message={message} disabled={disabled} />
      ) : null}
    </div>
  );
}

interface RangeFieldsProps<Output> {
  form: UseFormReturn<VersionValues, unknown, Output>;
  parameter: number;
  index: number;
  message: Message;
  disabled: boolean;
  onRemove: () => void;
}

function RangeFields<Output>({ form, parameter, index, message, disabled, onRemove }: RangeFieldsProps<Output>) {
  const { t } = useTranslation('catalog');
  const id = useId();
  const { register } = form;
  const errors = form.formState.errors.parameters?.[parameter]?.ranges?.[index];
  const at = `parameters[${String(parameter)}].ranges[${String(index)}]`;
  const name = `parameters.${parameter}.ranges.${index}` as const;
  const number = index + 1;
  const unitOptions = AGE_UNITS.map((unit) => (
    <option key={unit} value={unit}>
      {t(`tests.editor.ageUnits.${unit}`)}
    </option>
  ));

  return (
    <fieldset className="flex flex-col gap-3 rounded-md bg-muted/40 p-3">
      <legend className="sr-only">{t('tests.editor.range', { number })}</legend>
      <div className="grid gap-3 sm:grid-cols-[8rem_1fr_1fr_6rem_6rem]">
        <Field id={`${id}-sex`} label={t('tests.editor.sex')} error={message(errors?.sex, `${at}.sex`)}>
          {(control) => (
            <Select {...control} {...register(`${name}.sex`)}>
              {Object.values(RangeSex).map((sex) => (
                <option key={sex} value={sex}>
                  {t(`tests.sexes.${sex}`)}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <div className="grid grid-cols-[1fr_7rem] gap-2">
          <Field
            id={`${id}-from`}
            label={t('tests.editor.ageFrom')}
            error={message(errors?.fromValue, `${at}.ageFromDays`)}
          >
            {(control) => <Input {...control} {...register(`${name}.fromValue`)} inputMode="numeric" maxLength={5} />}
          </Field>
          <Field id={`${id}-from-unit`} label={<UnitLabel of={t('tests.editor.ageFrom')} />}>
            {(control) => (
              <Select {...control} {...register(`${name}.fromUnit`)}>
                {unitOptions}
              </Select>
            )}
          </Field>
        </div>
        <div className="grid grid-cols-[1fr_7rem] gap-2">
          <Field id={`${id}-to`} label={t('tests.editor.ageTo')} error={message(errors?.toValue, `${at}.ageToDays`)}>
            {(control) => <Input {...control} {...register(`${name}.toValue`)} inputMode="numeric" maxLength={5} />}
          </Field>
          <Field id={`${id}-to-unit`} label={<UnitLabel of={t('tests.editor.ageTo')} />}>
            {(control) => (
              <Select {...control} {...register(`${name}.toUnit`)}>
                {unitOptions}
              </Select>
            )}
          </Field>
        </div>
        <Field id={`${id}-low`} label={t('tests.editor.low')} error={message(errors?.low, `${at}.low`)}>
          {(control) => <Input {...control} {...register(`${name}.low`)} inputMode="decimal" maxLength={15} />}
        </Field>
        <Field id={`${id}-high`} label={t('tests.editor.high')} error={message(errors?.high, `${at}.high`)}>
          {(control) => <Input {...control} {...register(`${name}.high`)} inputMode="decimal" maxLength={15} />}
        </Field>
        <Field
          id={`${id}-critical-low`}
          label={t('tests.editor.criticalLow')}
          error={message(errors?.criticalLow, `${at}.criticalLow`)}
        >
          {(control) => <Input {...control} {...register(`${name}.criticalLow`)} inputMode="decimal" maxLength={15} />}
        </Field>
        <Field
          id={`${id}-critical-high`}
          label={t('tests.editor.criticalHigh')}
          error={message(errors?.criticalHigh, `${at}.criticalHigh`)}
        >
          {(control) => <Input {...control} {...register(`${name}.criticalHigh`)} inputMode="decimal" maxLength={15} />}
        </Field>
      </div>
      <p className="text-sm text-muted-foreground">{t('tests.editor.criticalHint')}</p>
      <Field
        id={`${id}-trimester`}
        label={t('tests.editor.trimester')}
        hint={t('tests.editor.trimesterHint')}
        error={message(errors?.trimester, `${at}.trimester`)}
        className="max-w-md"
      >
        {(control) => (
          <Select {...control} {...register(`${name}.trimester`)}>
            <option value="">{t('tests.editor.noTrimester')}</option>
            {Object.values(Trimester).map((trimester) => (
              <option key={trimester} value={trimester}>
                {t(`tests.trimesters.${trimester}`)}
              </option>
            ))}
          </Select>
        )}
      </Field>
      <Field
        id={`${id}-source`}
        label={t('tests.editor.source')}
        hint={t('tests.editor.sourceHint')}
        error={message(errors?.source, `${at}.source`)}
        required
      >
        {(control) => (
          <Input {...control} {...register(`${name}.source`)} maxLength={limits.source} autoComplete="off" />
        )}
      </Field>
      <FieldMessage text={message(undefined, at)} />
      <Button variant="ghost" size="sm" className="w-fit" disabled={disabled} onClick={onRemove}>
        {t('tests.editor.removeRange', { number })}
      </Button>
    </fieldset>
  );
}

/** "Unit", named for screen readers by the age it belongs to, since a range has two. */
function UnitLabel({ of }: { of: string }) {
  const { t } = useTranslation('catalog');
  return (
    <>
      {t('tests.editor.ageUnit')}
      <span className="sr-only"> ({of})</span>
    </>
  );
}
