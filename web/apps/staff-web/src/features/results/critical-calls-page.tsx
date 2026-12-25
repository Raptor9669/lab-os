import { newIdempotencyKey } from '@labos/api-client';
import { useOutcome } from '@labos/api-client/outcomes';
import {
  type CallRelation,
  type CriticalAlert,
  type CriticalCall,
  type CriticalPolicy,
  getGetCriticalPolicyQueryKey,
  getListCriticalAlertsQueryKey,
  useGetCriticalPolicy,
  useListCriticalAlerts,
  useLogCriticalCall,
  useSetCriticalPolicy,
} from '@labos/api-client/results';
import { formatDateTime, formatUnit } from '@labos/i18n';
import {
  Alert,
  Badge,
  Button,
  Card,
  CardContent,
  CardHeader,
  ChoiceGroup,
  Field,
  Input,
  Select,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
  Textarea,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { RESULTS_FEATURE, ResultPermissions } from './permissions';
import { FLAG_TONES } from './result-format';

/** How often the board looks for new alerts and for alerts gone past their time. */
const REFRESH_MS = 30_000;
const RELATIONS: readonly CallRelation[] = ['doctor', 'patient', 'relative', 'other'];
/** A number as the server takes it (server: CallDetails): digits, spaces and hyphens, perhaps after a +. */
const PHONE = /^\+?[0-9][0-9 -]{2,19}$/;
const CALL_INVALID = 'RESULTS_CRITICAL_CALL_INVALID';

/**
 * The critical-calls board (REQ-RSLT-009, REQ-RSLT-010, ADR-068): every open alert, overdue ones
 * first and marked, each with its calls and the form to log another; the alerts closed this week;
 * and the lab's call time, which the lab admin sets.
 */
export function CriticalCallsPage() {
  const { t } = useTranslation('results');
  useDocumentTitle(t('critical.title'));
  return (
    <ScreenAccess feature={RESULTS_FEATURE} permission={ResultPermissions.view}>
      <div className="flex max-w-5xl flex-col gap-6">
        <OpenAlerts />
        <ClosedAlerts />
      </div>
    </ScreenAccess>
  );
}

function OpenAlerts() {
  const { t } = useTranslation(['results', 'common']);
  const list = useListCriticalAlerts({ status: 'open' }, { query: { refetchInterval: REFRESH_MS } });
  const [done, setDone] = useOutcome();
  // Overdue first, then the soonest due: the server lists them soonest due first.
  const alerts = [...(list.data?.items ?? [])].sort(
    (a, b) => Number(b.status === 'overdue') - Number(a.status === 'overdue'),
  );
  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('critical.title')}</h1>
        <p className="max-w-prose text-muted-foreground">{t('critical.intro')}</p>
        <CallTime />
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {list.isError ? (
          <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : alerts.length === 0 ? (
          <p className="text-muted-foreground">{t('critical.open.empty')}</p>
        ) : (
          alerts.map((alert) => <OpenAlert key={alert.id} alert={alert} onLogged={setDone} />)
        )}
      </CardContent>
    </Card>
  );
}

/** The lab's call time and escalation contact (ADR-068, ADR-088), and for the lab admin the form to change them. */
function CallTime() {
  const { t } = useTranslation(['results', 'common']);
  const canManage = useCan(ResultPermissions.manageCriticalPolicy);
  const policy = useGetCriticalPolicy();
  const [editing, setEditing] = useState(false);
  if (policy.data === undefined) return null;
  const current = policy.data;
  if (editing) {
    return (
      <CallTimeForm
        policy={current}
        onDone={() => {
          setEditing(false);
        }}
      />
    );
  }
  return (
    <div className="flex flex-wrap items-center gap-3">
      <p className="flex flex-col">
        <span>{t('critical.callTime', { count: current.callWithinMinutes })}</span>
        {current.escalation === undefined ? (
          // No one hears of an overdue alert: said as a warning, so the lab sets a contact.
          <span role="status" className="text-sm font-medium text-warning">
            {t('critical.policy.noEscalation')}
          </span>
        ) : (
          <span className="text-sm text-muted-foreground">
            {t('critical.policy.escalatesTo', { name: current.escalation.name })}{' '}
            {current.secondEscalation === undefined
              ? null
              : t('critical.policy.thenTo', { name: current.secondEscalation.name })}
          </span>
        )}
      </p>
      {canManage ? (
        <Button
          size="sm"
          variant="secondary"
          onClick={() => {
            setEditing(true);
          }}
        >
          {t('critical.policy.change')}
        </Button>
      ) : null}
    </div>
  );
}

