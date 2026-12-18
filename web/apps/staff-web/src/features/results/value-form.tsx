import { ApiProblem } from '@labos/api-client';
import { type ParameterResult, type TestResultDetails, useEnterValue } from '@labos/api-client/results';
import { Button, Field, Input, Select, Textarea } from '@labos/ui';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** The longest value, narrative and reason the server takes (server: ResultRules, ADR-067). */
const VALUE_LENGTH = 60;
const NARRATIVE_LENGTH = 2000;
const REASON_LENGTH = 500;

interface ValueFormProps {
  test: TestResultDetails;
  parameter: ParameterResult;
  onEntered: (test: TestResultDetails) => void;
  onCancel: () => void;
}

interface Problems {
  value?: 'valueRequired' | 'answer';
  reason?: 'reasonRequired';
}

/**
 * Enters a value for [parameter], at the test's version seen. A value that replaces one needs a
 * reason, kept with it (plan §3.4); the server rounds and flags it against the range. A parameter
 * with an answer list is entered by choosing an answer, and a narrative over several lines (ADR-067).
 */
export function ValueForm({ test, parameter, onEntered, onCancel }: ValueFormProps) {
  const { t } = useTranslation(['results', 'common']);
  const id = useId();
  const valueInput = useRef<HTMLInputElement>(null);
  const answerSelect = useRef<HTMLSelectElement>(null);
  const narrativeBox = useRef<HTMLTextAreaElement>(null);
  const answers = parameter.answers ?? [];
  const narrative = parameter.narrative === true;
  const focusValue = () => {
    (answers.length > 0 ? answerSelect : narrative ? narrativeBox : valueInput).current?.focus();
  };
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
        const valueProblem = error.errorFor('value') === 'Answer' ? ('answer' as const) : ('valueRequired' as const);
        setProblems({
          ...(fields.has('value') ? { value: valueProblem } : {}),
          ...(fields.has('reason') ? { reason: 'reasonRequired' as const } : {}),
        });
      },
    },
  });
  const placed = enter.error instanceof ApiProblem && enter.error.errors.length > 0;

  // The value is ready to type as the form opens.
  useEffect(() => {
    (answers.length > 0 ? answerSelect : narrative ? narrativeBox : valueInput).current?.focus();
  }, [answers.length, narrative]);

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
          if (found.value !== undefined) focusValue();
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
        label={
          answers.length > 0
            ? t('entry.answer')
            : parameter.unit === undefined
              ? t('entry.value')
              : t('entry.valueIn', { unit: parameter.unit })
        }
        hint={answers.length > 0 ? undefined : narrative ? t('entry.narrativeHint') : t('entry.valueHint')}
        error={problems.value === undefined ? undefined : t(`entry.problems.${problems.value}`)}
        required
      >
        {(control) =>
          answers.length > 0 ? (
            <Select
              {...control}
              ref={answerSelect}
              value={value}
              className="max-w-64"
              onChange={(event) => {
                setValue(event.target.value);
              }}
            >
              <option value="">{t('entry.chooseAnswer')}</option>
              {answers.map((answer) => (
                <option key={answer.label} value={answer.label}>
                  {answer.label}
                </option>
              ))}
            </Select>
          ) : narrative ? (
            <Textarea
              {...control}
              ref={narrativeBox}
              value={value}
              rows={6}
              maxLength={NARRATIVE_LENGTH}
              onChange={(event) => {
                setValue(event.target.value);
              }}
            />
          ) : (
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
          )
        }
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
