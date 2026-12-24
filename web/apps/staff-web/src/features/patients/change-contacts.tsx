import {
  type Contact,
  ContactRelationship,
  getGetPatientQueryKey,
  type Patient,
  useChangePatientContacts,
} from '@labos/api-client/identity';
import { Alert, Button, Field, Input, Select, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { REASON_LENGTH } from './correct-patient';
import { formatMobile } from './format';
import { PatientPermissions } from './permissions';
import { limits, normaliseMobile } from './registration-form';

interface Row extends Contact {
  /** Tells rows apart while they are typed. */
  key: number;
}

interface Problem {
  /** The row's key, or the reason. */
  at: number | 'reason';
  message: string;
}

/**
 * Adding, correcting or removing the mobile numbers on a patient's record (ADR-140), for staff who
 * correct records, with a reason. The form names the numbers that would go, whose links stop.
 */
export function ChangeContacts({ patient }: { patient: Patient }) {
  const { t } = useTranslation('identity');
  const mayCorrect = useCan(PatientPermissions.correct);
  const [open, setOpen] = useState(false);
  const [changed, setChanged] = useState(false);
  if (!mayCorrect || patient.mergedInto !== undefined) return null;
  return open ? (
    <ContactsForm
      patient={patient}
      onDone={(done) => {
        setOpen(false);
        setChanged(done);
      }}
    />
  ) : (
    <div className="flex flex-col gap-3">
      {changed ? <Alert tone="success">{t('contacts.changed')}</Alert> : null}
      <Button
        variant="secondary"
        className="w-fit"
        onClick={() => {
          setOpen(true);
        }}
      >
        {t('contacts.open')}
      </Button>
    </div>
  );
}

function ContactsForm({ patient, onDone }: { patient: Patient; onDone: (changed: boolean) => void }) {
  const { t } = useTranslation(['identity', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [rows, setRows] = useState<Row[]>(() =>
    patient.contacts.length === 0
      ? [{ key: 0, mobile: '', relationship: ContactRelationship.self }]
      : patient.contacts.map((contact, key) => ({ ...contact, key })),
  );
  const [nextKey, setNextKey] = useState<number>(limits.contacts);
  const [reason, setReason] = useState('');
  const [problem, setProblem] = useState<Problem>();
  const change = useChangePatientContacts({
    mutation: {
      onSuccess: (saved) => {
        queryClient.setQueryData(getGetPatientQueryKey(patient.id), saved);
        // The visit's delivery panel and the consent panel offer these numbers too.
        void queryClient.invalidateQueries();
        onDone(true);
      },
    },
  });
  const kept = new Set(rows.map((row) => normaliseMobile(row.mobile)));
  const removed = patient.contacts.filter((contact) => !kept.has(contact.mobile));

  const update = (key: number, values: Partial<Contact>) => {
    setRows(rows.map((row) => (row.key === key ? { ...row, ...values } : row)));
  };

  /** The numbers the form describes, or the first thing wrong with it. */
  const checked = (): Contact[] | Problem => {
    const contacts: Contact[] = [];
    for (const row of rows) {
      if (row.mobile.trim() === '') continue;
      const mobile = normaliseMobile(row.mobile);
      if (mobile === undefined) return { at: row.key, message: t('register.validation.mobile') };
      if (contacts.some((contact) => contact.mobile === mobile)) {
        return { at: row.key, message: t('register.validation.mobileDuplicate') };
      }
      contacts.push({ mobile, relationship: row.relationship });
    }
    return reason.trim() === '' ? { at: 'reason', message: t('contacts.reasonRequired') } : contacts;
  };

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const outcome = checked();
        if (!Array.isArray(outcome)) {
          setProblem(outcome);
          return;
        }
        setProblem(undefined);
        change.mutate({
          patientId: patient.id,
          data: { contacts: outcome, reason: reason.trim() },
          headers: { 'If-Match': `"${String(patient.version)}"` },
        });
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {t('contacts.title')}
      </h2>
      <p className="text-sm text-muted-foreground">{t('contacts.effect')}</p>
      {change.error === null ? null : <ProblemAlert problem={change.error} />}
      {rows.map((row, index) => (
        <div key={row.key} className="flex flex-wrap items-start gap-3">
          <Field
            id={`${id}-mobile-${String(row.key)}`}
            label={t('register.mobile', { position: index + 1 })}
            error={problem?.at === row.key ? problem.message : undefined}
            className="w-56"
          >
            {(control) => (
              <Input
                {...control}
                value={row.mobile}
                inputMode="tel"
                autoComplete="off"
                maxLength={16}
                onChange={(event) => {
                  update(row.key, { mobile: event.target.value });
                }}
              />
            )}
          </Field>
          <Field id={`${id}-relationship-${String(row.key)}`} label={t('register.relationship')} className="w-48">
            {(control) => (
              <Select
                {...control}
                value={row.relationship}
                onChange={(event) => {
                  update(row.key, { relationship: event.target.value as ContactRelationship });
                }}
              >
                {Object.values(ContactRelationship).map((relationship) => (
                  <option key={relationship} value={relationship}>
                    {t(`relationship.${relationship}`)}
                  </option>
                ))}
              </Select>
            )}
          </Field>
          <Button
            variant="ghost"
            size="sm"
            className="mt-7"
            onClick={() => {
              setRows(rows.filter((other) => other.key !== row.key));
            }}
          >
            {t('register.removeMobile', { position: index + 1 })}
          </Button>
        </div>
      ))}
      {rows.length < limits.contacts ? (
        <Button
          variant="secondary"
          size="sm"
          className="w-fit"
          onClick={() => {
            setRows([
              ...rows,
              {
                key: nextKey,
                mobile: '',
                relationship: rows.length === 0 ? ContactRelationship.self : ContactRelationship.relative,
              },
            ]);
            setNextKey(nextKey + 1);
          }}
        >
          {t('register.addMobile')}
        </Button>
      ) : null}
      {removed.length === 0 ? null : (
        <Alert tone="warning">
          {t('contacts.removes', { numbers: removed.map((contact) => formatMobile(contact.mobile)).join(', ') })}
        </Alert>
      )}
      <Field
        id={`${id}-reason`}
        label={t('contacts.reason')}
        hint={t('contacts.reasonHint')}
        error={problem?.at === 'reason' ? problem.message : undefined}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            value={reason}
            rows={2}
            maxLength={REASON_LENGTH}
            className="max-w-xl"
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="flex gap-2">
        <Button type="submit" disabled={change.isPending}>
          {change.isPending ? t('contacts.submitting') : t('contacts.submit')}
        </Button>
        <Button
          variant="secondary"
          disabled={change.isPending}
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
