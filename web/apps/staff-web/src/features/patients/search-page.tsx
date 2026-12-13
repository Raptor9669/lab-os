import { getSearchPatientsQueryKey, type PatientSummary, searchPatients } from '@labos/api-client/identity';
import { Button, Field, Input, Kbd, Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { useInfiniteQuery } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ScreenAccess } from '../../app/screen-access';
import { ProblemAlert } from '../../app/problem-alert';
import { useRememberedState } from '../../app/screen-memory';
import { useCan } from '../../app/session';
import { shortcuts } from '../../app/shortcuts';
import { formatMobile, usePatientFormat } from './format';
import { PATIENTS_FEATURE, PatientPermissions } from './permissions';

const SEARCH_INPUT_ID = 'patient-search';
const PAGE_SIZE = 20;

/** Puts the cursor in the search box, for the find-patient shortcut. */
export function focusPatientSearch(): void {
  const input = document.getElementById(SEARCH_INPUT_ID);
  if (input instanceof HTMLInputElement) {
    input.focus();
    input.select();
  }
}

export function PatientSearchPage() {
  const { t } = useTranslation('identity');
  useDocumentTitle(t('search.title'));
  return (
    <ScreenAccess feature={PATIENTS_FEATURE} permission={PatientPermissions.view}>
      <PatientSearch />
    </ScreenAccess>
  );
}

/**
 * Finds patients by patient ID, mobile number or name. The terms go in the request body, never
 * the address, and the screen remembers them in memory only.
 */
function PatientSearch() {
  const { t } = useTranslation(['identity', 'common']);
  const canRegister = useCan(PatientPermissions.register);
  const [query, setQuery] = useRememberedState('patients.search.query', '');
  const [draft, setDraft] = useState(query);
  const input = useRef<HTMLInputElement>(null);

  useEffect(() => {
    input.current?.focus();
    input.current?.select();
  }, []);

  const results = useInfiniteQuery({
    queryKey: [...getSearchPatientsQueryKey({ query }), 'pages'],
    queryFn: ({ pageParam, signal }) =>
      searchPatients(
        { query, limit: PAGE_SIZE, ...(pageParam === undefined ? {} : { cursor: pageParam }) },
        { signal },
      ),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (page) => page.nextCursor,
    enabled: query !== '',
  });
  const patients = results.data?.pages.flatMap((page) => page.items) ?? [];

  return (
    <div className="flex flex-col gap-6">
      <div className="flex items-center justify-between gap-4">
        <h1 className="text-xl font-semibold">{t('search.title')}</h1>
        {canRegister ? (
          <Button asChild variant="secondary">
            <Link to="/patients/new" aria-keyshortcuts={shortcuts.newPatient.label}>
              {t('nav.newPatient')}
              <Kbd aria-hidden>{shortcuts.newPatient.label}</Kbd>
            </Link>
          </Button>
        ) : null}
      </div>

      <search>
        <form
          noValidate
          onSubmit={(event) => {
            event.preventDefault();
            setQuery(draft.trim());
          }}
        >
          <Field id={SEARCH_INPUT_ID} label={t('search.label')}>
            {(control) => (
              <div className="flex gap-2">
                <Input
                  {...control}
                  ref={input}
                  value={draft}
                  onChange={(event) => {
                    setDraft(event.target.value);
                  }}
                  placeholder={t('search.placeholder')}
                  aria-keyshortcuts={shortcuts.findPatient.label}
                  autoComplete="off"
                  spellCheck={false}
                  maxLength={100}
                  className="max-w-xl"
                />
                <Button type="submit">{t('search.submit')}</Button>
              </div>
            )}
          </Field>
        </form>
      </search>

      <section aria-live="polite" aria-busy={results.isFetching} className="flex flex-col gap-4">
        {query === '' ? (
          <p className="text-muted-foreground">{t('search.start')}</p>
        ) : results.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : results.isError ? (
          <ProblemAlert problem={results.error} onRetry={() => void results.refetch()} />
        ) : patients.length === 0 ? (
          <div className="flex flex-col gap-1">
            <p className="font-medium">{t('search.noResults', { query })}</p>
            <p className="text-sm text-muted-foreground">{t('search.notFoundHint')}</p>
          </div>
        ) : (
          <>
            <p className="text-sm text-muted-foreground">{t('search.results', { count: patients.length })}</p>
            <PatientTable patients={patients} />
            {results.hasNextPage ? (
              <Button
                variant="secondary"
                className="w-fit"
                disabled={results.isFetchingNextPage}
                onClick={() => void results.fetchNextPage()}
              >
                {results.isFetchingNextPage ? t('common:status.loading') : t('common:actions.showMore')}
              </Button>
            ) : null}
          </>
        )}
      </section>
    </div>
  );
}

function PatientTable({ patients }: { patients: readonly PatientSummary[] }) {
  const { t } = useTranslation('identity');
  const format = usePatientFormat();
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('search.columns.number')}</TableHeader>
          <TableHeader>{t('search.columns.name')}</TableHeader>
          <TableHeader>{t('search.columns.sexAge')}</TableHeader>
          <TableHeader>{t('search.columns.mobile')}</TableHeader>
          <TableHeader>{t('search.columns.pincode')}</TableHeader>
        </tr>
      </TableHead>
      <TableBody>
        {patients.map((patient) => (
          <TableRow key={patient.id}>
            <TableCell>
              <Link
                to="/patients/$patientId"
                params={{ patientId: patient.id }}
                className="font-mono font-medium text-primary hover:underline"
              >
                {patient.patientNumber}
              </Link>
            </TableCell>
            <TableCell>{patient.fullName}</TableCell>
            <TableCell>{format.sexAndAge(patient.sex, patient.age)}</TableCell>
            <TableCell>
              {patient.mobileEndings
                .map((digits) => t('search.mobileEnding', { digits: formatMobile(digits) }))
                .join(', ')}
            </TableCell>
            <TableCell>{patient.pincode ?? ''}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}
