import { formatUnit } from '@labos/i18n';
import { ApiProblem } from '@labos/api-client';
import {
  type EnteredValue,
  NotMeasurable,
  type ParameterResult,
  type TestResultDetails,
  useEnterValue,
} from '@labos/api-client/results';
import { Button, ChoiceGroup, Field, Input, Select, Textarea } from '@labos/ui';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** The longest value, narrative and reason the server takes (server: ResultRules, ADR-067). */
const VALUE_LENGTH = 60;
const NARRATIVE_LENGTH = 2000;
const REASON_LENGTH = 500;

/** The dilutions the server takes, from 1 in 2 to 1 in 10,000 (server: ResultRules, ADR-069). */
const MIN_DILUTION = 2;
const MAX_DILUTION = 10_000;

/** How a value came about: as measured, a rerun of the same sample, a reading on a diluted one
 * (ADR-069), or not at all, since it can't be measured (ADR-144).
 */
type Kind = 'entry' | 'rerun' | 'dilution' | 'not-measurable';

const WHYS = Object.values(NotMeasurable);

interface ValueFormProps {
  test: TestResultDetails;
  parameter: ParameterResult;
  onEntered: (test: TestResultDetails) => void;
  onCancel: () => void;
}

/** A measurement as the server takes it by hand (ADR-099): a number, or one behind a limit sign such as <0.1. */
const MEASUREMENT = /^([<>]=?\s?)?[+-]?(\d+(\.\d*)?|\.\d+)$/;

interface Problems {
  value?: 'valueRequired' | 'answer' | 'readingNumber' | 'measurement' | 'impossible';
  reason?: 'reasonRequired';
  dilutionFactor?: 'factorRange';
  notMeasurable?: 'whyRequired';
}

/** The server's codes for a value (ResultRules), each as the form's own key; any other asks for a value. */
const VALUE_PROBLEMS: Partial<Record<string, Problems['value']>> = {
  Answer: 'answer',
  NotNumeric: 'measurement',
  Impossible: 'impossible',
};

/** The server's reason for a field, as the form's own key. */
function problemsOf(error: ApiProblem): Problems {
  const fields = new Set(error.errors.map((each) => each.field));
  const value = VALUE_PROBLEMS[error.errorFor('value') ?? ''] ?? 'valueRequired';
  return {
    ...(fields.has('value') ? { value } : {}),
    ...(fields.has('reason') ? { reason: 'reasonRequired' } : {}),
    ...(fields.has('dilutionFactor') ? { dilutionFactor: 'factorRange' } : {}),
    ...(fields.has('notMeasurable') ? { notMeasurable: 'whyRequired' } : {}),
  };
}

/** Why a value is refused as impossible (ADR-160), with what [parameter]'s can be: from one limit to another, or one of them. */
function useImpossibleText(): (parameter: ParameterResult) => string {
  const { t } = useTranslation('results');
  return ({ possible, unit: code }) => {
    const unit = formatUnit(code ?? '');
    const { low, high } = possible ?? {};
    if (low !== undefined && high !== undefined) return t('entry.problems.impossibleBoth', { low, high, unit });
    if (low !== undefined) return t('entry.problems.impossibleFrom', { low, unit });
    if (high !== undefined) return t('entry.problems.impossibleTo', { high, unit });
    return t('entry.problems.impossible');
  };
}

