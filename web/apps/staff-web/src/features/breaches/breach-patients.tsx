import { newIdempotencyKey } from '@labos/api-client';
import {
  type Breach,
  type PatientSelection,
  PatientSelectionMethod,
  type PatientsAdded,
  useRecordBreachPatientsToldOtherwise,
  useTellBreachPatients,
} from '@labos/api-client/consent';
import { formatDateTime, formatNumber, parseDate } from '@labos/i18n';
import { Alert, Button, Card, CardContent, CardHeader, ChoiceGroup, Field, Input, Textarea } from '@labos/ui';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { useBreachChanged } from './breach-cache';
import { PATIENT_NUMBER, patientNumbers } from './format';

const MAX_NUMBERS = 5000;
const MAX_HOW = 2000;

type SelectionProblems = Partial<Record<'registeredFrom' | 'registeredUntil' | 'numbers', string>>;

/**
 * The incident's affected patients (REQ-CONS-009, ADR-034): how many are on its list and how they
 * stand, and choosing more, by the days they registered or by number. Each is sent a message with a
 * link to the notice on their privacy page; those a message can't reach the lab tells another way,
 * and records it here. A drill counts them and tells none.
 */
export function BreachPatients({ breach }: { breach: Breach }) {
  const { t } = useTranslation('consent');
  const clock = useLabClock();
  const titleId = useId();
  const patients = breach.patients;
  const canTell = breach.closure === undefined && breach.assessment?.personalData === true;
  return (
    <Card aria-labelledby={titleId}>
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('breaches.patients.title')}
        </h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {patients.total === 0 ? (
          <p className="text-muted-foreground">{t('breaches.patients.none')}</p>
        ) : (
          <dl className="grid w-fit grid-cols-[auto_auto] gap-x-6 gap-y-1">
            {(['told', 'toldOtherwise', 'waiting', 'unreachable', 'held'] as const)
              .filter((status) => status === 'told' || patients[status] > 0)
              .map((status) => (
                <div key={status} className="contents">
                  <dt>{t(`breaches.patients.counts.${status}`)}</dt>
                  <dd className="text-right tabular-nums">{formatNumber(patients[status])}</dd>
                </div>
              ))}
          </dl>
        )}
        {patients.firstAddedAt === undefined ? null : (
          <p className="text-sm text-muted-foreground">
            {t('breaches.patients.fixed', { date: formatDateTime(patients.firstAddedAt, clock) })}
          </p>
        )}
        {breach.drill ? <Alert tone="info">{t('breaches.patients.drill')}</Alert> : null}
        {breach.closure === undefined && patients.unreachable > 0 ? <ToldOtherwiseForm breach={breach} /> : null}
        {canTell ? (
          <TellForm breach={breach} />
        ) : breach.closure === undefined ? (
          <p className="text-muted-foreground">
            {breach.assessment === undefined ? t('breaches.patients.notAssessed') : t('breaches.patients.notPersonal')}
          </p>
        ) : null}
      </CardContent>
    </Card>
  );
}

/** Records that the lab told the patients a message can't reach another way, and how. */
function ToldOtherwiseForm({ breach }: { breach: Breach }) {
  const { t } = useTranslation('consent');
  const changed = useBreachChanged();
  const [how, setHow] = useState('');
  const [problem, setProblem] = useState<string>();
  const howInput = useRef<HTMLTextAreaElement>(null);
  const record = useRecordBreachPatientsToldOtherwise({
    mutation: {
      onSuccess: (updated) => {
        changed(updated);
        setHow('');
      },
    },
  });
  return (
    <form
      noValidate
      className="flex max-w-2xl flex-col gap-3 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        if (how.trim() === '') {
          setProblem(t('breaches.patients.otherwise.howRequired'));
          howInput.current?.focus();
          return;
        }
        setProblem(undefined);
        record.mutate({ breachId: breach.id, data: { how: how.trim() } });
      }}
    >
      <p>{t('breaches.patients.otherwise.explain', { count: breach.patients.unreachable })}</p>
      <Field
        id="told-otherwise-how"
        label={t('breaches.patients.otherwise.how')}
        hint={t('breaches.patients.otherwise.howHint')}
        error={problem}
      >
        {(control) => (
          <Textarea
            {...control}
            ref={howInput}
            rows={2}
            maxLength={MAX_HOW}
            value={how}
            onChange={(event) => {
              setHow(event.target.value);
            }}
          />
        )}
      </Field>
      {record.error === null ? null : <ProblemAlert problem={record.error} />}
      <Button type="submit" variant="secondary" className="w-fit" disabled={record.isPending}>
        {record.isPending ? t('breaches.patients.otherwise.recording') : t('breaches.patients.otherwise.record')}
      </Button>
    </form>
  );
}

