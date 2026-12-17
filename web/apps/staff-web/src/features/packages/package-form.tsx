import { type ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  type Package,
  PackageStatus,
  type TestSummary,
  useChangePackage,
  useCreatePackage,
  useListTests,
} from '@labos/api-client/catalog';
import { Button, ChoiceGroup, Field, Input } from '@labos/ui';
import { useEffect, useId, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** The limits the server keeps (server: PackageRules). */
const CODE = /^[A-Za-z0-9][A-Za-z0-9-]{0,15}$/;
const NAME_LENGTH = 80;
const MIN_TESTS = 2;
const MAX_TESTS = 30;
/** The most matches the test finder lists at once. */
const MATCHES = 8;

type Problem = 'codeFormat' | 'codeTaken' | 'nameRequired' | 'nameTooLong' | 'testsSize';
type Problems = Partial<Record<'code' | 'name' | 'tests', Problem>>;

interface PackageFormProps {
  /** The package to change; absent to make one. */
  pkg?: Package;
  onSaved: (pkg: Package) => void;
  onCancel: () => void;
}

/**
 * The lab admin's package (ADR-052): its code, fixed once made, its name, and 2 to 30 of the lab's
 * approved tests in the order it lists them. A package is retired, never deleted. One key covers a
 * new package's form, so a retry never makes it twice.
 */
export function PackageForm({ pkg, onSaved, onCancel }: PackageFormProps) {
  const { t } = useTranslation(['catalog', 'common']);
  const id = useId();
  const first = useRef<HTMLInputElement>(null);
  const finder = useRef<HTMLInputElement>(null);
  const [idempotencyKey] = useState(newIdempotencyKey);
  const tests = useListTests();
  const [code, setCode] = useState(pkg?.code ?? '');
  const [name, setName] = useState(pkg?.name ?? '');
  const [chosen, setChosen] = useState<string[]>(pkg?.tests.map((test) => test.testId) ?? []);
  const [status, setStatus] = useState<PackageStatus>(pkg?.status ?? PackageStatus.active);
  const [query, setQuery] = useState('');
  const [problems, setProblems] = useState<Problems>({});
  const onError = (error: ApiProblem) => {
    if (error.errors.some((each) => each.field === 'code' && each.code === 'Taken')) setProblems({ code: 'codeTaken' });
  };
  const create = useCreatePackage({ mutation: { onSuccess: onSaved, onError } });
  const change = useChangePackage({ mutation: { onSuccess: onSaved, onError } });
  const error = pkg === undefined ? create.error : change.error;
  const saving = create.isPending || change.isPending;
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
          ...(pkg === undefined && !CODE.test(code.trim()) ? { code: 'codeFormat' } : {}),
          ...(settings.name === ''
            ? { name: 'nameRequired' }
            : settings.name.length > NAME_LENGTH
              ? { name: 'nameTooLong' }
              : {}),
          ...(chosen.length < MIN_TESTS || chosen.length > MAX_TESTS ? { tests: 'testsSize' } : {}),
        };
        setProblems(found);
        if (Object.keys(found).length > 0) return;
        if (pkg === undefined) {
          create.mutate({ data: { ...settings, code: code.trim() }, headers: { 'Idempotency-Key': idempotencyKey } });
        } else {
          change.mutate({
            packageId: pkg.id,
            data: { ...settings, status },
            headers: { 'If-Match': `"${String(pkg.version)}"` },
          });
        }
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {pkg === undefined ? t('packageForm.newTitle') : t('packageForm.changeTitle', { code: pkg.code })}
      </h2>
      <p className="max-w-prose text-sm text-muted-foreground">{t('packageForm.intro')}</p>
      {error === null || problems.code === 'codeTaken' ? null : <ProblemAlert problem={error} />}
      <div className="flex flex-wrap gap-4">
        {pkg === undefined ? (
          <Field
            id={`${id}-code`}
            label={t('packageForm.code')}
            hint={t('packageForm.codeHint')}
            error={problems.code === undefined ? undefined : t(`packageForm.problems.${problems.code}`)}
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
          label={t('packageForm.name')}
          error={problems.name === undefined ? undefined : t(`packageForm.problems.${problems.name}`)}
          required
          className="min-w-64 flex-1"
        >
          {(control) => (
            <Input
              {...control}
              ref={pkg === undefined ? undefined : first}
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
        label={t('packageForm.find')}
        hint={t('packageForm.findHint')}
        error={problems.tests === undefined ? undefined : t(`packageForm.problems.${problems.tests}`)}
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
        <ul className="flex flex-col gap-1" aria-label={t('packageForm.find')}>
          {matches.map((test) => (
            <li key={test.id}>
              <Button
                variant="ghost"
                className="w-full max-w-md justify-start"
                aria-label={t('packageForm.add', { code: test.code })}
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
          {t('packageForm.tests', { count: chosen.length })}
        </h3>
        {chosen.length === 0 ? (
          <p className="text-sm text-muted-foreground">{t('packageForm.noTests')}</p>
        ) : (
          <ol className="flex flex-col gap-1">
            {chosen.map((testId) => {
              const test = byId.get(testId);
              const label = test?.code ?? pkg?.tests.find((each) => each.testId === testId)?.code ?? testId;
              return (
                <li key={testId} className="flex max-w-md items-center justify-between gap-2">
                  <span>
                    <span className="font-medium">{label}</span> {test?.name}
                  </span>
                  <Button
                    variant="ghost"
                    size="sm"
                    aria-label={t('packageForm.remove', { code: label })}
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
      {pkg === undefined ? null : (
        <ChoiceGroup<PackageStatus>
          name={`${id}-status`}
          legend={t('packageForm.status')}
          choices={Object.values(PackageStatus).map((each) => ({
            value: each,
            label: t(`packageForm.statusChoices.${each}`),
          }))}
          value={status}
          onChange={setStatus}
        />
      )}
      <div className="flex gap-3">
        <Button type="submit" disabled={saving}>
          {saving ? t('packageForm.saving') : pkg === undefined ? t('packageForm.create') : t('packageForm.save')}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t('packageForm.cancel')}
        </Button>
      </div>
    </form>
  );
}