/** Indian mobile numbers, as the server accepts them. */
const MOBILE = /^[6-9]\d{9}$/;
/** As long as the server keeps a contact's name. */
const CONTACT_NAME_MAX = 100;

interface CallTimeFormProps {
  policy: CriticalPolicy;
  onDone: () => void;
}

interface ContactFields {
  name: string;
  mobile: string;
}

const contactOf = (contact: CriticalPolicy['escalation']): ContactFields => ({
  name: contact?.name ?? '',
  mobile: contact?.mobile ?? '',
});

/**
 * Changes the call time, and names the escalation contact and a second one, or neither (ADR-088, ADR-146):
 * each with both fields or none, and a second only after a first.
 */
function CallTimeForm({ policy, onDone }: CallTimeFormProps) {
  const { t } = useTranslation(['results', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [minutes, setMinutes] = useState(String(policy.callWithinMinutes));
  const [first, setFirst] = useState(() => contactOf(policy.escalation));
  const [second, setSecond] = useState(() => contactOf(policy.secondEscalation));
  const [checked, setChecked] = useState(false);
  const save = useSetCriticalPolicy({
    mutation: {
      onSuccess: (saved) => {
        queryClient.setQueryData(getGetCriticalPolicyQueryKey(), saved);
        onDone();
      },
    },
  });
  const typed = minutes.trim();
  const minutesValid = /^\d{1,3}$/.test(typed) && Number(typed) >= 5 && Number(typed) <= 240;
  const problemsOf = (contact: ContactFields, field: 'escalation' | 'secondEscalation') => {
    const name = contact.name.trim();
    const mobile = contact.mobile.trim();
    const refused = (part: 'name' | 'mobile') => save.error?.errorFor(`${field}.${part}`) !== undefined;
    const nameMissing = name === '' && mobile !== '';
    const mobileInvalid = mobile === '' ? name !== '' : !MOBILE.test(mobile);
    return {
      name: nameMissing || refused('name') ? t('critical.policy.nameRequired') : undefined,
      mobile: mobileInvalid || refused('mobile') ? t('critical.policy.mobileInvalid') : undefined,
    };
  };
  const firstProblems = problemsOf(first, 'escalation');
  const secondProblems = problemsOf(second, 'secondEscalation');
  const secondNamed = second.name.trim() !== '' || second.mobile.trim() !== '';
  if (secondNamed && first.name.trim() === '') firstProblems.name = t('critical.policy.firstRequired');
  if (secondNamed && second.mobile.trim() === first.mobile.trim()) {
    secondProblems.mobile = t('critical.policy.secondDuplicate');
  }
  const valid =
    minutesValid &&
    [firstProblems, secondProblems].every(({ name, mobile }) => name === undefined && mobile === undefined);
  const shown = checked || save.error !== null;
  const contact = ({ name, mobile }: ContactFields) =>
    name.trim() === '' ? undefined : { name: name.trim(), mobile: mobile.trim() };
  return (
    <form
      noValidate
      aria-label={t('critical.policy.title')}
      className="flex flex-col gap-3 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        setChecked(true);
        save.reset();
        if (!valid) return;
        save.mutate({
          data: { callWithinMinutes: Number(typed), escalation: contact(first), secondEscalation: contact(second) },
        });
      }}
    >
      {save.error === null || save.error.errors.length > 0 ? null : <ProblemAlert problem={save.error} />}
      <Field
        id={`${id}-minutes`}
        label={t('critical.policy.minutes')}
        hint={t('critical.policy.hint')}
        error={shown && !minutesValid ? t('critical.policy.invalid') : undefined}
        className="w-56"
      >
        {(control) => (
          <Input
            {...control}
            value={minutes}
            inputMode="numeric"
            maxLength={3}
            onChange={(event) => {
              setMinutes(event.target.value);
            }}
          />
        )}
      </Field>
      <ContactFieldset
        legend={t('critical.policy.escalation')}
        hint={t('critical.policy.escalationHint')}
        contact={first}
        problems={shown ? firstProblems : {}}
        onChange={setFirst}
      />
      <ContactFieldset
        legend={t('critical.policy.secondEscalation')}
        hint={t('critical.policy.secondEscalationHint')}
        contact={second}
        problems={shown ? secondProblems : {}}
        onChange={setSecond}
      />
      <div className="flex gap-2">
        <Button type="submit" disabled={save.isPending}>
          {t('critical.policy.save')}
        </Button>
        <Button variant="secondary" disabled={save.isPending} onClick={onDone}>
          {t('critical.policy.cancel')}
        </Button>
      </div>
    </form>
  );
}

