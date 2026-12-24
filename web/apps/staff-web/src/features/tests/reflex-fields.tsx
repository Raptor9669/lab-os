import { useListTests } from '@labos/api-client/catalog';
import { Button, Field, Input, Select } from '@labos/ui';
import { useId } from 'react';
import { Controller, type FieldError, useFieldArray, type UseFormReturn, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { FieldMessage } from './field-message';
import type { Message } from './version-editor';
import { emptyReflex, limits, REFLEX_WHEN, type ReflexTestValue, type VersionValues } from './version-form';

interface ReflexFieldsProps<Output> {
  form: UseFormReturn<VersionValues, unknown, Output>;
  /** The parameter whose value the rules read. */
  index: number;
  /** Its unit; absent for an answer list, whose answers are only ever abnormal. */
  unit: string | undefined;
  message: Message;
  disabled: boolean;
}

/** The tests a parameter's value may call for (ADR-112): a signatory approves each one before it is added. */
export function ReflexFields<Output>({ form, index, unit, message, disabled }: ReflexFieldsProps<Output>) {
  const { t } = useTranslation('catalog');
  const reflexes = useFieldArray({ control: form.control, name: `parameters.${index}.reflexes` });
  const errors = form.formState.errors.parameters?.[index]?.reflexes;
  return (
    <fieldset className="flex flex-col gap-3">
      <legend className="mb-1 text-sm font-medium">{t('tests.editor.reflexes')}</legend>
      <p className="text-sm text-muted-foreground">{t('tests.editor.reflexesHint')}</p>
      {reflexes.fields.map((reflex, position) => (
        <ReflexRuleFields
          key={reflex.id}
          form={form}
          index={index}
          position={position}
          unit={unit}
          message={message}
          disabled={disabled}
          onRemove={() => {
            reflexes.remove(position);
          }}
        />
      ))}
      <FieldMessage
        text={message(errors?.root ?? (errors as FieldError | undefined), `parameters[${String(index)}].reflexes`)}
      />
      {reflexes.fields.length < limits.reflexes ? (
        <Button
          variant="secondary"
          size="sm"
          className="w-fit"
          disabled={disabled}
          onClick={() => {
            reflexes.append(emptyReflex());
          }}
        >
          {t('tests.editor.addReflex')}
        </Button>
      ) : null}
    </fieldset>
  );
}

interface ReflexRuleFieldsProps<Output> extends ReflexFieldsProps<Output> {
  position: number;
  onRemove: () => void;
}

function ReflexRuleFields<Output>(props: ReflexRuleFieldsProps<Output>) {
  const { form, index, position, unit, message, disabled, onRemove } = props;
  const { t } = useTranslation('catalog');
  const id = useId();
  const name = `parameters.${index}.reflexes.${position}` as const;
  const at = `parameters[${String(index)}].reflexes[${String(position)}]`;
  const errors = form.formState.errors.parameters?.[index]?.reflexes?.[position];
  const when = useWatch({ control: form.control, name: `${name}.when` });
  const number = position + 1;
  return (
    <fieldset className="flex flex-col gap-3 rounded-md bg-muted/40 p-3">
      <legend className="sr-only">{t('tests.editor.reflex', { number })}</legend>
      <div className="grid gap-3 sm:grid-cols-2">
        <Controller
          control={form.control}
          name={`${name}.test`}
          render={({ field, fieldState }) => (
            <TestSelect
              id={`${id}-test`}
              own={form.getValues('code')}
              value={field.value}
              error={message(fieldState.error, `${at}.testId`)}
              onChange={field.onChange}
            />
          )}
        />
        {unit === undefined ? (
          <p className="self-center text-sm">{t('tests.editor.reflexAnswer')}</p>
        ) : (
          <Field id={`${id}-when`} label={t('tests.editor.reflexWhen')}>
            {(control) => (
              <Select {...control} {...form.register(`${name}.when`)}>
                {REFLEX_WHEN.map((each) => (
                  <option key={each} value={each}>
                    {t(`tests.editor.reflexWhens.${each}`)}
                  </option>
                ))}
              </Select>
            )}
          </Field>
        )}
      </div>
      {unit !== undefined && when === 'limits' ? (
        <div className="grid gap-3 sm:grid-cols-2">
          <Field
            id={`${id}-below`}
            label={t('tests.editor.reflexBelow', { unit })}
            error={message(errors?.below, `${at}.below`)}
          >
            {(control) => <Input {...control} {...form.register(`${name}.below`)} inputMode="decimal" maxLength={15} />}
          </Field>
          <Field
            id={`${id}-above`}
            label={t('tests.editor.reflexAbove', { unit })}
            error={message(errors?.above, `${at}.above`)}
          >
            {(control) => <Input {...control} {...form.register(`${name}.above`)} inputMode="decimal" maxLength={15} />}
          </Field>
        </div>
      ) : null}
      <Field
        id={`${id}-source`}
        label={t('tests.editor.source')}
        hint={t('tests.editor.reflexSourceHint')}
        error={message(errors?.source, `${at}.source`)}
        required
      >
        {(control) => (
          <Input {...control} {...form.register(`${name}.source`)} maxLength={limits.source} autoComplete="off" />
        )}
      </Field>
      <FieldMessage text={message(undefined, at)} />
      <Button variant="ghost" size="sm" className="w-fit" disabled={disabled} onClick={onRemove}>
        {t('tests.editor.removeReflex', { number })}
      </Button>
    </fieldset>
  );
}

interface TestSelectProps {
  id: string;
  /** The code of the test being written, which can't add itself. */
  own: string;
  value: ReflexTestValue | null;
  error: string | undefined;
  onChange: (test: ReflexTestValue | null) => void;
}

/** One of the lab's other tests. The rule's own shows while the list loads, or if it is no longer in it. */
function TestSelect({ id, own, value, error, onChange }: TestSelectProps) {
  const { t } = useTranslation('catalog');
  const list = useListTests();
  const listed: ReflexTestValue[] = (list.data?.items ?? []).filter(({ code }) => code !== own.trim().toUpperCase());
  const tests = value === null || listed.some((test) => test.id === value.id) ? listed : [value, ...listed];
  return (
    <Field
      id={id}
      label={t('tests.editor.reflexTest')}
      error={error ?? (list.isError ? t('tests.editor.reflexTestsFailed') : undefined)}
      required
    >
      {(control) => (
        <Select
          {...control}
          value={value?.id ?? ''}
          onChange={(event) => {
            const chosen = tests.find((test) => test.id === event.target.value);
            onChange(chosen === undefined ? null : { id: chosen.id, code: chosen.code, name: chosen.name });
          }}
        >
          <option value="">{t('tests.editor.chooseReflexTest')}</option>
          {tests.map((test) => (
            <option key={test.id} value={test.id}>
              {t('tests.editor.reflexTestOption', { code: test.code, name: test.name })}
            </option>
          ))}
        </Select>
      )}
    </Field>
  );
}
