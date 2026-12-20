import {
  type Breach,
  type BreachEvent,
  type BreachObligation,
  useAddBreachNote,
  useCloseBreach,
  useGetBreach,
  useRecordBoardExtension,
  useRecordBreachNotification,
} from '@labos/api-client/consent';
import { formatDateTime, formatDateTimeInput, parseDateTime } from '@labos/i18n';
import { Alert, Badge, Button, Card, CardContent, CardHeader, ChoiceGroup, Field, Input, Textarea } from '@labos/ui';
import { Link, useParams } from '@tanstack/react-router';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { ConsentPermissions } from '../privacy-notice/permissions';
import { AssessmentForm } from './assessment-form';
import { useBreachChanged } from './breach-cache';
import { BreachNotices } from './breach-notices';
import { BreachPatients } from './breach-patients';
import { obligationTones, outstanding, RECORDED_OUTSIDE, type RecordedOutside } from './format';
import { TimeField, timeProblem } from './time-field';

const MAX_REFERENCE = 200;
const MAX_NOTE = 2000;

export function BreachPage() {
  const { breachId } = useParams({ from: '/breaches/$breachId' });
  return (
    <ScreenAccess permission={ConsentPermissions.manageBreaches}>
      <Incident breachId={breachId} />
    </ScreenAccess>
  );
}

/**
 * One incident on the breach register, for the lab admin to work through (guide §19, 1a.4; ADR-034):
 * what happened, the assessment, each duty and its time limit, the notices, the patients, the
 * timeline, and closing it once every duty is done.
 */
function Incident({ breachId }: { breachId: string }) {
  const { t } = useTranslation(['consent', 'common']);
  const clock = useLabClock();
  const breach = useGetBreach(breachId);
  const heading = useRef<HTMLHeadingElement>(null);
  const focused = useRef(false);
  useDocumentTitle(breach.data?.summary ?? t('common:status.loading'));

  // Lands keyboard and screen reader users on the incident once it first shows, not on every change to it.
  useEffect(() => {
    if (breach.data === undefined || focused.current) return;
    focused.current = true;
    heading.current?.focus();
  }, [breach.data]);

  return (
    <div className="flex flex-col gap-6">
      {breach.isError ? (
        <ProblemAlert problem={breach.error} />
      ) : breach.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : (
        <>
          <header className="flex flex-col gap-2">
            <h1 ref={heading} tabIndex={-1} className="text-xl font-semibold outline-none">
              {breach.data.summary}
            </h1>
            <p className="flex flex-wrap items-baseline gap-x-3 gap-y-1 text-sm text-muted-foreground">
              <span>{t('breaches.incident.aware', { date: formatDateTime(breach.data.awareAt, clock) })}</span>
              <span>{t('breaches.incident.reported', { date: formatDateTime(breach.data.reportedAt, clock) })}</span>
              {breach.data.drill ? <Badge tone="info">{t('breaches.drill')}</Badge> : null}
              {breach.data.closure === undefined ? null : (
                <Badge>{t('breaches.closedOn', { date: formatDateTime(breach.data.closure.closedAt, clock) })}</Badge>
              )}
            </p>
          </header>
          <Details breach={breach.data} />
          <Duties breach={breach.data} />
          <AssessmentForm key={breach.data.id} breach={breach.data} />
          <BreachNotices breach={breach.data} />
          <BreachPatients breach={breach.data} />
          <Timeline breach={breach.data} />
          <Closing breach={breach.data} />
        </>
      )}
      <Button asChild variant="ghost" className="w-fit">
        <Link to="/breaches">{t('breaches.incident.back')}</Link>
      </Button>
    </div>
  );
}

function Details({ breach }: { breach: Breach }) {
  const { t } = useTranslation('consent');
  const clock = useLabClock();
  const titleId = useId();
  const from = breach.occurredFrom === undefined ? undefined : formatDateTime(breach.occurredFrom, clock);
  const until = breach.occurredUntil === undefined ? undefined : formatDateTime(breach.occurredUntil, clock);
  return (
    <Card aria-labelledby={titleId}>
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('breaches.incident.details')}
        </h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        <p className="whitespace-pre-line">{breach.description}</p>
        <p className="text-sm">
          {from !== undefined && until !== undefined
            ? t('breaches.incident.between', { from, until })
            : from !== undefined
              ? t('breaches.incident.since', { from })
              : until !== undefined
                ? t('breaches.incident.before', { until })
                : t('breaches.incident.whenUnknown')}
        </p>
        {breach.location === undefined ? null : (
          <p className="text-sm">{t('breaches.incident.location', { location: breach.location })}</p>
        )}
      </CardContent>
    </Card>
  );
}