interface ContactFieldsetProps {
  legend: string;
  hint: string;
  contact: ContactFields;
  problems: { name?: string | undefined; mobile?: string | undefined };
  onChange: (contact: ContactFields) => void;
}

function ContactFieldset({ legend, hint, contact, problems, onChange }: ContactFieldsetProps) {
  const { t } = useTranslation('results');
  const id = useId();
  return (
    <fieldset className="flex flex-col gap-3">
      <legend className="font-medium">{legend}</legend>
      <p className="max-w-prose text-sm text-muted-foreground">{hint}</p>
      <div className="flex flex-wrap gap-3">
        <Field id={`${id}-name`} label={t('critical.policy.contactName')} error={problems.name} className="w-64">
          {(control) => (
            <Input
              {...control}
              value={contact.name}
              maxLength={CONTACT_NAME_MAX}
              autoComplete="off"
              onChange={(event) => {
                onChange({ ...contact, name: event.target.value });
              }}
            />
          )}
        </Field>
        <Field id={`${id}-mobile`} label={t('critical.policy.contactMobile')} error={problems.mobile} className="w-56">
          {(control) => (
            <Input
              {...control}
              value={contact.mobile}
              inputMode="numeric"
              maxLength={10}
              autoComplete="off"
              onChange={(event) => {
                onChange({ ...contact, mobile: event.target.value });
              }}
            />
          )}
        </Field>
      </div>
    </fieldset>
  );
}

/** What became of an overdue alert's messages, and a warning when none of them got through (REQ-RSLT-036). */
function Escalations({ alert }: { alert: CriticalAlert }) {
  const { t } = useTranslation('results');
  const clock = useLabClock();
  if (alert.escalations.length === 0) return null;
  return (
    <>
      <ul className="flex flex-col gap-1 text-sm text-muted-foreground">
        {alert.escalations.map(({ contact, sentAt, failedAt }) => (
          <li key={contact}>
            {failedAt === undefined
              ? t(`critical.alert.escalatedTo.${contact}`, { when: formatDateTime(sentAt, clock) })
              : t(`critical.alert.escalationFailed.${contact}`, { when: formatDateTime(failedAt, clock) })}
          </li>
        ))}
      </ul>
      {alert.escalations.every(({ failedAt }) => failedAt !== undefined) ? (
        <Alert tone="danger">{t('critical.alert.nobodyTold')}</Alert>
      ) : null}
    </>
  );
}

/** Whom to phone first: the doctor who referred the patient, with the number the lab has. */
function Doctor({ alert: { doctor } }: { alert: CriticalAlert }) {
  const { t } = useTranslation('results');
  if (doctor === undefined) return null;
  return (
    <p>
      {doctor.mobile === undefined
        ? t('critical.alert.doctorNoMobile', { name: doctor.fullName })
        : t('critical.alert.doctor', { name: doctor.fullName, mobile: doctor.mobile })}
    </p>
  );
}

