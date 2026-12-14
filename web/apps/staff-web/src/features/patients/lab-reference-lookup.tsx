import { useFindPatientByLabReference } from '@labos/api-client/identity';
import { Button, Field, Input, Kbd } from '@labos/ui';
import { Link, useRouterState } from '@tanstack/react-router';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useRememberedState } from '../../app/screen-memory';
import { useCan } from '../../app/session';
import { shortcuts } from '../../app/shortcuts';
import { PatientTable } from './patient-table';
import { PatientPermissions } from './permissions';
import { LAB_REFERENCE } from './registration-form';
import { SEARCH_INPUT_ID } from './search-input';

/**
 * Finds a patient by the ID the lab's own LIS gave them, for a lab without the patient index
 * (ADR-036): the desk has just registered them there, so it has the ID. When no patient has it,
 * the desk adds them with it. The ID goes in the request body, and the screen remembers it in
 * memory only.
 */
export function LabReferenceLookup() {
  const { t } = useTranslation(['identity', 'common']);
  const canRegister = useCan(PatientPermissions.register);
  const canImport = useCan(PatientPermissions.import);
  // Registering hands back an ID another patient has, to open them.
  const handedOver = useRouterState({ select: (state) => state.location.state.labReference });
  const [reference, setReference] = useRememberedState('patients.lookup.reference', '');
  const [draft, setDraft] = useState(handedOver ?? reference);
  const [invalid, setInvalid] = useState(false);
  const input = useRef<HTMLInputElement>(null);

  useEffect(() => {
    if (handedOver !== undefined) setReference(handedOver);
    input.current?.focus();
    input.current?.select();
  }, [handedOver, setReference]);

  const lookup = useFindPatientByLabReference({ labReference: reference }, { query: { enabled: reference !== '' } });
  const found = lookup.data?.items ?? [];

  return (
    <div className="flex flex-col gap-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <h1 className="text-xl font-semibold">{t('lookup.title')}</h1>
        <div className="flex gap-2">
          {canImport ? (
            <Button asChild variant="ghost">
              <Link to="/patients/import">{t('import.open')}</Link>
            </Button>
          ) : null}
          {canRegister ? (
            <Button asChild variant="secondary">
              <Link to="/patients/new" aria-keyshortcuts={shortcuts.newPatient.label}>
                {t('nav.newPatient')}
                <Kbd aria-hidden>{shortcuts.newPatient.label}</Kbd>
              </Link>
            </Button>
          ) : null}
        </div>
      </div>

      <search>
        <form
          noValidate
          onSubmit={(event) => {
            event.preventDefault();
            const entered = draft.trim();
            const valid = LAB_REFERENCE.test(entered);
            setInvalid(!valid);
            if (valid) setReference(entered);
          }}
        >
          <Field
            id={SEARCH_INPUT_ID}
            label={t('lookup.label')}
            hint={t('lookup.hint')}
            error={invalid ? t('register.validation.labReference') : undefined}
          >
            {(control) => (
              <div className="flex gap-2">
                <Input
                  {...control}
                  ref={input}
                  value={draft}
                  onChange={(event) => {
                    setDraft(event.target.value);
                  }}
                  aria-keyshortcuts={shortcuts.findPatient.label}
                  autoComplete="off"
                  spellCheck={false}
                  maxLength={40}
                  className="max-w-sm font-mono uppercase"
                />
                <Button type="submit">{t('lookup.submit')}</Button>
              </div>
            )}
          </Field>
        </form>
      </search>

      <section aria-live="polite" aria-busy={lookup.isFetching} className="flex flex-col gap-4">
        {reference === '' ? (
          <p className="text-muted-foreground">{t('lookup.start')}</p>
        ) : lookup.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : lookup.isError ? (
          <ProblemAlert problem={lookup.error} onRetry={() => void lookup.refetch()} />
        ) : found.length === 0 ? (
          <div className="flex flex-col items-start gap-3">
            <p className="font-medium">{t('lookup.noResult', { reference: reference.toUpperCase() })}</p>
            {canRegister ? (
              <>
                <p className="text-sm text-muted-foreground">{t('lookup.addHint')}</p>
                <Button asChild>
                  <Link to="/patients/new" state={{ labReference: reference }}>
                    {t('lookup.add')}
                  </Link>
                </Button>
              </>
            ) : null}
          </div>
        ) : (
          <PatientTable patients={found} showLabReference />
        )}
      </section>
    </div>
  );
}