/**
 * Enters a value for [parameter], at the test's version seen. A value that replaces one needs a
 * reason, kept with it (plan §3.4); the server rounds and flags it against the range. A parameter
 * with an answer list is entered by choosing an answer, and a narrative over several lines (ADR-067).
 * A value may be a rerun of the same sample, or, for a measurement, a reading on a diluted sample
 * with its factor, which the server multiplies (ADR-069). One that can't be measured on the sample is
 * given why instead, which the report prints (ADR-144).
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
  // A measurement: a value in a unit, which may be read on a diluted sample.
  const measured = parameter.unit !== undefined && answers.length === 0 && !narrative;
  const kinds: Kind[] = [
    ...(replaces ? (['entry', 'rerun'] as const) : (['entry'] as const)),
    ...(measured ? (['dilution'] as const) : []),
    ...(measured || answers.length > 0 ? (['not-measurable'] as const) : []),
  ];
  const impossibleText = useImpossibleText();
  const [kind, setKind] = useState<Kind>('entry');
  const [value, setValue] = useState('');
  const [factor, setFactor] = useState('');
  const [why, setWhy] = useState<NotMeasurable>();
  const [reason, setReason] = useState('');
  const [problems, setProblems] = useState<Problems>({});
  const enter = useEnterValue({
    mutation: {
      onSuccess: onEntered,
      onError: (error) => {
        if (error instanceof ApiProblem) setProblems(problemsOf(error));
      },
    },
  });
  const diluted = kind === 'dilution';
  const unmeasurable = kind === 'not-measurable';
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
        const typed = { value: value.trim(), reason: reason.trim(), factor: Number(factor.trim()) };
        const found: Problems = {
          ...(unmeasurable
            ? why === undefined
              ? { notMeasurable: 'whyRequired' as const }
              : {}
            : typed.value === ''
              ? { value: 'valueRequired' as const }
              : diluted && !/^-?\d+(\.\d+)?$/.test(typed.value)
                ? { value: 'readingNumber' as const }
                : measured && !MEASUREMENT.test(typed.value)
                  ? { value: 'measurement' as const }
                  : {}),
          ...(replaces && typed.reason === '' ? { reason: 'reasonRequired' as const } : {}),
          ...(diluted &&
          !(Number.isInteger(typed.factor) && typed.factor >= MIN_DILUTION && typed.factor <= MAX_DILUTION)
            ? { dilutionFactor: 'factorRange' as const }
            : {}),
        };
        setProblems(found);
        if (Object.keys(found).length > 0) {
          if (found.value !== undefined) focusValue();
          return;
        }
        const data: EnteredValue = {
          ...(unmeasurable && why !== undefined ? { notMeasurable: why } : { value: typed.value }),
          ...(replaces ? { reason: typed.reason } : {}),
          ...(kind === 'rerun' || kind === 'dilution' ? { repeat: kind } : {}),
          ...(diluted ? { dilutionFactor: typed.factor } : {}),
        };
        enter.mutate({
          testResultId: test.id,
          parameterCode: parameter.code,
          data,
          headers: { 'If-Match': `"${String(test.version)}"` },
        });
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {t(replaces ? 'entry.changeTitle' : 'entry.enterTitle', { parameter: parameter.name })}
      </h2>
      {replaces && parameter.value !== undefined ? (
        <p className="text-sm text-muted-foreground">
          {t('entry.current', { value: parameter.value.reportedValue, unit: formatUnit(parameter.unit ?? '') })}
        </p>
      ) : null}
      {kinds.length > 1 ? (
        <ChoiceGroup<Kind>
          name={`${id}-kind`}
          legend={t('entry.kind')}
          choices={kinds.map((each) => ({ value: each, label: t(`entry.kinds.${each}`) }))}
          value={kind}
          onChange={setKind}
        />
      ) : null}
      {diluted ? (
        <Field
          id={`${id}-factor`}
          label={t('entry.factor')}
          hint={t('entry.factorHint')}
          error={problems.dilutionFactor === undefined ? undefined : t(`entry.problems.${problems.dilutionFactor}`)}
          required
        >
          {(control) => (
            <Input
              {...control}
              value={factor}
              inputMode="numeric"
              autoComplete="off"
              className="max-w-32 tabular-nums"
              onChange={(event) => {
                setFactor(event.target.value);
              }}
            />
          )}
        </Field>
      ) : null}
      {unmeasurable ? (
        <Field
          id={`${id}-why`}
          label={t('entry.notMeasurable')}
          hint={t('entry.notMeasurableHint')}
          error={problems.notMeasurable === undefined ? undefined : t(`entry.problems.${problems.notMeasurable}`)}
          required
        >
          {(control) => (
            <Select
              {...control}
              value={why ?? ''}
              className="max-w-64"
              onChange={(event) => {
                setWhy(WHYS.find((each) => each === event.target.value));
              }}
            >
              <option value="">{t('entry.chooseWhy')}</option>
              {WHYS.map((each) => (
                <option key={each} value={each}>
                  {t(`entry.whys.${each}`)}
                </option>
              ))}
            </Select>
          )}
        </Field>
      ) : (
        <Field
          id={`${id}-value`}
          label={
            answers.length > 0
              ? t('entry.answer')
              : parameter.unit === undefined
                ? t('entry.value')
                : diluted
                  ? t('entry.readingIn', { unit: formatUnit(parameter.unit) })
                  : t('entry.valueIn', { unit: formatUnit(parameter.unit) })
          }
          hint={
            answers.length > 0
              ? undefined
              : narrative
                ? t('entry.narrativeHint')
                : diluted
                  ? t('entry.readingHint')
                  : t('entry.valueHint')
          }
          error={
            problems.value === undefined
              ? undefined
              : problems.value === 'impossible'
                ? impossibleText(parameter)
                : t(`entry.problems.${problems.value}`)
          }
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
      )}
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