interface OpenAlertProps {
  alert: CriticalAlert;
  onLogged: (message: string) => void;
}

/** One open alert: whose test, its critical values, when it is due, its calls so far, and the form to log one. */
function OpenAlert({ alert, onLogged }: OpenAlertProps) {
  const { t } = useTranslation('results');
  const id = useId();
  const clock = useLabClock();
  const canLog = useCan(ResultPermissions.logCriticalCall);
  const [logging, setLogging] = useState(false);
  const overdue = alert.status === 'overdue';
  return (
    <section
      aria-labelledby={`${id}-title`}
      className={`flex flex-col gap-3 rounded-lg border p-4 ${overdue ? 'border-danger' : 'border-border'}`}
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 id={`${id}-title`} className="font-medium">
          {t('critical.alert.title', { patient: alert.test.patientName, test: alert.test.testName })}
        </h2>
        <Badge tone={overdue ? 'danger' : 'warning'}>{t(`critical.status.${alert.status}`)}</Badge>
      </div>
      <p className="text-sm text-muted-foreground">
        {t('critical.alert.details', {
          visit: alert.test.visitNumber,
          patientNumber: alert.test.patientNumber,
          sampleId: alert.test.sampleId,
        })}{' '}
        <Link to="/results/$testResultId" params={{ testResultId: alert.test.id }} className="text-primary underline">
          {t('critical.alert.open')}
        </Link>
      </p>
      {alert.callBack === undefined ? (
        <CriticalValues alert={alert} />
      ) : (
        <>
          <Alert tone="warning">{t('critical.alert.callBack')}</Alert>
          <Calls label={t('critical.alert.earlierCalls')} calls={alert.callBack.calls} />
        </>
      )}
      <p className={overdue ? 'font-medium text-danger' : undefined}>
        {t(overdue ? 'critical.alert.overdueSince' : 'critical.alert.due', {
          due: formatDateTime(alert.dueAt, clock),
          opened: formatDateTime(alert.openedAt, clock),
        })}
      </p>
      <Escalations alert={alert} />
      <Doctor alert={alert} />
      <Calls label={t('critical.alert.calls')} calls={alert.calls} />
      {!canLog ? null : logging ? (
        <CallForm
          alert={alert}
          onLogged={(reached) => {
            setLogging(false);
            onLogged(
              t(reached ? 'critical.call.closed' : 'critical.call.logged', {
                patient: alert.test.patientName,
                test: alert.test.testName,
              }),
            );
          }}
          onCancel={() => {
            setLogging(false);
          }}
        />
      ) : (
        <Button
          size="sm"
          className="w-fit"
          aria-label={t('critical.call.startLabel', { patient: alert.test.patientName, test: alert.test.testName })}
          onClick={() => {
            setLogging(true);
          }}
        >
          {t('critical.call.start')}
        </Button>
      )}
    </section>
  );
}

function CriticalValues({ alert }: { alert: CriticalAlert }) {
  const { t } = useTranslation('results');
  if (alert.test.sensitive) return <p className="text-muted-foreground">{t('critical.alert.sensitive')}</p>;
  if (alert.criticalValues.length === 0) return <p className="text-muted-foreground">{t('critical.alert.noValues')}</p>;
  return (
    <ul aria-label={t('critical.alert.values')} className="flex flex-col gap-1">
      {alert.criticalValues.map((value) => (
        <li key={value.parameterCode} className="flex flex-wrap items-center gap-2">
          <span>{value.parameterName}</span>{' '}
          <span className="font-semibold tabular-nums">
            {value.unit === undefined ? value.reportedValue : `${value.reportedValue} ${formatUnit(value.unit)}`}
          </span>{' '}
          {value.printed === undefined ? null : (
            <span className="text-sm text-muted-foreground">
              {t('printed', { value: value.printed.value, unit: value.printed.unit })}{' '}
            </span>
          )}
          <Badge tone={FLAG_TONES[value.flag]}>{t(`flags.${value.flag}`)}</Badge>
        </li>
      ))}
    </ul>
  );
}

