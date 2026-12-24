import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import { type TestSummary, useGetTest } from '@labos/api-client/catalog';
import { type Analyzer, type TestMapping, useDraftTestMapping } from '@labos/api-client/instruments';
import { formatUnit } from '@labos/i18n';
import { Button, Field, Input, Select } from '@labos/ui';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** An analyzer's test code as the server takes it: printable, without ASTM's delimiters (server: ManageMappings.CODE). */
const CODE = /^[^|\\^&\p{Cc}]{1,40}$/u;

type Problems = Partial<Record<'code' | 'testId' | 'parameterCode' | 'unitWhenNone' | 'unitSpellings', true>>;

/** The spellings of a unit the server takes, and the longest (server: TestMapping). */
const MAX_SPELLINGS = 5;
const MAX_SPELLING = 40;

/** The spellings typed, separated by commas. */
function spellingsOf(typed: string): string[] {
  return typed
    .split(',')
    .map((each) => each.trim())
    .filter((each) => each !== '');
}

interface MappingFormProps {
  analyzer: Analyzer;
  /** The lab's tests; only those with an active version can be mapped. */
  tests: TestSummary[];
  onDrafted: (mapping: TestMapping) => void;
  onCancel: () => void;
}

/** Drafts a mapping of one of the analyzer's codes to a parameter of a test, for the signatory to approve. */
export function MappingForm({ analyzer, tests, onDrafted, onCancel }: MappingFormProps) {
  const { t } = useTranslation(['instruments', 'common']);
  const id = useId();
  const codeInput = useRef<HTMLInputElement>(null);
  const [idempotencyKey] = useState(newIdempotencyKey);
  const [code, setCode] = useState('');
  const [testId, setTestId] = useState('');
  const [parameterCode, setParameterCode] = useState('');
  const [vouched, setVouched] = useState(false);
  const [spellings, setSpellings] = useState('');
  const [problems, setProblems] = useState<Problems>({});
  const test = useGetTest(testId, { query: { enabled: testId !== '' } });
  const parameters = testId === '' ? [] : (test.data?.active?.parameters ?? []);
  const unit = parameters.find((each) => each.code === parameterCode)?.baseTest.unit;
  const draft = useDraftTestMapping({
    mutation: {
      onSuccess: onDrafted,
      onError: (error) => {
        if (error instanceof ApiProblem && error.errors.length > 0) {
          setProblems(Object.fromEntries(error.errors.map((each) => [each.field, true])));
        }
      },
    },
  });
  const placed = draft.error instanceof ApiProblem && draft.error.errors.length > 0;

  useEffect(() => {
    codeInput.current?.focus();
  }, []);

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex max-w-3xl flex-col gap-4 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const typed = { code: code.trim(), testId, parameterCode };
        const alsoSent = unit === undefined ? [] : spellingsOf(spellings);
        const found: Problems = {
          ...(CODE.test(typed.code) ? {} : { code: true }),
          ...(typed.testId === '' ? { testId: true } : {}),
          ...(typed.parameterCode === '' ? { parameterCode: true } : {}),
          ...(alsoSent.length > MAX_SPELLINGS || alsoSent.some((each) => each.length > MAX_SPELLING)
            ? { unitSpellings: true }
            : {}),
        };
        setProblems(found);
        if (Object.keys(found).length > 0) return;
        draft.mutate({
          analyzerId: analyzer.id,
          data: {
            ...typed,
            ...(vouched && unit !== undefined ? { unitWhenNone: unit } : {}),
            ...(alsoSent.length === 0 ? {} : { unitSpellings: alsoSent }),
          },
          headers: { 'Idempotency-Key': idempotencyKey },
        });
      }}
    >
      <h3 id={`${id}-title`} className="font-medium">
        {t('mappings.form.title', { name: analyzer.name })}
      </h3>
      <div className="flex flex-wrap gap-4">
        <Field
          id={`${id}-code`}
          label={t('mappings.form.code')}
          hint={t('mappings.form.codeHint')}
          error={problems.code === undefined ? undefined : t('mappings.form.problems.code')}
          required
        >
          {(control) => (
            <Input
              {...control}
              ref={codeInput}
              value={code}
              maxLength={40}
              autoComplete="off"
              spellCheck={false}
              className="max-w-40 font-mono"
              onChange={(event) => {
                setCode(event.target.value);
              }}
            />
          )}
        </Field>
        <Field
          id={`${id}-test`}
          label={t('mappings.form.test')}
          error={problems.testId === undefined ? undefined : t('mappings.form.problems.testId')}
          required
        >
          {(control) => (
            <Select
              {...control}
              value={testId}
              className="max-w-sm"
              onChange={(event) => {
                setTestId(event.target.value);
                setParameterCode('');
                setVouched(false);
                setSpellings('');
              }}
            >
              <option value="">{t('mappings.form.chooseTest')}</option>
              {tests
                .filter((each) => each.activeVersion !== undefined)
                .map((each) => (
                  <option key={each.id} value={each.id}>
                    {`${each.name} (${each.code})`}
                  </option>
                ))}
            </Select>
          )}
        </Field>
        <Field
          id={`${id}-parameter`}
          label={t('mappings.form.parameter')}
          error={problems.parameterCode === undefined ? undefined : t('mappings.form.problems.parameterCode')}
          required
        >
          {(control) => (
            <Select
              {...control}
              value={parameterCode}
              disabled={parameters.length === 0}
              className="max-w-xs"
              onChange={(event) => {
                setParameterCode(event.target.value);
                setVouched(false);
                setSpellings('');
              }}
            >
              <option value="">{t('mappings.form.chooseParameter')}</option>
              {parameters.map((each) => (
                <option key={each.code} value={each.code}>
                  {`${each.name} (${each.code})`}
                </option>
              ))}
            </Select>
          )}
        </Field>
      </div>
      {unit === undefined ? null : (
        <div className="flex flex-col gap-1">
          <label className="flex items-start gap-2">
            <input
              type="checkbox"
              className="mt-1"
              checked={vouched}
              aria-describedby={`${id}-unit-hint`}
              onChange={(event) => {
                setVouched(event.target.checked);
              }}
            />
            {t('mappings.form.unitWhenNone', { unit: formatUnit(unit) })}
          </label>
          <p id={`${id}-unit-hint`} className="text-sm text-muted-foreground">
            {t('mappings.form.unitWhenNoneHint')}
          </p>
          {problems.unitWhenNone === undefined ? null : (
            <p role="alert" className="text-sm text-danger">
              {t('mappings.form.problems.unitWhenNone')}
            </p>
          )}
        </div>
      )}
      {unit === undefined ? null : (
        <Field
          id={`${id}-spellings`}
          label={t('mappings.form.unitSpellings', { unit: formatUnit(unit) })}
          hint={t('mappings.form.unitSpellingsHint')}
          error={problems.unitSpellings === undefined ? undefined : t('mappings.form.problems.unitSpellings')}
        >
          {(control) => (
            <Input
              {...control}
              value={spellings}
              autoComplete="off"
              spellCheck={false}
              className="max-w-sm font-mono"
              onChange={(event) => {
                setSpellings(event.target.value);
              }}
            />
          )}
        </Field>
      )}
      {test.error === null ? null : <ProblemAlert problem={test.error} />}
      {draft.error === null || placed ? null : <ProblemAlert problem={draft.error} />}
      <div className="flex gap-3">
        <Button type="submit" disabled={draft.isPending}>
          {draft.isPending ? t('mappings.form.saving') : t('mappings.form.save')}
        </Button>
        <Button variant="secondary" disabled={draft.isPending} onClick={onCancel}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}