/** Each duty with its time limit and how it stands, and the forms that record CERT-In and the Board told. */
function Duties({ breach }: { breach: Breach }) {
  const { t } = useTranslation('consent');
  const titleId = useId();
  const open = breach.closure === undefined;
  const recordable = breach.obligations.filter(
    (obligation): obligation is BreachObligation & { type: RecordedOutside } =>
      outstanding(obligation) && (RECORDED_OUTSIDE as readonly string[]).includes(obligation.type),
  );
  const report = breach.obligations.find((obligation) => obligation.type === 'board_report');
  return (
    <Card aria-labelledby={titleId}>
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('breaches.duties.title')}
        </h2>
        <p className="text-sm text-muted-foreground">{t('breaches.duties.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-6">
        <ul className="flex flex-col gap-3">
          {breach.obligations.map((obligation) => (
            <Duty key={obligation.type} obligation={obligation} />
          ))}
        </ul>
        {open && recordable.length > 0 ? (
          <RecordDuty breach={breach} recordable={recordable.map((obligation) => obligation.type)} />
        ) : null}
        {open && report !== undefined && outstanding(report) ? <ExtendReport breach={breach} /> : null}
      </CardContent>
    </Card>
  );
}

function Duty({ obligation }: { obligation: BreachObligation }) {
  const { t } = useTranslation('consent');
  const clock = useLabClock();
  return (
    <li className="flex flex-col gap-1 rounded-md bg-muted px-3 py-2">
      <span className="flex flex-wrap items-center gap-2">
        <span className="font-medium">{t(`breaches.obligations.${obligation.type}`)}</span>
        <Badge tone={obligationTones[obligation.status]}>{t(`breaches.status.${obligation.status}`)}</Badge>
      </span>
      <span className="text-sm">
        {obligation.doneAt !== undefined
          ? obligation.reference === undefined
            ? t('breaches.duties.done', { date: formatDateTime(obligation.doneAt, clock) })
            : t('breaches.duties.doneWithReference', {
                date: formatDateTime(obligation.doneAt, clock),
                reference: obligation.reference,
              })
          : obligation.status === 'not_required'
            ? t(`breaches.duties.notRequired.${obligation.type}`)
            : obligation.dueAt === undefined
              ? t(`breaches.duties.withoutDelay.${obligation.type}`)
              : t('breaches.duties.dueAt', { date: formatDateTime(obligation.dueAt, clock) })}
      </span>
    </li>
  );
}

function RecordDuty({ breach, recordable }: { breach: Breach; recordable: RecordedOutside[] }) {
  const { t } = useTranslation('consent');
  const changed = useBreachChanged();
  const [duty, setDuty] = useState<RecordedOutside | undefined>(recordable.length === 1 ? recordable[0] : undefined);
  const [at, setAt] = useState(() => formatDateTimeInput(new Date()));
  const [reference, setReference] = useState('');
  const [problems, setProblems] = useState<{ duty?: string; at?: string }>({});
  const dutyInput = useRef<HTMLInputElement>(null);
  const atInput = useRef<HTMLInputElement>(null);
  const record = useRecordBreachNotification({
    mutation: {
      onSuccess: (updated) => {
        changed(updated);
        setDuty(undefined);
        setReference('');
      },
    },
  });
  const shown = duty !== undefined && recordable.includes(duty) ? duty : undefined;
  // The Board's report is made from the assessment's facts and remedial measures (DPDP Rule 7(2)(b)).
  const reportReady = breach.assessment?.facts !== undefined && breach.assessment.remedial !== undefined;

  const submit = () => {
    const problem = timeProblem(at, new Date(), true);
    const found = {
      ...(shown === undefined ? { duty: t('breaches.duties.dutyRequired') } : {}),
      ...(problem === undefined ? {} : { at: t(`breaches.time.${problem}`) }),
    };
    setProblems(found);
    const instant = parseDateTime(at);
    if (shown === undefined || instant === undefined || found.at !== undefined) {
      (found.duty === undefined ? atInput : dutyInput).current?.focus();
      return;
    }
    record.mutate({
      breachId: breach.id,
      data: { obligation: shown, at: instant, ...(reference.trim() === '' ? {} : { reference: reference.trim() }) },
    });
  };

  return (
    <form
      noValidate
      className="flex max-w-2xl flex-col gap-4 border-t border-border pt-4"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      <h3 className="font-semibold">{t('breaches.duties.recordTitle')}</h3>
      <ChoiceGroup
        name="duty"
        legend={t('breaches.duties.which')}
        choices={recordable.map((value) => ({ value, label: t(`breaches.obligations.${value}`) }))}
        value={shown}
        onChange={setDuty}
        error={problems.duty}
        inputRef={dutyInput}
      />
      {shown === 'board_report' && !reportReady ? (
        <Alert tone="warning">{t('breaches.duties.reportNeeds')}</Alert>
      ) : shown === 'board_intimation' || shown === 'board_report' ? (
        <p className="text-sm text-muted-foreground">{t('breaches.duties.boardNotice')}</p>
      ) : null}
      <TimeField
        id="dutyAt"
        label={t('breaches.duties.at')}
        value={at}
        onChange={setAt}
        error={problems.at}
        required
        inputRef={atInput}
      />
      <Field id="dutyReference" label={t('breaches.duties.reference')} hint={t('breaches.duties.referenceHint')}>
        {(control) => (
          <Input
            {...control}
            maxLength={MAX_REFERENCE}
            value={reference}
            onChange={(event) => {
              setReference(event.target.value);
            }}
          />
        )}
      </Field>
      {record.error === null ? null : <ProblemAlert problem={record.error} />}
      <Button type="submit" className="w-fit" disabled={record.isPending}>
        {record.isPending ? t('breaches.duties.recording') : t('breaches.duties.record')}
      </Button>
    </form>
  );
}

/** The later time the Board allowed for its report, on the lab's written request (DPDP Rule 7(2)(b)). */
function ExtendReport({ breach }: { breach: Breach }) {
  const { t } = useTranslation('consent');
  const clock = useLabClock();
  const changed = useBreachChanged();
  const [until, setUntil] = useState('');
  const [reference, setReference] = useState('');
  const [problems, setProblems] = useState<{ until?: string; reference?: string }>({});
  const untilInput = useRef<HTMLInputElement>(null);
  const referenceInput = useRef<HTMLInputElement>(null);
  const extend = useRecordBoardExtension({ mutation: { onSuccess: changed } });

  const submit = () => {
    const instant = parseDateTime(until);
    const found = {
      ...(until.trim() === ''
        ? { until: t('breaches.time.required') }
        : instant === undefined
          ? { until: t('breaches.time.invalid') }
          : {}),
      ...(reference.trim() === '' ? { reference: t('breaches.extension.referenceRequired') } : {}),
    };
    setProblems(found);
    if (instant === undefined || found.reference !== undefined) {
      (found.until === undefined ? referenceInput : untilInput).current?.focus();
      return;
    }
    extend.mutate({ breachId: breach.id, data: { until: instant, reference: reference.trim() } });
  };

  return (
    <form
      noValidate
      className="flex max-w-2xl flex-col gap-4 border-t border-border pt-4"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      <h3 className="font-semibold">{t('breaches.extension.title')}</h3>
      <p className="text-sm text-muted-foreground">
        {breach.boardExtension === undefined
          ? t('breaches.extension.intro')
          : t('breaches.extension.current', {
              date: formatDateTime(breach.boardExtension.until, clock),
              reference: breach.boardExtension.reference,
            })}
      </p>
      <TimeField
        id="extensionUntil"
        label={t('breaches.extension.until')}
        value={until}
        onChange={setUntil}
        error={problems.until}
        required
        inputRef={untilInput}
      />
      <Field id="extensionReference" label={t('breaches.extension.reference')} error={problems.reference} required>
        {(control) => (
          <Input
            {...control}
            ref={referenceInput}
            maxLength={MAX_REFERENCE}
            value={reference}
            onChange={(event) => {
              setReference(event.target.value);
            }}
          />
        )}
      </Field>
      {extend.error === null ? null : <ProblemAlert problem={extend.error} />}
      <Button type="submit" variant="secondary" className="w-fit" disabled={extend.isPending}>
        {t('breaches.extension.record')}
      </Button>
    </form>
  );
}

/** Everything that happened to the incident, in order, and a note to add to it. */
function Timeline({ breach }: { breach: Breach }) {
  const { t } = useTranslation('consent');
  const titleId = useId();
  const changed = useBreachChanged();
  const [text, setText] = useState('');
  const [problem, setProblem] = useState<string>();
  const noteInput = useRef<HTMLTextAreaElement>(null);
  const note = useAddBreachNote({
    mutation: {
      onSuccess: (updated) => {
        changed(updated);
        setText('');
      },
    },
  });
  return (
    <Card aria-labelledby={titleId}>
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('breaches.timeline.title')}
        </h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <ol className="flex flex-col gap-2">
          {breach.timeline.map((event) => (
            <TimelineEntry
              key={`${event.at}-${event.kind}-${String(event.version ?? event.count ?? '')}`}
              event={event}
            />
          ))}
        </ol>
        {breach.closure === undefined ? (
          <form
            noValidate
            className="flex max-w-2xl flex-col gap-3"
            onSubmit={(event) => {
              event.preventDefault();
              if (text.trim() === '') {
                setProblem(t('breaches.timeline.noteRequired'));
                noteInput.current?.focus();
                return;
              }
              setProblem(undefined);
              note.mutate({ breachId: breach.id, data: { text: text.trim() } });
            }}
          >
            <Field id="note" label={t('breaches.timeline.note')} hint={t('breaches.timeline.noteHint')} error={problem}>
              {(control) => (
                <Textarea
                  {...control}
                  ref={noteInput}
                  rows={3}
                  maxLength={MAX_NOTE}
                  value={text}
                  onChange={(event) => {
                    setText(event.target.value);
                  }}
                />
              )}
            </Field>
            {note.error === null ? null : <ProblemAlert problem={note.error} />}
            <Button type="submit" variant="secondary" className="w-fit" disabled={note.isPending}>
              {t('breaches.timeline.add')}
            </Button>
          </form>
        ) : null}
      </CardContent>
    </Card>
  );
}