/** Calls about an alert, in the order made: whom, when, and what they read back. */
function Calls({ label, calls }: { label: string; calls: CriticalCall[] }) {
  const { t } = useTranslation('results');
  const clock = useLabClock();
  if (calls.length === 0) return null;
  return (
    <ol aria-label={label} className="flex flex-col gap-1 text-sm">
      {calls.map((call) => (
        <li key={call.id}>
          {t(call.reached ? 'critical.call.reachedLine' : 'critical.call.notReachedLine', {
            person: call.person,
            relation: t(`critical.relations.${call.relation}`),
            phone: call.phone,
            when: formatDateTime(call.calledAt, clock),
          })}
          {call.readBack === undefined ? null : (
            <span className="block text-muted-foreground">
              {t('critical.call.readBackLine', { readBack: call.readBack })}
            </span>
          )}
        </li>
      ))}
    </ol>
  );
}

interface CallFormProps {
  alert: CriticalAlert;
  onLogged: (reached: boolean) => void;
  onCancel: () => void;
}

type Reached = 'yes' | 'no';
type CallField = 'person' | 'phone' | 'readBack' | 'note';

/** Logs a call (REQ-RSLT-010): whom, as what, the number, whether they were reached, and their read-back. */
function CallForm({ alert, onLogged, onCancel }: CallFormProps) {
  const { t } = useTranslation(['results', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [key] = useState(newIdempotencyKey);
  const [person, setPerson] = useState('');
  const [relation, setRelation] = useState<CallRelation>('doctor');
  const [phone, setPhone] = useState('');
  const [reached, setReached] = useState<Reached>('yes');
  const [readBack, setReadBack] = useState('');
  const [note, setNote] = useState('');
  const [problems, setProblems] = useState<Partial<Record<CallField, string>>>({});
  const log = useLogCriticalCall({
    mutation: {
      onSuccess: (saved) => {
        void queryClient.invalidateQueries({ queryKey: getListCriticalAlertsQueryKey({ status: 'open' }) });
        void queryClient.invalidateQueries({ queryKey: getListCriticalAlertsQueryKey({ status: 'closed' }) });
        onLogged(saved.status === 'called');
      },
      onError: (problem) => {
        if (problem.code !== CALL_INVALID) return;
        const found: Partial<Record<CallField, string>> = {};
        for (const field of ['person', 'phone', 'readBack', 'note'] as const) {
          const code = problem.errorFor(field);
          if (code !== undefined)
            found[field] = t(
              code === 'Required' ? `critical.call.problems.${field}Required` : `critical.call.problems.${field}Format`,
            );
        }
        setProblems(found);
      },
    },
  });
  const shown = log.error !== null && log.error.code !== CALL_INVALID ? log.error : undefined;

  return (
    <form
      noValidate
      aria-label={t('critical.call.title', { patient: alert.test.patientName, test: alert.test.testName })}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const found: Partial<Record<CallField, string>> = {};
        if (person.trim() === '') found.person = t('critical.call.problems.personRequired');
        if (!PHONE.test(phone.trim())) found.phone = t('critical.call.problems.phoneFormat');
        if (reached === 'yes' && readBack.trim() === '') found.readBack = t('critical.call.problems.readBackRequired');
        setProblems(found);
        if (Object.keys(found).length > 0) return;
        const kept = note.trim();
        log.mutate({
          alertId: alert.id,
          data: {
            person: person.trim(),
            relation,
            phone: phone.trim(),
            reached: reached === 'yes',
            ...(reached === 'yes' ? { readBack: readBack.trim() } : {}),
            ...(kept === '' ? {} : { note: kept }),
          },
          headers: { 'Idempotency-Key': key },
        });
      }}
    >
      {shown === undefined ? null : <ProblemAlert problem={shown} />}
      <div className="flex flex-wrap gap-4">
        <Field id={`${id}-person`} label={t('critical.call.person')} error={problems.person} className="w-64" required>
          {(control) => (
            <Input
              {...control}
              value={person}
              maxLength={100}
              autoComplete="off"
              onChange={(event) => {
                setPerson(event.target.value);
              }}
            />
          )}
        </Field>
        <Field id={`${id}-relation`} label={t('critical.call.relation')} className="w-48" required>
          {(control) => (
            <Select
              {...control}
              value={relation}
              onChange={(event) => {
                setRelation(event.target.value as CallRelation);
              }}
            >
              {RELATIONS.map((each) => (
                <option key={each} value={each}>
                  {t(`critical.relations.${each}`)}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <Field id={`${id}-phone`} label={t('critical.call.phone')} error={problems.phone} className="w-56" required>
          {(control) => (
            <Input
              {...control}
              value={phone}
              type="tel"
              maxLength={20}
              autoComplete="off"
              onChange={(event) => {
                setPhone(event.target.value);
              }}
            />
          )}
        </Field>
      </div>
      <ChoiceGroup<Reached>
        name={`${id}-reached`}
        legend={t('critical.call.reached')}
        choices={[
          { value: 'yes', label: t('critical.call.reachedYes') },
          { value: 'no', label: t('critical.call.reachedNo') },
        ]}
        value={reached}
        onChange={setReached}
      />
      {reached === 'yes' ? (
        <Field
          id={`${id}-read-back`}
          label={t('critical.call.readBack')}
          hint={t('critical.call.readBackHint')}
          error={problems.readBack}
          required
        >
          {(control) => (
            <Textarea
              {...control}
              value={readBack}
              rows={2}
              maxLength={500}
              onChange={(event) => {
                setReadBack(event.target.value);
              }}
            />
          )}
        </Field>
      ) : null}
      <Field id={`${id}-note`} label={t('critical.call.note')} error={problems.note}>
        {(control) => (
          <Input
            {...control}
            value={note}
            maxLength={500}
            onChange={(event) => {
              setNote(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="flex gap-2">
        <Button type="submit" disabled={log.isPending}>
          {log.isPending ? t('critical.call.saving') : t('critical.call.save')}
        </Button>
        <Button variant="secondary" disabled={log.isPending} onClick={onCancel}>
          {t('critical.call.cancel')}
        </Button>
      </div>
    </form>
  );
}

/** The alerts closed in the last 7 days, latest first: called, with whom was told, or replaced. */
function ClosedAlerts() {
  const { t } = useTranslation(['results', 'common']);
  const id = useId();
  const clock = useLabClock();
  const list = useListCriticalAlerts({ status: 'closed' });
  return (
    <Card aria-labelledby={`${id}-title`}>
      <CardHeader>
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('critical.closed.title')}
        </h2>
      </CardHeader>
      <CardContent>
        {list.isError ? (
          <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : list.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('critical.closed.empty')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('critical.closed.patient')}</TableHeader>
                <TableHeader>{t('critical.closed.test')}</TableHeader>
                <TableHeader>{t('critical.closed.closedAt')}</TableHeader>
                <TableHeader>{t('critical.closed.outcome')}</TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {list.data.items.map((alert) => {
                const told = alert.calls.find((call) => call.reached);
                return (
                  <TableRow key={alert.id}>
                    <TableCell>
                      {alert.test.patientName}{' '}
                      <span className="text-sm text-muted-foreground">{alert.test.visitNumber}</span>
                    </TableCell>
                    <TableCell>{alert.test.testName}</TableCell>
                    <TableCell className="tabular-nums">
                      {alert.closedAt === undefined ? '—' : formatDateTime(alert.closedAt, clock)}
                    </TableCell>
                    <TableCell>
                      {told === undefined
                        ? t(`critical.status.${alert.status}`)
                        : t(alert.callBack === undefined ? 'critical.closed.told' : 'critical.closed.calledBack', {
                            person: told.person,
                            relation: t(`critical.relations.${told.relation}`),
                          })}
                    </TableCell>
                  </TableRow>
                );
              })}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  );
}
