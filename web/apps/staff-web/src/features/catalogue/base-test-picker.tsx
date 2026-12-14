import { type BaseTest, useSearchBaseTests } from '@labos/api-client/catalog';
import { Button, Field, Input } from '@labos/ui';
import { keepPreviousData } from '@tanstack/react-query';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDebouncedValue } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { BaseTestDetails } from './base-test-details';

const SEARCH_DELAY_MS = 250;
const MIN_QUERY_LENGTH = 2;
const RESULT_LIMIT = 10;

interface BaseTestPickerProps {
  /** The lab's name for the test being mapped. */
  labName: string;
  /** Called with the chosen base test's code, or with none when the base catalogue has no equivalent. */
  onPick: (baseTestCode: string | undefined) => void;
  onCancel: () => void;
  disabled: boolean;
}

/** Finds a base test by name, synonym, code or LOINC code, for a lab test's proposal. */
export function BaseTestPicker({ labName, onPick, onCancel, disabled }: BaseTestPickerProps) {
  const { t } = useTranslation(['catalog', 'common']);
  const inputId = useId();
  const input = useRef<HTMLInputElement>(null);
  const [query, setQuery] = useState('');
  const searched = useDebouncedValue(query.trim(), SEARCH_DELAY_MS);
  const ready = searched.length >= MIN_QUERY_LENGTH;
  const results = useSearchBaseTests(
    { query: searched, limit: RESULT_LIMIT },
    { query: { enabled: ready, placeholderData: keepPreviousData, staleTime: 5 * 60_000 } },
  );

  useEffect(() => {
    input.current?.focus();
  }, []);

  return (
    <div className="flex flex-col gap-3">
      <Field id={inputId} label={t('picker.label', { test: labName })}>
        {(control) => (
          <Input
            {...control}
            ref={input}
            type="search"
            value={query}
            onChange={(event) => {
              setQuery(event.target.value);
            }}
            onKeyDown={(event) => {
              if (event.key === 'Escape') onCancel();
            }}
            placeholder={t('picker.placeholder')}
            autoComplete="off"
            spellCheck={false}
            maxLength={100}
            className="max-w-xl"
          />
        )}
      </Field>
      <div aria-live="polite" aria-busy={results.isFetching}>
        {!ready ? (
          <p className="text-sm text-muted-foreground">{t('picker.start')}</p>
        ) : results.isError ? (
          <ProblemAlert problem={results.error} onRetry={() => void results.refetch()} />
        ) : results.data === undefined ? (
          <p className="text-sm text-muted-foreground">{t('common:status.loading')}</p>
        ) : results.data.items.length === 0 ? (
          <p className="text-sm text-muted-foreground">{t('picker.noResults', { query: searched })}</p>
        ) : (
          <ul className="flex flex-col divide-y divide-border rounded-md border border-border">
            {results.data.items.map((baseTest) => (
              <Result key={baseTest.code} baseTest={baseTest} labName={labName} onPick={onPick} disabled={disabled} />
            ))}
          </ul>
        )}
      </div>
      <div className="flex flex-wrap gap-2">
        <Button
          variant="secondary"
          size="sm"
          disabled={disabled}
          onClick={() => {
            onPick(undefined);
          }}
        >
          {t('actions.noEquivalent')}
        </Button>
        <Button variant="ghost" size="sm" onClick={onCancel}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </div>
  );
}

interface ResultProps {
  baseTest: BaseTest;
  labName: string;
  onPick: (baseTestCode: string) => void;
  disabled: boolean;
}

function Result({ baseTest, labName, onPick, disabled }: ResultProps) {
  const { t } = useTranslation('catalog');
  return (
    <li className="flex items-center justify-between gap-4 px-3 py-2">
      <BaseTestDetails baseTest={baseTest} />
      <Button
        size="sm"
        disabled={disabled}
        aria-label={t('actions.useFor', { baseTest: baseTest.name, test: labName })}
        onClick={() => {
          onPick(baseTest.code);
        }}
      >
        {t('actions.use')}
      </Button>
    </li>
  );
}