function TimelineEntry({ event }: { event: BreachEvent }) {
  const { t } = useTranslation('consent');
  const clock = useLabClock();
  const what = (() => {
    switch (event.kind) {
      case 'assessed':
        return t('breaches.timeline.kinds.assessed', { version: event.version ?? 1 });
      case 'note':
        return event.text ?? '';
      case 'board_extended':
        return t('breaches.timeline.kinds.board_extended', {
          date: event.until === undefined ? '' : formatDateTime(event.until, clock),
        });
      case 'patients_added':
        return t('breaches.timeline.kinds.patients_added', { count: event.count ?? 0 });
      case 'patients_told_otherwise':
        return t('breaches.timeline.kinds.patients_told_otherwise', { count: event.count ?? 0, how: event.text ?? '' });
      case 'reported':
      case 'cert_in_reported':
      case 'board_intimated':
      case 'board_reported':
      case 'closed':
        return t(`breaches.timeline.kinds.${event.kind}`);
    }
  })();
  return (
    <li className="flex flex-col gap-0.5 border-l-2 border-border pl-3">
      <span className="text-sm text-muted-foreground">{formatDateTime(event.at, clock)}</span>
      <span className={event.kind === 'note' ? 'whitespace-pre-line' : undefined}>
        {what}
        {event.reference === undefined ? null : (
          <span className="text-muted-foreground">
            {' '}
            {t('breaches.timeline.reference', { reference: event.reference })}
          </span>
        )}
      </span>
    </li>
  );
}

