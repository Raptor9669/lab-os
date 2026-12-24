import { zodResolver } from '@hookform/resolvers/zod';
import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  type NewPractitioner,
  type Practitioner,
  useCorrectPractitioner,
  useRegisterPractitioner,
  useSearchPractitioners,
} from '@labos/api-client/identity';
import { Button, Field, Input, Select } from '@labos/ui';
import { type KeyboardEvent, useId, useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { useDebouncedValue } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { PractitionerPermissions } from './permissions';
import {
  NATIONAL,
  type PractitionerValues,
  REGISTER_KINDS,
  STATES,
  doctorName,
  isPractitionerValidationKey,
  practitionerDefaults,
  practitionerSchema,
  practitionerValuesOf,
  searchable,
  serverPractitionerError,
} from './practitioner-form';

const SEARCH_DELAY_MS = 250;

interface ReferringDoctorPickerProps {
  value: Practitioner | undefined;
  onChange: (practitioner: Practitioner | undefined) => void;
}

/**
 * The visit's referring doctor (ADR-057): found in the lab's index by name or registration number,
 * or added there, or none when the patient came on their own. It sits inside the visit's form, so
 * adding a doctor is a group of fields with a button of its own, not a form.
 */
export function ReferringDoctorPicker({ value, onChange }: ReferringDoctorPickerProps) {
  const { t } = useTranslation('identity');
  const id = useId();
  const canRegister = useCan(PractitionerPermissions.register);
  const [correcting, setCorrecting] = useState(false);
  const [query, setQuery] = useState('');
  const [adding, setAdding] = useState(false);
  const typed = useDebouncedValue(query.trim(), SEARCH_DELAY_MS);
  const found = useSearchPractitioners({ query: typed }, { query: { enabled: searchable(typed) } });

  if (value !== undefined) {
    return (
      <div className="flex flex-col gap-1">
        <p className="text-sm text-muted-foreground">{t('practitioners.referring')}</p>
        <p className="flex flex-wrap items-center gap-3">
          <span className="font-medium">{doctorName(value)}</span>
          <span className="text-sm text-muted-foreground">
            <RegistrationText practitioner={value} />
          </span>
          <Button
            variant="ghost"
            size="sm"
            onClick={() => {
              onChange(undefined);
            }}
          >
            {t('practitioners.change')}
          </Button>
          {canRegister && !correcting ? (
            <Button
              variant="ghost"
              size="sm"
              onClick={() => {
                setCorrecting(true);
              }}
            >
              {t('practitioners.correct')}
            </Button>
          ) : null}
        </p>
        {correcting ? (
          <PractitionerFields
            practitioner={value}
            onSaved={(practitioner) => {
              setCorrecting(false);
              onChange(practitioner);
            }}
            onCancel={() => {
              setCorrecting(false);
            }}
          />
        ) : null}
      </div>
    );
  }

  return (
    <div className="flex flex-col gap-2">
      <Field id={`${id}-find`} label={t('practitioners.referring')} hint={t('practitioners.findHint')}>
        {(control) => (
          <Input
            {...control}
            type="search"
            autoComplete="off"
            className="max-w-md"
            value={query}
            onChange={(event) => {
              setQuery(event.target.value);
            }}
            onKeyDown={(event) => {
              // Enter here chooses the first doctor found, never submits the visit.
              if (event.key !== 'Enter') return;
              event.preventDefault();
              const first = found.data?.items[0];
              if (first !== undefined && searchable(typed)) onChange(first);
            }}
          />
        )}
      </Field>
      {found.isError ? <ProblemAlert problem={found.error} /> : null}
      {searchable(typed) && found.data !== undefined ? (
        found.data.items.length === 0 ? (
          <p className="text-sm text-muted-foreground">{t('practitioners.noneFound')}</p>
        ) : (
          <ul className="flex flex-col gap-1" aria-label={t('practitioners.found')}>
            {found.data.items.map((practitioner) => (
              <li key={practitioner.id}>
                <Button
                  variant="ghost"
                  className="h-auto min-h-10 w-full max-w-md justify-between"
                  onClick={() => {
                    onChange(practitioner);
                  }}
                >
                  <span className="font-medium">
                    <span className="sr-only">{t('practitioners.choose')} </span>
                    {doctorName(practitioner)}
                  </span>{' '}
                  <span className="text-xs text-muted-foreground">
                    <RegistrationText practitioner={practitioner} />
                  </span>
                </Button>
              </li>
            ))}
          </ul>
        )
      ) : null}
      {!canRegister ? null : adding ? (
        <PractitionerFields
          onSaved={(practitioner) => {
            setAdding(false);
            setQuery('');
            onChange(practitioner);
          }}
          onCancel={() => {
            setAdding(false);
          }}
        />
      ) : (
        <Button
          variant="secondary"
          size="sm"
          className="w-fit"
          onClick={() => {
            setAdding(true);
          }}
        >
          {t('practitioners.add')}
        </Button>
      )}
    </div>
  );
}

/** Where a practitioner is registered and their number there: `Medical council, Maharashtra · MMC-1234`. */
export function RegistrationText({ practitioner }: { practitioner: Practitioner }) {
  const { t } = useTranslation(['identity', 'common']);
  const state =
    practitioner.registerState === NATIONAL
      ? t('identity:practitioners.national')
      : t(`common:states.${practitioner.registerState}`, { defaultValue: practitioner.registerState });
  return (
    <>
      {t('identity:practitioners.registeredWith', {
        register: t(`identity:practitioners.kind.${practitioner.registerKind}`),
        state,
      })}{' '}
      · <span className="font-mono">{practitioner.registrationNumber}</span>
    </>
  );
}

interface PractitionerFieldsProps {
  /** The doctor whose details were taken down wrong; left out to add one. */
  practitioner?: Practitioner;
  onSaved: (practitioner: Practitioner) => void;
  onCancel: () => void;
}

/** Adds a practitioner to the lab's index by their registration, or corrects [practitioner]'s details (ADR-148). */
function PractitionerFields({ practitioner, onSaved, onCancel }: PractitionerFieldsProps) {
  const { t } = useTranslation(['identity', 'common']);
  const id = useId();
  const [idempotencyKey] = useState(newIdempotencyKey);
  const form = useForm<PractitionerValues, unknown, NewPractitioner>({
    resolver: zodResolver(practitionerSchema),
    defaultValues: practitioner === undefined ? practitionerDefaults : practitionerValuesOf(practitioner),
    mode: 'onTouched',
  });
  const errors = form.formState.errors;
  const message = (key: string | undefined) =>
    key === undefined
      ? undefined
      : isPractitionerValidationKey(key)
        ? t(`practitioners.validation.${key}`)
        : t('common:errors.fallback');
  const mutation = {
    onSuccess: onSaved,
    onError: (problem: ApiProblem) => {
      if (!(problem instanceof ApiProblem)) return;
      problem.errors.forEach((error) => {
        const placed = serverPractitionerError(error.field, error.code);
        if (placed !== null) form.setError(placed.field, { message: placed.message }, { shouldFocus: true });
      });
    },
  };
  const register = useRegisterPractitioner({ mutation });
  const correct = useCorrectPractitioner({ mutation });
  const problem = register.error ?? correct.error;
  const pending = register.isPending || correct.isPending;
  const placed =
    problem instanceof ApiProblem && problem.errors.some((error) => serverPractitionerError(error.field, error.code));
  const save = () => {
    void form.handleSubmit((data) => {
      if (practitioner === undefined) register.mutate({ data, headers: { 'Idempotency-Key': idempotencyKey } });
      else correct.mutate({ practitionerId: practitioner.id, data });
    })();
  };
  // Enter in a field adds the doctor, never submits the visit around it.
  const onEnter = (event: KeyboardEvent) => {
    if (event.key !== 'Enter') return;
    event.preventDefault();
    save();
  };

  return (
    <div role="group" aria-labelledby={`${id}-title`} className="flex max-w-2xl flex-col gap-4 rounded-md border p-4">
      <h3 id={`${id}-title`} className="font-medium">
        {t(practitioner === undefined ? 'practitioners.form.title' : 'practitioners.form.correctTitle')}
      </h3>
      {practitioner === undefined ? null : (
        <p className="text-sm text-muted-foreground">{t('practitioners.form.correctHint')}</p>
      )}
      {problem === null || placed ? null : <ProblemAlert problem={problem} />}
      <div className="grid gap-4 sm:grid-cols-2">
        <Field
          id={`${id}-name`}
          label={t('practitioners.form.name')}
          hint={t('practitioners.form.nameHint')}
          error={message(errors.fullName?.message)}
          required
        >
          {(control) => (
            <Input {...control} {...form.register('fullName')} onKeyDown={onEnter} autoComplete="off" maxLength={100} />
          )}
        </Field>
        <Field
          id={`${id}-qualification`}
          label={t('practitioners.form.qualification')}
          hint={t('practitioners.form.qualificationHint')}
          error={message(errors.qualification?.message)}
        >
          {(control) => (
            <Input
              {...control}
              {...form.register('qualification')}
              onKeyDown={onEnter}
              autoComplete="off"
              maxLength={100}
            />
          )}
        </Field>
        <Field id={`${id}-kind`} label={t('practitioners.form.kind')} required>
          {(control) => (
            <Select {...control} {...form.register('registerKind')} onKeyDown={onEnter}>
              {REGISTER_KINDS.map((kind) => (
                <option key={kind} value={kind}>
                  {t(`practitioners.kind.${kind}`)}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <Field
          id={`${id}-state`}
          label={t('practitioners.form.state')}
          error={message(errors.registerState?.message)}
          required
        >
          {(control) => (
            <Select {...control} {...form.register('registerState')} onKeyDown={onEnter}>
              <option value="">{t('practitioners.form.chooseState')}</option>
              <option value={NATIONAL}>{t('practitioners.national')}</option>
              {STATES.map((state) => (
                <option key={state} value={state}>
                  {t(`common:states.${state}`)}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <Field
          id={`${id}-registration`}
          label={t('practitioners.form.registration')}
          error={message(errors.registrationNumber?.message)}
          required
        >
          {(control) => (
            <Input
              {...control}
              {...form.register('registrationNumber')}
              onKeyDown={onEnter}
              autoComplete="off"
              maxLength={40}
            />
          )}
        </Field>
        <Field
          id={`${id}-hpr`}
          label={t('practitioners.form.hpr')}
          hint={t('practitioners.form.hprHint')}
          error={message(errors.hprId?.message)}
        >
          {(control) => (
            <Input
              {...control}
              {...form.register('hprId')}
              onKeyDown={onEnter}
              autoComplete="off"
              inputMode="numeric"
              maxLength={20}
            />
          )}
        </Field>
      </div>
      <div className="flex flex-wrap gap-3">
        <Button disabled={pending} onClick={save}>
          {pending
            ? t('practitioners.form.saving')
            : t(practitioner === undefined ? 'practitioners.form.save' : 'practitioners.form.saveCorrection')}
        </Button>
        <Button variant="ghost" onClick={onCancel}>
          {t('practitioners.form.cancel')}
        </Button>
      </div>
    </div>
  );
}
