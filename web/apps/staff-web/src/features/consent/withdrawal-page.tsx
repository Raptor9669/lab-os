import { newIdempotencyKey } from '@labos/api-client';
import {
  getGetPatientConsentsQueryKey,
  type PurposeConsent,
  useGetPatientConsents,
  useWithdrawConsent,
  type Withdrawal,
} from '@labos/api-client/consent';
import { useGetPatient } from '@labos/api-client/identity';
import { formatDateTime } from '@labos/i18n';
import { Alert, Button } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link, useParams } from '@tanstack/react-router';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { languageOfScript } from '../patients/format';
import { purposeTitles, useLatestNotice } from '../privacy-notice/latest-notice';
import { ConsentPermissions } from '../privacy-notice/permissions';

export function ConsentWithdrawalPage() {
  const { patientId } = useParams({ from: '/patients/$patientId/consent/withdraw' });
  return (
    <ScreenAccess permission={ConsentPermissions.captureConsent}>
      <Withdraw patientId={patientId} />
    </ScreenAccess>
  );
}

/**
 * The desk withdraws what the patient asks, at their request and with no code: fewer steps than
 * consenting (guide §19, 1a.3; ADR-032).
 */
function Withdraw({ patientId }: { patientId: string }) {
  const { t, i18n } = useTranslation(['consent', 'common']);
  const queryClient = useQueryClient();
  const patient = useGetPatient(patientId);
  const consents = useGetPatientConsents(patientId);
  const notice = useLatestNotice();
  const [withdrawn, setWithdrawn] = useState<Withdrawal>();
  const heading = useRef<HTMLHeadingElement>(null);
  useDocumentTitle(t('withdraw.title'));

  // Lands keyboard and screen reader users on the screen, not on the record they came from.
  useEffect(() => {
    heading.current?.focus();
  }, []);

  const titles = purposeTitles(notice.status === 'published' ? notice.version : undefined, i18n.language);
  const given = consents.data?.purposes.filter((each) => each.status === 'given') ?? [];

  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-col gap-1">
        <h1 ref={heading} tabIndex={-1} className="text-xl font-semibold outline-none">
          {t('withdraw.title')}
        </h1>
        {patient.data === undefined ? null : (
          <p>
            <span lang={languageOfScript(patient.data.nameScript)}>{patient.data.fullName}</span>{' '}
            <span className="font-mono text-sm text-muted-foreground">{patient.data.patientNumber}</span>
          </p>
        )}
      </header>
      {patient.isError ? (
        <ProblemAlert problem={patient.error} />
      ) : consents.isError ? (
        <ProblemAlert problem={consents.error} />
      ) : notice.status === 'failed' ? (
        <ProblemAlert problem={notice.problem} />
      ) : patient.isPending || consents.isPending || notice.status === 'loading' ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : withdrawn !== undefined ? (
        <Done withdrawal={withdrawn} titles={titles} />
      ) : given.length === 0 ? (
        <Alert tone="info">{t('withdraw.nothingGiven')}</Alert>
      ) : (
        <WithdrawalForm
          patientId={patientId}
          given={given}
          titles={titles}
          onWithdrawn={(withdrawal) => {
            void queryClient.invalidateQueries({ queryKey: getGetPatientConsentsQueryKey(patientId) });
            setWithdrawn(withdrawal);
          }}
        />
      )}
      <Button asChild variant="ghost" className="w-fit">
        <Link to="/patients/$patientId" params={{ patientId }}>
          {t('withdraw.back')}
        </Link>
      </Button>
    </div>
  );
}

interface WithdrawalFormProps {
  patientId: string;
  /** The purposes the patient consents to now. */
  given: PurposeConsent[];
  titles: ReadonlyMap<string, string>;
  onWithdrawn: (withdrawal: Withdrawal) => void;
}