/** Closing the incident with what the lab learnt, once every duty is done or not needed; or how it was closed. */
function Closing({ breach }: { breach: Breach }) {
  const { t } = useTranslation('consent');
  const clock = useLabClock();
  const titleId = useId();
  const changed = useBreachChanged();
  const [lessons, setLessons] = useState('');
  const [problem, setProblem] = useState<string>();
  const lessonsInput = useRef<HTMLTextAreaElement>(null);
  const close = useCloseBreach({ mutation: { onSuccess: changed } });
  const closure = breach.closure;
  const due = breach.obligations.filter(outstanding);

  return (
    <Card aria-labelledby={titleId}>
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {closure === undefined
            ? t('breaches.closing.title')
            : t('breaches.closedOn', { date: formatDateTime(closure.closedAt, clock) })}
        </h2>
      </CardHeader>
      <CardContent>
        {closure !== undefined ? (
          <div className="flex flex-col gap-2">
            <h3 className="font-medium">{t('breaches.closing.lessons')}</h3>
            <p className="whitespace-pre-line">{closure.lessons}</p>
          </div>
        ) : (
          <form
            noValidate
            className="flex max-w-2xl flex-col gap-4"
            onSubmit={(event) => {
              event.preventDefault();
              if (lessons.trim() === '') {
                setProblem(t('breaches.closing.lessonsRequired'));
                lessonsInput.current?.focus();
                return;
              }
              setProblem(undefined);
              close.mutate({ breachId: breach.id, data: { lessons: lessons.trim() } });
            }}
          >
            {due.length === 0 ? null : (
              <p className="text-muted-foreground">
                {t('breaches.closing.outstanding', {
                  duties: due.map((obligation) => t(`breaches.obligations.${obligation.type}`)).join(', '),
                })}
              </p>
            )}
            <Field
              id="lessons"
              label={t('breaches.closing.lessons')}
              hint={t('breaches.closing.lessonsHint')}
              error={problem}
              required
            >
              {(control) => (
                <Textarea
                  {...control}
                  ref={lessonsInput}
                  rows={4}
                  maxLength={MAX_NOTE}
                  value={lessons}
                  onChange={(event) => {
                    setLessons(event.target.value);
                  }}
                />
              )}
            </Field>
            {close.error === null ? null : <ProblemAlert problem={close.error} />}
            <Button type="submit" className="w-fit" disabled={close.isPending}>
              {close.isPending ? t('breaches.closing.closing') : t('breaches.closing.close')}
            </Button>
          </form>
        )}
      </CardContent>
    </Card>
  );
}
