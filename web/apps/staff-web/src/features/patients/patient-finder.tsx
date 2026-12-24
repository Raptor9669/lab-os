import { getSearchPatientsQueryKey, type PatientSummary, searchPatients } from '@labos/api-client/identity';
import { Button, Field, Input } from '@labos/ui';
import { useQuery } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { usePatientFormat } from './format';

/** The most records one search offers: a longer list means the search should say more. */
const FOUND = 20;

interface PatientFinderProps {
  label: string;
  /** What it says when no record but [exclude] matches. */
  noneFound: string;
  /** The record that can't be chosen. */
  exclude: string;
  chosen: string | undefined;
  onChoose: (patient: PatientSummary | undefined) => void;
}

/**
 * Finds another patient's record, by name, mobile number or patient ID, to act on together with the
 * one on screen: a duplicate to merge, or the right patient of a visit. A record already merged into
 * another isn't offered. It is a form of its own, so it never sits inside one.
 */
export function PatientFinder({ label, noneFound, exclude, chosen, onChoose }: PatientFinderProps) {
  const { t } = useTranslation(['identity', 'common']);
  const format = usePatientFormat();
  const id = useId();
  const [draft, setDraft] = useState('');
  const [query, setQuery] = useState('');
  const found = useQuery({
    queryKey: [...getSearchPatientsQueryKey({ query }), 'finder'],
    queryFn: ({ signal }) => searchPatients({ query, limit: FOUND }, { signal }),
    enabled: query !== '',
  });
  const candidates = (found.data?.items ?? []).filter(
    (each) => each.id !== exclude && each.mergedIntoNumber === undefined,
  );

  return (
    <div className="flex flex-col gap-3">
      <search>
        <form
          noValidate
          className="flex items-end gap-2"
          onSubmit={(event) => {
            event.preventDefault();
            onChoose(undefined);
            setQuery(draft.trim());
          }}
        >
          <Field id={`${id}-search`} label={label} className="max-w-xl flex-1">
            {(control) => (
              <Input
                {...control}
                value={draft}
                autoComplete="off"
                spellCheck={false}
                maxLength={100}
                onChange={(event) => {
                  setDraft(event.target.value);
                }}
              />
            )}
          </Field>
          <Button type="submit">{t('search.submit')}</Button>
        </form>
      </search>
      {query === '' ? null : found.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : found.isError ? (
        <ProblemAlert problem={found.error} onRetry={() => void found.refetch()} />
      ) : candidates.length === 0 ? (
        <p className="text-muted-foreground">{noneFound}</p>
      ) : (
        <ul className="flex flex-col gap-2">
          {candidates.map((candidate) => (
            <li key={candidate.id}>
              <Button
                variant={candidate.id === chosen ? 'primary' : 'secondary'}
                aria-pressed={candidate.id === chosen}
                className="h-auto w-full max-w-xl justify-start text-left"
                onClick={() => {
                  onChoose(candidate);
                }}
              >
                <span className="font-mono">{candidate.patientNumber}</span> {candidate.fullName} ·{' '}
                {format.sexAndAge(candidate.sex, candidate.age)}
              </Button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