/**
 * Nothing is ticked until the desk ticks what the patient asks. A withdrawal keeps its idempotency
 * key while the ticks stay the same, so a retry after a lost reply withdraws once.
 */
function WithdrawalForm({ patientId, given, titles, onWithdrawn }: WithdrawalFormProps) {
  const { t } = useTranslation('consent');
  const errorId = useId();
  const [ticked, setTicked] = useState<ReadonlySet<string>>(new Set());
  const [noneTicked, setNoneTicked] = useState(false);
  const attempt = useRef<{ body: string; key: string }>(undefined);
  const firstBox = useRef<HTMLInputElement>(null);
  const withdraw = useWithdrawConsent({ mutation: { onSuccess: onWithdrawn } });

  const toggle = (purpose: string, on: boolean) => {
    setNoneTicked(false);
    setTicked((current) => {
      const next = new Set(current);
      if (on) next.add(purpose);
      else next.delete(purpose);
      return next;
    });
  };
  const submit = () => {
    const purposes = given.map((each) => each.purpose).filter((purpose) => ticked.has(purpose));
    if (purposes.length === 0) {
      setNoneTicked(true);
      firstBox.current?.focus();
      return;
    }
    const body = JSON.stringify(purposes);
    if (attempt.current?.body !== body) attempt.current = { body, key: newIdempotencyKey() };
    withdraw.mutate({ patientId, data: { purposes }, headers: { 'Idempotency-Key': attempt.current.key } });
  };

  return (
    <form
      noValidate
      className="flex max-w-2xl flex-col gap-6"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      <p className="max-w-prose text-muted-foreground">{t('withdraw.intro')}</p>
      <fieldset aria-describedby={noneTicked ? errorId : undefined} className="flex flex-col gap-2">
        <legend className="mb-2 text-lg font-semibold">{t('withdraw.purposes')}</legend>
        {noneTicked ? (
          <p id={errorId} className="text-sm font-medium text-danger">
            {t('withdraw.noneTicked')}
          </p>
        ) : null}
        {given.map((each, index) => (
          <label
            key={each.purpose}
            className="flex cursor-pointer items-center gap-3 rounded-md bg-muted px-3 py-3 font-medium has-checked:bg-warning-soft"
          >
            <input
              ref={index === 0 ? firstBox : undefined}
              type="checkbox"
              className="size-5 shrink-0 accent-primary"
              checked={ticked.has(each.purpose)}
              aria-invalid={noneTicked || undefined}
              onChange={(event) => {
                toggle(each.purpose, event.target.checked);
              }}
            />
            <span>{t('withdraw.withdrawOne', { purpose: titles.get(each.purpose) ?? each.purpose })}</span>
          </label>
        ))}
      </fieldset>
      {withdraw.error === null ? null : <ProblemAlert problem={withdraw.error} />}
      <Button type="submit" size="lg" className="w-fit" disabled={withdraw.isPending}>
        {withdraw.isPending ? t('withdraw.withdrawing') : t('withdraw.submit')}
      </Button>
    </form>
  );
}

/** What was withdrawn, which the patient also gets as a receipt. */
function Done({ withdrawal, titles }: { withdrawal: Withdrawal; titles: ReadonlyMap<string, string> }) {
  const { t } = useTranslation('consent');
  const clock = useLabClock();
  const done = useRef<HTMLDivElement>(null);

  // The form is gone; the outcome takes the focus its button had.
  useEffect(() => {
    done.current?.focus();
  }, []);

  return (
    <Alert ref={done} tabIndex={-1} tone="success" className="max-w-2xl outline-none">
      <p>{t('withdraw.done', { date: formatDateTime(withdrawal.withdrawnAt, clock) })}</p>
      <ul className="mt-2 list-disc pl-5">
        {withdrawal.purposes.map((purpose) => (
          <li key={purpose}>{titles.get(purpose) ?? purpose}</li>
        ))}
      </ul>
    </Alert>
  );
}