function TellForm({ breach }: { breach: Breach }) {
  const { t } = useTranslation('consent');
  const changed = useBreachChanged();
  const [method, setMethod] = useState<PatientSelectionMethod>(PatientSelectionMethod.registered);
  const [from, setFrom] = useState('');
  const [until, setUntil] = useState('');
  const [numbers, setNumbers] = useState('');
  const [problems, setProblems] = useState<SelectionProblems>({});
  const [added, setAdded] = useState<PatientsAdded>();
  const attempt = useRef<{ body: string; key: string }>(undefined);
  const fromInput = useRef<HTMLInputElement>(null);
  const untilInput = useRef<HTMLInputElement>(null);
  const numbersInput = useRef<HTMLTextAreaElement>(null);
  const tell = useTellBreachPatients({
    mutation: {
      onSuccess: (result) => {
        setAdded(result);
        changed(result.breach);
      },
    },
  });

  const submit = () => {
    setAdded(undefined);
    const fromDate = parseDate(from);
    const untilDate = parseDate(until);
    const listed = patientNumbers(numbers);
    const found: SelectionProblems =
      method === PatientSelectionMethod.registered
        ? {
            ...(from.trim() !== '' && fromDate === undefined
              ? { registeredFrom: t('breaches.patients.dateInvalid') }
              : {}),
            ...(until.trim() !== '' && untilDate === undefined
              ? { registeredUntil: t('breaches.patients.dateInvalid') }
              : fromDate !== undefined && untilDate !== undefined && untilDate < fromDate
                ? { registeredUntil: t('breaches.patients.untilBeforeFrom') }
                : {}),
          }
        : listed.length === 0
          ? { numbers: t('breaches.patients.numbersRequired') }
          : listed.some((number) => !PATIENT_NUMBER.test(number))
            ? {
                numbers: t('breaches.patients.numbersInvalid', {
                  numbers: listed.filter((n) => !PATIENT_NUMBER.test(n)).join(', '),
                }),
              }
            : listed.length > MAX_NUMBERS
              ? { numbers: t('breaches.patients.numbersTooMany', { max: formatNumber(MAX_NUMBERS) }) }
              : {};
    setProblems(found);
    const inputs: [keyof SelectionProblems, { current: HTMLElement | null }][] = [
      ['registeredFrom', fromInput],
      ['registeredUntil', untilInput],
      ['numbers', numbersInput],
    ];
    const first = inputs.find(([field]) => found[field] !== undefined);
    if (first !== undefined) {
      first[1].current?.focus();
      return;
    }
    const data: PatientSelection =
      method === PatientSelectionMethod.registered
        ? {
            method,
            ...(fromDate === undefined ? {} : { registeredFrom: fromDate }),
            ...(untilDate === undefined ? {} : { registeredUntil: untilDate }),
          }
        : { method, numbers: listed };
    // The same choice sent again, after a lost reply, adds them once.
    const body = JSON.stringify(data);
    if (attempt.current?.body !== body) attempt.current = { body, key: newIdempotencyKey() };
    tell.mutate({ breachId: breach.id, data, headers: { 'Idempotency-Key': attempt.current.key } });
  };

  return (
    <form
      noValidate
      className="flex max-w-2xl flex-col gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      <ChoiceGroup
        name="method"
        legend={t('breaches.patients.method')}
        choices={Object.values(PatientSelectionMethod).map((value) => ({
          value,
          label: t(`breaches.patients.methods.${value}`),
        }))}
        value={method}
        onChange={setMethod}
      />
      {method === PatientSelectionMethod.registered ? (
        <div className="flex flex-wrap gap-6">
          <Field
            id="registeredFrom"
            label={t('breaches.patients.registeredFrom')}
            hint={t('breaches.patients.dateHint')}
            error={problems.registeredFrom}
          >
            {(control) => (
              <Input
                {...control}
                ref={fromInput}
                inputMode="numeric"
                className="max-w-40"
                value={from}
                onChange={(event) => {
                  setFrom(event.target.value);
                }}
              />
            )}
          </Field>
          <Field
            id="registeredUntil"
            label={t('breaches.patients.registeredUntil')}
            hint={t('breaches.patients.dateHint')}
            error={problems.registeredUntil}
          >
            {(control) => (
              <Input
                {...control}
                ref={untilInput}
                inputMode="numeric"
                className="max-w-40"
                value={until}
                onChange={(event) => {
                  setUntil(event.target.value);
                }}
              />
            )}
          </Field>
        </div>
      ) : (
        <Field
          id="numbers"
          label={t('breaches.patients.numbers')}
          hint={t('breaches.patients.numbersHint')}
          error={problems.numbers}
          required
        >
          {(control) => (
            <Textarea
              {...control}
              ref={numbersInput}
              rows={5}
              value={numbers}
              onChange={(event) => {
                setNumbers(event.target.value);
              }}
            />
          )}
        </Field>
      )}
      {tell.error === null ? null : <ProblemAlert problem={tell.error} />}
      {added === undefined ? null : (
        <Alert tone="success" className="flex flex-col gap-1">
          <p>{t('breaches.patients.added', { count: added.added })}</p>
          {added.alreadyIncluded === 0 ? null : (
            <p>{t('breaches.patients.alreadyIncluded', { count: added.alreadyIncluded })}</p>
          )}
          {added.unknownNumbers.length === 0 ? null : (
            <p>{t('breaches.patients.unknown', { numbers: added.unknownNumbers.join(', ') })}</p>
          )}
        </Alert>
      )}
      <Button type="submit" className="w-fit" disabled={tell.isPending}>
        {tell.isPending ? t('breaches.patients.adding') : t('breaches.patients.add')}
      </Button>
    </form>
  );
}
