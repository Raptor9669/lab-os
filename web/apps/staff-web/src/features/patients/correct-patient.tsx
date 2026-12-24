import {
  AgeInputUnit,
  getGetPatientQueryKey,
  type Patient,
  type PatientCorrection,
  Sex,
  useCorrectPatient,
} from '@labos/api-client/identity';
import { todayInIst } from '@labos/i18n';
import { Alert, Button, ChoiceGroup, Field, Input, Select, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { usePatientFormat } from './format';
import { PatientPermissions } from './permissions';
import { type BirthMode, birthOf, isPatientName, limits, normaliseName, type ValidationKey } from './registration-form';

/** The longest reason the server takes (server: CorrectionTerms). */
export const REASON_LENGTH = 500;

/** The birth date stays as the record has it, or is given again one of the ways registration takes it. */
type BirthChoice = 'keep' | BirthMode;
const BIRTH_CHOICES: BirthChoice[] = ['keep', 'date', 'year', 'age'];

interface Problem {
  field: 'fullName' | 'birth' | 'reason';
  message: string;
}

/**
 * Correcting a patient's name, sex or birth date that was taken down wrong (ADR-103), for staff who
 * may, with a reason. The form says what follows: visits not yet reported take the correction, and
 * a signed report keeps what was signed until it is amended.
 */
export function CorrectPatient({ patient }: { patient: Patient }) {
  const { t } = useTranslation('identity');
  const mayCorrect = useCan(PatientPermissions.correct);
  const [open, setOpen] = useState(false);
  const [corrected, setCorrected] = useState(false);
  if (!mayCorrect || patient.mergedInto !== undefined) return null;
  return open ? (
    <CorrectionForm
      patient={patient}
      onDone={(done) => {
        setOpen(false);
        setCorrected(done);
      }}
    />
  ) : (
    <div className="flex flex-col gap-3">
      {corrected ? <Alert tone="success">{t('correction.corrected')}</Alert> : null}
      <Button
        variant="secondary"
        className="w-fit"
        onClick={() => {
          setOpen(true);
        }}
      >
        {t('correction.open')}
      </Button>
    </div>
  );
}

function CorrectionForm({ patient, onDone }: { patient: Patient; onDone: (corrected: boolean) => void }) {
  const { t } = useTranslation(['identity', 'common']);
  const id = useId();
  const format = usePatientFormat();
  const queryClient = useQueryClient();
  const [today] = useState(todayInIst);
  const [fullName, setFullName] = useState(patient.fullName);
  const [sex, setSex] = useState<Sex>(patient.sex);
  const [birthChoice, setBirthChoice] = useState<BirthChoice>('keep');
  const [birthText, setBirthText] = useState('');
  const [ageUnit, setAgeUnit] = useState<AgeInputUnit>(AgeInputUnit.years);
  const [reason, setReason] = useState('');
  const [problem, setProblem] = useState<Problem>();
  const correct = useCorrectPatient({
    mutation: {
      onSuccess: (saved) => {
        queryClient.setQueryData(getGetPatientQueryKey(patient.id), saved);
        // Visits, results and reports show the patient too: whatever is on screen is read again.
        void queryClient.invalidateQueries();
        onDone(true);
      },
    },
  });

  const validation = (key: ValidationKey): string => {
    const year = Number(today.slice(0, 4));
    switch (key) {
      case 'year':
        return t('register.validation.year', { min: year - limits.ageYears, max: year });
      case 'age':
        return t('register.validation.age', { max: limits.age[ageUnit] });
      default:
        return t(`register.validation.${key}` as 'register.validation.date');
    }
  };

  /** The correction the form describes, or the first thing wrong with it. */
  const checked = (): PatientCorrection | Problem => {
    if (!isPatientName(fullName)) return { field: 'fullName', message: t('register.validation.fullName') };
    const written = reason.trim();
    const base = { fullName: normaliseName(fullName), sex, reason: written };
    let correction: PatientCorrection = base;
    if (birthChoice !== 'keep') {
      const birth = birthOf(
        { birthMode: birthChoice, dateOfBirth: birthText, birthYear: birthText, ageValue: birthText, ageUnit },
        today,
      );
      if (!birth.valid) return { field: 'birth', message: validation(birth.key) };
      correction = { ...base, birth: birth.birth };
    }
    if (written === '') return { field: 'reason', message: t('correction.reasonRequired') };
    return correction;
  };

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const outcome = checked();
        if ('field' in outcome) {
          setProblem(outcome);
          return;
        }
        setProblem(undefined);
        correct.mutate({ patientId: patient.id, data: outcome });
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {t('correction.title')}
      </h2>
      <p className="text-sm text-muted-foreground">{t('correction.effect')}</p>
      {correct.error === null ? null : <ProblemAlert problem={correct.error} />}
      <Field
        id={`${id}-name`}
        label={t('register.fullName')}
        error={problem?.field === 'fullName' ? problem.message : undefined}
        className="max-w-xl"
        required
      >
        {(control) => (
          <Input
            {...control}
            value={fullName}
            maxLength={limits.nameLength}
            autoComplete="off"
            onChange={(event) => {
              setFullName(event.target.value);
            }}
          />
        )}
      </Field>
      <ChoiceGroup<Sex>
        name={`${id}-sex`}
        legend={t('register.sex')}
        choices={Object.values(Sex).map((value) => ({ value, label: t(`sex.${value}`) }))}
        value={sex}
        onChange={setSex}
        required
      />
      <ChoiceGroup<BirthChoice>
        name={`${id}-birth`}
        legend={t('register.birth')}
        choices={BIRTH_CHOICES.map((value) => ({
          value,
          label:
            value === 'keep'
              ? t('correction.keepBirth', { birth: format.birth(patient.birthDate) })
              : t(`register.birthMode.${value}`),
        }))}
        value={birthChoice}
        onChange={(chosen) => {
          setBirthChoice(chosen);
          setBirthText('');
          setProblem(undefined);
        }}
        required
      />
      {birthChoice === 'keep' ? null : (
        <div className="flex items-start gap-3">
          <Field
            id={`${id}-birth-value`}
            label={t(
              birthChoice === 'date'
                ? 'register.dateOfBirth'
                : birthChoice === 'year'
                  ? 'register.birthYear'
                  : 'register.ageValue',
            )}
            hint={birthChoice === 'date' ? t('register.dateOfBirthHint') : undefined}
            error={problem?.field === 'birth' ? problem.message : undefined}
            className="max-w-48"
            required
          >
            {(control) => (
              <Input
                {...control}
                value={birthText}
                inputMode="numeric"
                placeholder={birthChoice === 'date' ? 'DD-MM-YYYY' : undefined}
                autoComplete="off"
                maxLength={10}
                onChange={(event) => {
                  setBirthText(event.target.value);
                }}
              />
            )}
          </Field>
          {birthChoice === 'age' ? (
            <Field id={`${id}-age-unit`} label={t('register.ageUnit')} className="max-w-36">
              {(control) => (
                <Select
                  {...control}
                  value={ageUnit}
                  onChange={(event) => {
                    setAgeUnit(event.target.value as AgeInputUnit);
                  }}
                >
                  {Object.values(AgeInputUnit).map((unit) => (
                    <option key={unit} value={unit}>
                      {t(`register.ageUnits.${unit}`)}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
          ) : null}
        </div>
      )}
      <Field
        id={`${id}-reason`}
        label={t('correction.reason')}
        hint={t('correction.reasonHint')}
        error={problem?.field === 'reason' ? problem.message : undefined}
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
        <Button type="submit" disabled={correct.isPending}>
          {correct.isPending ? t('correction.submitting') : t('correction.submit')}
        </Button>
        <Button
          variant="secondary"
          disabled={correct.isPending}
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
