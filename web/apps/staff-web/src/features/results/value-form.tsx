import { ApiProblem } from '@labos/api-client';
import { type ParameterResult, type TestResultDetails, useEnterValue } from '@labos/api-client/results';
import { Button, Field, Input, Textarea } from '@labos/ui';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** The longest value and reason the server takes (server: ResultRules). */
const VALUE_LENGTH = 60;
const REASON_LENGTH = 500;

interface ValueFormProps {
  test: TestResultDetails;
  parameter: ParameterResult;
  onEntered: (test: TestResultDetails) => void;
  onCancel: () => void;
}

interface Problems {
  value?: 'valueRequired';
  reason?: 'reasonRequired';
}

/**
 * Enters a value for [parameter], at the test's version seen. A value that replaces one needs a
 * reason, kept with it (plan §3.4); the server rounds and flags it against the range.
 */
export function ValueForm({ test, parameter, onEntered, onCancel }: ValueFormProps) {
  const { t } = useTranslation(['results', 'common']);
  const id = useId();
  const valueInput = useRef<HTMLInputElement>(null);
  const replaces = parameter.value !== undefined;
  const [value, setValue] = useState('');
  const [reason, setReason] = useState('');
  const [problems, setProblems] = useState<Problems>({});
  const enter = useEnterValue({
    mutation: {
      onSuccess: onEntered,
      onError: (error) => {
        if (!(error instanceof ApiProblem)) return;
        const fields = new Set(error.errors.map((each) => each.field));
        setProblems({
          ...(fields.has('value') ? { value: 'valueRequired' as const } : {}),
          ...(fields.has('reason') ? { reason: 'reasonRequired' as const } : {}),
        });
      },
    },
  });
  const placed = enter.error instanceof ApiProblem && enter.error.errors.length > 0;

  useEffect(() => {
    valueInput.current?.focus();
  }, []);

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const typed = { value: value.trim(), reason: reason.trim() };
        const found: Problems = {
          ...(typed.value === '' ? { value: 'valueRequired' as const } : {}),
          ...(replaces && typed.reason === '' ? { reason: 'reasonRequired' as const } : {}),
        };
        setProblems(found);
        if (Object.keys(found).length > 0) {
          if (found.value !== undefined) valueInput.current?.focus();
          return;
        }
        enter.mutate({
          testResultId: test.id,
          parameterCode: parameter.code,
          data: { value: typed.value, ...(replaces ? { reason: typed.reason } : {}) },
          headers: { 'If-Match': `"${String(test.version)}"` },
        });
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {t(replaces ? 'entry.changeTitle' : 'entry.enterTitle', { parameter: parameter.name })}
      </h2>
      {replaces && parameter.value !== undefined ? (
        <p className="text-sm text-muted-foreground">
          {t('entry.current', { value: parameter.value.reportedValue, unit: parameter.unit ?? '' })}
        </p>
      ) : null}
      <Field
        id={`${id}-value`}
        label={parameter.unit === undefined ? t('entry.value') : t('entry.valueIn', { unit: parameter.unit })}
        hint={t('entry.valueHint')}
        error={problems.value === undefined ? undefined : t(`entry.problems.${problems.value}`)}
        required
      >
        {(control) => (
          <Input
            {...control}
            ref={valueInput}
            value={value}
            autoComplete="off"
            maxLength={VALUE_LENGTH}
            className="max-w-64 tabular-nums"
            onChange={(event) => {
              setValue(event.target.value);
            }}
          />
        )}
      </Field>
      {replaces ? (
        <Field
          id={`${id}-reason`}
          label={t('entry.reason')}
          hint={t('entry.reasonHint')}
          error={problems.reason === undefined ? undefined : t(`entry.problems.${problems.reason}`)}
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
      ) : null}
      {enter.error === null || placed ? null : <ProblemAlert problem={enter.error} />}
      <div className="flex gap-3">
        <Button type="submit" disabled={enter.isPending}>
          {enter.isPending ? t('entry.saving') : t('entry.save')}
        </Button>
        <Button variant="secondary" disabled={enter.isPending} onClick={onCancel}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}
