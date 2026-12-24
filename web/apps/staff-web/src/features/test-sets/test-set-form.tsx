import { type ApiProblem } from '@labos/api-client';
import { type TestSummary, useListTests } from '@labos/api-client/catalog';
import { Button, ChoiceGroup, Field, Input } from '@labos/ui';
import { useEffect, useId, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { type TestSet, type TestSetKind, type TestSetSettings, TestSetStatus } from './test-set';

/** The limits the server keeps (server: TestSetRules). */
const CODE = /^[A-Za-z0-9][A-Za-z0-9-]{0,15}$/;
const NAME_LENGTH = 80;
const MIN_TESTS = 2;
const MAX_TESTS = 30;
/** The most matches the test finder lists at once. */
const MATCHES = 8;

type Problem = 'codeFormat' | 'codeTaken' | 'nameRequired' | 'nameTooLong' | 'testsSize';
type Problems = Partial<Record<'code' | 'name' | 'tests', Problem>>;

interface TestSetFormProps {
  kind: TestSetKind;
  /** The one to change; absent to make one. */
  set?: TestSet;
  saving: boolean;
  /** The server's last refusal. */
  error: ApiProblem | null;
  /** Makes one; given when there is none to change. */
  onCreate?: (made: TestSetSettings & { code: string }) => void;
  /** Saves [set]'s changes; given with it. */
  onChange?: (changed: TestSetSettings & { status: TestSetStatus }) => void;
  onCancel: () => void;
}

/**
 * The lab admin's form for a package (ADR-052) or a panel (ADR-113): its code, fixed once made, its
 * name, and 2 to 30 of the lab's approved tests in the order it lists them. Either is retired, never
 * deleted.
 */
export function TestSetForm({ kind, set, saving, error, onCreate, onChange, onCancel }: TestSetFormProps) {
  const form = `${kind}Form` as const;
  const { t } = useTranslation(['catalog', 'common']);
  const id = useId();
  const first = useRef<HTMLInputElement>(null);
  const finder = useRef<HTMLInputElement>(null);
  const tests = useListTests();
  const [code, setCode] = useState(set?.code ?? '');
  const [name, setName] = useState(set?.name ?? '');
  const [chosen, setChosen] = useState<string[]>(set?.tests.map((test) => test.testId) ?? []);
  const [status, setStatus] = useState<TestSetStatus>(set?.status ?? TestSetStatus.active);
  const [query, setQuery] = useState('');
  const [problems, setProblems] = useState<Problems>({});
  const codeTaken = error?.errors.some((each) => each.field === 'code' && each.code === 'Taken') === true;
  const codeProblem = problems.code ?? (codeTaken ? 'codeTaken' : undefined);
  const orderable = useMemo(
    () => (tests.data?.items ?? []).filter((test) => test.activeVersion !== undefined),
    [tests.data],
  );
  const byId = useMemo(() => new Map(orderable.map((test) => [test.id, test])), [orderable]);
  const matches = useMemo(() => {
    const words = query.trim().toLowerCase();
    if (words === '') return [];
    return orderable
      .filter((test) => !chosen.includes(test.id))
      .filter((test) => test.code.toLowerCase().includes(words) || test.name.toLowerCase().includes(words))
      .slice(0, MATCHES);
  }, [query, orderable, chosen]);

  useEffect(() => {
    first.current?.focus();
  }, []);

  const add = (test: TestSummary) => {
    setChosen((current) => [...current, test.id]);
    setQuery('');
    finder.current?.focus();
  };

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex max-w-3xl flex-col gap-4 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const settings = { name: name.trim(), testIds: chosen };
        const found: Problems = {
          ...(set === undefined && !CODE.test(code.trim()) ? { code: 'codeFormat' } : {}),
          ...(settings.name === ''
            ? { name: 'nameRequired' }
            : settings.name.length > NAME_LENGTH
              ? { name: 'nameTooLong' }
              : {}),
          ...(chosen.length < MIN_TESTS || chosen.length > MAX_TESTS ? { tests: 'testsSize' } : {}),
        };
        setProblems(found);
        if (Object.keys(found).length > 0) return;
        if (set === undefined) onCreate?.({ ...settings, code: code.trim() });
        else onChange?.({ ...settings, status });
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {set === undefined ? t(`${form}.newTitle`) : t(`${form}.changeTitle`, { code: set.code })}
      </h2>
      <p className="max-w-prose text-sm text-muted-foreground">{t(`${form}.intro`)}</p>
      {error === null || codeTaken ? null : <ProblemAlert problem={error} />}
      <div className="flex flex-wrap gap-4">
        {set === undefined ? (
          <Field
            id={`${id}-code`}
            label={t(`${form}.code`)}
            hint={t(`${form}.codeHint`)}
            error={codeProblem === undefined ? undefined : t(`${form}.problems.${codeProblem}`)}
            required
          >
            {(control) => (
              <Input
                {...control}
                ref={first}
                value={code}
                autoComplete="off"
                maxLength={16}
                className="max-w-40"
                onChange={(event) => {
                  setCode(event.target.value);
                }}
              />
            )}
          </Field>
        ) : null}
        <Field
          id={`${id}-name`}
          label={t(`${form}.name`)}
          error={problems.name === undefined ? undefined : t(`${form}.problems.${problems.name}`)}
          required
          className="min-w-64 flex-1"
        >
          {(control) => (
            <Input
              {...control}
              ref={set === undefined ? undefined : first}
              value={name}
              autoComplete="off"
              onChange={(event) => {
                setName(event.target.value);
              }}
            />
          )}
        </Field>
      </div>
      <Field
        id={`${id}-find`}
        label={t(`${form}.find`)}
        hint={t(`${form}.findHint`)}
        error={problems.tests === undefined ? undefined : t(`${form}.problems.${problems.tests}`)}
      >
        {(control) => (
          <Input
            {...control}
            ref={finder}
            type="search"
            autoComplete="off"
            className="max-w-md"
            value={query}
            onChange={(event) => {
              setQuery(event.target.value);
            }}
            onKeyDown={(event) => {
              const firstMatch = matches[0];
              if (event.key === 'Enter' && firstMatch !== undefined) {
                event.preventDefault();
                add(firstMatch);
              }
            }}
          />
        )}
      </Field>
      {matches.length === 0 ? null : (
        <ul className="flex flex-col gap-1" aria-label={t(`${form}.find`)}>
          {matches.map((test) => (
            <li key={test.id}>
              <Button
                variant="ghost"
                className="w-full max-w-md justify-start"
                aria-label={t(`${form}.add`, { code: test.code })}
                onClick={() => {
                  add(test);
                }}
              >
                <span className="font-medium">{test.code}</span>&nbsp;{test.name}
              </Button>
            </li>
          ))}
        </ul>
      )}
      <section aria-labelledby={`${id}-tests`} className="flex flex-col gap-2">
        <h3 id={`${id}-tests`} className="text-sm font-medium">
          {t(`${form}.tests`, { count: chosen.length })}
        </h3>
        {chosen.length === 0 ? (
          <p className="text-sm text-muted-foreground">{t(`${form}.noTests`)}</p>
        ) : (
          <ol className="flex flex-col gap-1">
            {chosen.map((testId) => {
              const test = byId.get(testId);
              const label = test?.code ?? set?.tests.find((each) => each.testId === testId)?.code ?? testId;
              return (
                <li key={testId} className="flex max-w-md items-center justify-between gap-2">
                  <span>
                    <span className="font-medium">{label}</span> {test?.name}
                  </span>
                  <Button
                    variant="ghost"
                    size="sm"
                    aria-label={t(`${form}.remove`, { code: label })}
                    onClick={() => {
                      setChosen((current) => current.filter((each) => each !== testId));
                    }}
                  >
                    ×
                  </Button>
                </li>
              );
            })}
          </ol>
        )}
      </section>
      {set === undefined ? null : (
        <ChoiceGroup<TestSetStatus>
          name={`${id}-status`}
          legend={t(`${form}.status`)}
          choices={Object.values(TestSetStatus).map((each) => ({
            value: each,
            label: t(`${form}.statusChoices.${each}`),
          }))}
          value={status}
          onChange={setStatus}
        />
      )}
      <div className="flex gap-3">
        <Button type="submit" disabled={saving}>
          {saving ? t(`${form}.saving`) : set === undefined ? t(`${form}.create`) : t(`${form}.save`)}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t(`${form}.cancel`)}
        </Button>
      </div>
    </form>
  );
}
