import { getGetPatientQueryKey, type Patient, useChangePatientAbha } from '@labos/api-client/identity';
import { Alert, Button, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { type SyntheticEvent, useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { formatAbha } from './format';
import { PatientPermissions } from './permissions';
import { isAbhaAddress, isAbhaNumber } from './registration-form';

/** Gives a patient's record their ABHA number and address, or takes them away (ADR-119), for staff who register patients. */
export function PatientAbha({ patient }: { patient: Patient }) {
  const { t } = useTranslation('identity');
  const mayChange = useCan(PatientPermissions.register);
  const [open, setOpen] = useState(false);
  const [saved, setSaved] = useState(false);
  if (!mayChange || patient.mergedInto !== undefined) return null;
  if (open) {
    return (
      <AbhaForm
        patient={patient}
        onDone={(changed) => {
          setOpen(false);
          setSaved(changed);
        }}
      />
    );
  }
  const given = patient.abhaNumber !== undefined || patient.abhaAddress !== undefined;
  return (
    <div className="flex flex-col gap-3">
      {saved ? <Alert tone="success">{t('abha.saved')}</Alert> : null}
      <Button
        variant="secondary"
        className="w-fit"
        onClick={() => {
          setOpen(true);
        }}
      >
        {t(given ? 'abha.change' : 'abha.add')}
      </Button>
    </div>
  );
}

function AbhaForm({ patient, onDone }: { patient: Patient; onDone: (changed: boolean) => void }) {
  const { t } = useTranslation(['identity', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [number, setNumber] = useState(patient.abhaNumber === undefined ? '' : formatAbha(patient.abhaNumber));
  const [address, setAddress] = useState(patient.abhaAddress ?? '');
  const [checked, setChecked] = useState(false);
  const change = useChangePatientAbha({
    mutation: {
      onSuccess: (updated) => {
        queryClient.setQueryData(getGetPatientQueryKey(patient.id), updated);
        onDone(true);
      },
    },
  });
  const typedNumber = number.trim();
  const typedAddress = address.trim();
  const badNumber = typedNumber !== '' && !isAbhaNumber(typedNumber);
  const badAddress = typedAddress !== '' && !isAbhaAddress(typedAddress);

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    setChecked(true);
    if (badNumber || badAddress) return;
    change.mutate({
      patientId: patient.id,
      data: {
        ...(typedNumber === '' ? {} : { abhaNumber: typedNumber }),
        ...(typedAddress === '' ? {} : { abhaAddress: typedAddress }),
      },
    });
  };

  return (
    <form
      noValidate
      aria-label={t('abha.title')}
      className="flex max-w-3xl flex-col gap-4 rounded-md border border-border p-4"
      onSubmit={submit}
    >
      <p className="text-sm text-muted-foreground">{t('abha.clearHint')}</p>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field
          id={`${id}-number`}
          label={t('register.abhaNumber')}
          hint={t('register.abhaHint')}
          error={checked && badNumber ? t('register.validation.abhaNumber') : undefined}
        >
          {(control) => (
            <Input
              {...control}
              value={number}
              inputMode="numeric"
              autoComplete="off"
              maxLength={20}
              onChange={(event) => {
                setNumber(event.target.value);
              }}
            />
          )}
        </Field>
        <Field
          id={`${id}-address`}
          label={t('register.abhaAddress')}
          error={checked && badAddress ? t('register.validation.abhaAddress') : undefined}
        >
          {(control) => (
            <Input
              {...control}
              value={address}
              autoComplete="off"
              maxLength={60}
              onChange={(event) => {
                setAddress(event.target.value);
              }}
            />
          )}
        </Field>
      </div>
      {change.error === null ? null : <ProblemAlert problem={change.error} />}
      <div className="flex gap-2">
        <Button type="submit" variant="primary" disabled={change.isPending}>
          {t('abha.save')}
        </Button>
        <Button
          variant="ghost"
          onClick={() => {
            onDone(false);
          }}
        >
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}
