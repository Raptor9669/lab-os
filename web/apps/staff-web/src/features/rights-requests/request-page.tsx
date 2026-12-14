import {
  getGetPatientRightsRequestsQueryKey,
  getGetRightsRequestQueryKey,
  getListRightsRequestsQueryKey,
  type MobileCheck,
  RequestOutcome,
  type RetentionReason,
  type RightsRequest,
  useCheckRequestIdentity,
  useCloseRightsRequest,
  useGetRightsRequest,
  useListRetentionReasons,
} from '@labos/api-client/consent';
import { useGetPatient } from '@labos/api-client/identity';
import { formatDateTime } from '@labos/i18n';
import { Badge, Button, Card, CardContent, CardHeader, ChoiceGroup, Field, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link, useParams } from '@tanstack/react-router';
import { type Ref, useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert, useProblemMessage } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { CODE_WRONG } from '../consent/code-check';
import { formatMobile } from '../patients/format';
import { ConsentPermissions } from '../privacy-notice/permissions';
import { reasonIn } from './format';
import { type IdentityChoice, IdentityFields, proofOf, useIdentityProblems } from './identity-fields';
import { RequestBadge } from './request-badge';

const MAX_TEXT = 2000;

export function RightsRequestPage() {
  const { requestId } = useParams({ from: '/rights-requests/$requestId' });
  return (
    <ScreenAccess permission={ConsentPermissions.manageRights}>
      <Request requestId={requestId} />
    </ScreenAccess>
  );
}

/** One rights request, for the lab admin to check the patient's identity and answer it (guide §19, 1a.3; ADR-033). */
function Request({ requestId }: { requestId: string }) {
  const { t } = useTranslation(['consent', 'common']);
  const clock = useLabClock();
  const queryClient = useQueryClient();
  const request = useGetRightsRequest(requestId);
  const heading = useRef<HTMLHeadingElement>(null);
  const focused = useRef(false);
  const type = request.data === undefined ? undefined : t(`rights.types.${request.data.type}`);
  useDocumentTitle(type === undefined ? t('common:status.loading') : t('rights.request.title', { type }));

  // Lands keyboard and screen reader users on the request once it first shows, not on every change to it.
  useEffect(() => {
    if (request.data === undefined || focused.current) return;
    focused.current = true;
    heading.current?.focus();
  }, [request.data]);

  /** Shows [changed] at once, and has every list that shows it load it again. */
  const changed = (updated: RightsRequest) => {
    queryClient.setQueryData(getGetRightsRequestQueryKey(requestId), updated);
    void queryClient.invalidateQueries({ queryKey: getListRightsRequestsQueryKey() });
    void queryClient.invalidateQueries({ queryKey: getGetPatientRightsRequestsQueryKey(updated.patientId) });
  };

  return (
    <div className="flex flex-col gap-6">
      {request.isError ? (
        <ProblemAlert problem={request.error} />
      ) : request.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : (
        <>
          <header className="flex flex-col gap-2">
            <h1 ref={heading} tabIndex={-1} className="text-xl font-semibold outline-none">
              {t('rights.request.title', { type })}
            </h1>
            <p className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
              <Link
                to="/patients/$patientId"
                params={{ patientId: request.data.patientId }}
                className="font-medium text-primary underline-offset-4 hover:underline"
              >
                {request.data.patientInitials}
              </Link>
              <span className="text-sm text-muted-foreground">
                {t('rights.request.received', {
                  date: formatDateTime(request.data.receivedAt, clock),
                  channel: t(`rights.channels.${request.data.channel}`),
                })}
              </span>
              <span className="text-sm text-muted-foreground">
                {t('rights.request.due', { date: formatDateTime(request.data.dueAt, clock) })}
              </span>
              <RequestBadge request={request.data} />
            </p>
          </header>
          <Details request={request.data} />
          <Identity request={request.data} onChecked={changed} />
          {request.data.closure === undefined ? (
            <CloseForm request={request.data} onClosed={changed} />
          ) : (
            <Closure request={request.data} />
          )}
        </>
      )}
      <Button asChild variant="ghost" className="w-fit">
        <Link to="/rights-requests">{t('rights.request.back')}</Link>
      </Button>
    </div>
  );
}

function Details({ request }: { request: RightsRequest }) {
  const { t } = useTranslation('consent');
  const titleId = useId();
  return (
    <Card aria-labelledby={titleId}>
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('rights.request.details')}
        </h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        <p className="whitespace-pre-line">{request.details}</p>
        {request.nominee === undefined ? null : (
          <p className="text-sm">
            {t('rights.nominee', {
              name: request.nominee.name,
              relationship: t(`rights.relationships.${request.nominee.relationship}`),
              mobile: formatMobile(request.nominee.mobile),
            })}
          </p>
        )}
      </CardContent>
    </Card>
  );
}

/** How the patient's identity was checked, or, while the request is open, the form that checks it. */
function Identity({ request, onChecked }: { request: RightsRequest; onChecked: (request: RightsRequest) => void }) {
  const { t } = useTranslation('consent');
  const clock = useLabClock();
  const titleId = useId();
  const identity = request.identity;
  return (
    <Card aria-labelledby={titleId}>
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('rights.request.identity')}
        </h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {identity !== undefined ? (
          <p>
            {identity.method === 'code' || identity.document === undefined
              ? t('rights.request.checkedByCode', { date: formatDateTime(identity.checkedAt, clock) })
              : t('rights.request.checkedByDocument', {
                  date: formatDateTime(identity.checkedAt, clock),
                  document: t(`rights.documents.${identity.document}`),
                })}
          </p>
        ) : request.closure !== undefined ? (
          <p className="text-muted-foreground">{t('rights.status.received')}</p>
        ) : (
          <>
            <p className="text-muted-foreground">{t('rights.request.notChecked')}</p>
            <IdentityForm request={request} onChecked={onChecked} />
          </>
        )}
      </CardContent>
    </Card>
  );
}

function IdentityForm({ request, onChecked }: { request: RightsRequest; onChecked: (request: RightsRequest) => void }) {
  const { t } = useTranslation(['consent', 'common']);
  const message = useProblemMessage();
  const identityProblems = useIdentityProblems();
  const patient = useGetPatient(request.patientId);
  const [choice, setChoice] = useState<IdentityChoice>({ code: '' });
  const [check, setCheck] = useState<MobileCheck>();
  const [problems, setProblems] = useState<ReturnType<typeof identityProblems>>({});
  const methodInput = useRef<HTMLInputElement>(null);
  const documentInput = useRef<HTMLSelectElement>(null);
  const codeInput = useRef<HTMLInputElement>(null);
  const checkIdentity = useCheckRequestIdentity({
    mutation: {
      onSuccess: onChecked,
      onError: (problem) => {
        if (problem.code === CODE_WRONG) codeInput.current?.focus();
      },
    },
  });

  if (patient.isError) return <ProblemAlert problem={patient.error} />;
  if (patient.isPending) return <p className="text-muted-foreground">{t('common:status.loading')}</p>;

  const submit = () => {
    const found = identityProblems(choice, check);
    setProblems(found);
    const inputs: [keyof typeof found, { current: HTMLElement | null }][] = [
      ['method', methodInput],
      ['document', documentInput],
      ['code', codeInput],
    ];
    const first = inputs.find(([field]) => found[field] !== undefined);
    const proof = proofOf(choice, check);
    if (first !== undefined || proof === undefined) {
      first?.[1].current?.focus();
      return;
    }
    checkIdentity.mutate({ requestId: request.id, data: proof });
  };
  const wrongCode = checkIdentity.error?.code === CODE_WRONG ? message(checkIdentity.error) : undefined;

  return (
    <form
      noValidate
      className="flex max-w-2xl flex-col gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      <IdentityFields
        patient={patient.data}
        language={request.language}
        allowLater={false}
        choice={choice}
        onChange={setChoice}
        check={check}
        onSent={(sent) => {
          setCheck(sent);
          setChoice((current) => ({ ...current, code: '' }));
          checkIdentity.reset();
        }}
        problems={{ ...problems, code: problems.code ?? wrongCode }}
        methodInput={methodInput}
        documentInput={documentInput}
        codeInput={codeInput}
      />
      {checkIdentity.error === null || wrongCode !== undefined ? null : <ProblemAlert problem={checkIdentity.error} />}
      <Button type="submit" className="w-fit" disabled={checkIdentity.isPending}>
        {checkIdentity.isPending ? t('rights.request.checking') : t('rights.request.check')}
      </Button>
    </form>
  );
}

interface CloseProblems {
  outcome?: string;
  response?: string;
  kept?: string;
}

/**
 * The answer that closes the request. Without an identity check it can only be refused. An erasure
 * not completed names each kind of record the law requires the lab to keep, from the retention schedule.
 */
function CloseForm({ request, onClosed }: { request: RightsRequest; onClosed: (request: RightsRequest) => void }) {
  const { t, i18n } = useTranslation('consent');
  const titleId = useId();
  const keptError = useId();
  const checked = request.identity !== undefined;
  const outcomes = checked ? Object.values(RequestOutcome) : [RequestOutcome.refused];
  const [outcome, setOutcome] = useState<RequestOutcome | undefined>(checked ? undefined : RequestOutcome.refused);
  const [response, setResponse] = useState('');
  const [kept, setKept] = useState<ReadonlySet<string>>(new Set());
  const [problems, setProblems] = useState<CloseProblems>({});
  const outcomeInput = useRef<HTMLInputElement>(null);
  const responseInput = useRef<HTMLTextAreaElement>(null);
  const keptInput = useRef<HTMLInputElement>(null);
  const keeps = request.type === 'erasure' && outcome !== undefined && outcome !== RequestOutcome.completed;
  const reasons = useListRetentionReasons({ query: { enabled: request.type === 'erasure' } });
  const close = useCloseRightsRequest({ mutation: { onSuccess: onClosed } });

  const submit = () => {
    const found: CloseProblems = {
      ...(outcome === undefined ? { outcome: t('rights.request.outcomeRequired') } : {}),
      ...(response.trim() === '' ? { response: t('rights.request.responseRequired') } : {}),
      ...(keeps && outcome === RequestOutcome['partly-completed'] && kept.size === 0
        ? { kept: t('rights.request.keptRequired') }
        : {}),
    };
    setProblems(found);
    const inputs: [keyof CloseProblems, { current: HTMLElement | null }][] = [
      ['outcome', outcomeInput],
      ['response', responseInput],
      ['kept', keptInput],
    ];
    const first = inputs.find(([field]) => found[field] !== undefined);
    if (first !== undefined || outcome === undefined) {
      first?.[1].current?.focus();
      return;
    }
    const keys = keeps ? (reasons.data?.items ?? []).map((reason) => reason.key).filter((key) => kept.has(key)) : [];
    close.mutate({ requestId: request.id, data: { outcome, response: response.trim(), kept: keys } });
  };

  return (
    <Card aria-labelledby={titleId}>
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('rights.request.closeTitle')}
        </h2>
      </CardHeader>
      <CardContent>
        <form
          noValidate
          className="flex max-w-2xl flex-col gap-6"
          onSubmit={(event) => {
            event.preventDefault();
            submit();
          }}
        >
          {checked ? null : <p className="text-muted-foreground">{t('rights.request.onlyRefuse')}</p>}
          <ChoiceGroup
            name="outcome"
            legend={t('rights.request.outcome')}
            choices={outcomes.map((value) => ({ value, label: t(`rights.outcomes.${value}`) }))}
            value={outcome}
            onChange={setOutcome}
            error={problems.outcome}
            inputRef={outcomeInput}
          />
          <Field
            id="response"
            label={t('rights.request.response')}
            hint={t('rights.request.responseHint')}
            error={problems.response}
            required
          >
            {(control) => (
              <Textarea
                {...control}
                ref={responseInput}
                rows={5}
                maxLength={MAX_TEXT}
                value={response}
                onChange={(event) => {
                  setResponse(event.target.value);
                }}
              />
            )}
          </Field>
          {keeps ? (
            <fieldset
              aria-describedby={problems.kept === undefined ? undefined : keptError}
              className="flex flex-col gap-2"
            >
              <legend className="mb-1 font-semibold">{t('rights.request.kept')}</legend>
              <p className="text-sm text-muted-foreground">{t('rights.request.keptHint')}</p>
              {problems.kept === undefined ? null : (
                <p id={keptError} className="text-sm font-medium text-danger">
                  {problems.kept}
                </p>
              )}
              {reasons.isError ? <ProblemAlert problem={reasons.error} /> : null}
              {(reasons.data?.items ?? []).map((reason, index) => (
                <KeptReason
                  key={reason.key}
                  reason={reason}
                  language={i18n.language}
                  ticked={kept.has(reason.key)}
                  invalid={problems.kept !== undefined}
                  inputRef={index === 0 ? keptInput : undefined}
                  onChange={(ticked) => {
                    setKept((current) => {
                      const next = new Set(current);
                      if (ticked) next.add(reason.key);
                      else next.delete(reason.key);
                      return next;
                    });
                  }}
                />
              ))}
            </fieldset>
          ) : null}
          {close.error === null ? null : <ProblemAlert problem={close.error} />}
          <Button type="submit" className="w-fit" disabled={close.isPending}>
            {close.isPending ? t('rights.request.submitting') : t('rights.request.submit')}
          </Button>
        </form>
      </CardContent>
    </Card>
  );
}

interface KeptReasonProps {
  reason: RetentionReason;
  language: string;
  ticked: boolean;
  invalid: boolean;
  inputRef: Ref<HTMLInputElement> | undefined;
  onChange: (ticked: boolean) => void;
}

function KeptReason({ reason, language, ticked, invalid, inputRef, onChange }: KeptReasonProps) {
  const { t } = useTranslation('consent');
  return (
    <label className="flex cursor-pointer items-start gap-3 rounded-md bg-muted px-3 py-3 has-checked:bg-warning-soft">
      <input
        ref={inputRef}
        type="checkbox"
        className="mt-0.5 size-5 shrink-0 accent-primary"
        checked={ticked}
        aria-invalid={invalid || undefined}
        onChange={(event) => {
          onChange(event.target.checked);
        }}
      />
      <span className="flex flex-col gap-1">
        <span>{t('rights.request.keptEntry', reasonIn(reason, language))}</span>
        {reason.confirmed ? null : (
          <Badge tone="warning" className="w-fit">
            {t('rights.request.unconfirmed')}
          </Badge>
        )}
      </span>
    </label>
  );
}

/** The answer the patient was sent, and the records kept. */
function Closure({ request }: { request: RightsRequest }) {
  const { t, i18n } = useTranslation('consent');
  const clock = useLabClock();
  const titleId = useId();
  const closure = request.closure;
  const reasons = useListRetentionReasons({ query: { enabled: (closure?.kept.length ?? 0) > 0 } });
  if (closure === undefined) return null;
  return (
    <Card aria-labelledby={titleId}>
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('rights.request.closed', {
            date: formatDateTime(closure.closedAt, clock),
            outcome: t(`rights.outcomes.${closure.outcome}`),
          })}
        </h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        <h3 className="font-medium">{t('rights.request.answer')}</h3>
        <p className="whitespace-pre-line">{closure.response}</p>
        {closure.kept.length === 0 ? null : (
          <>
            <h3 className="font-medium">{t('rights.request.keptList')}</h3>
            <ul className="list-disc pl-5">
              {closure.kept.map((key) => {
                const reason = reasons.data?.items.find((each) => each.key === key);
                return (
                  <li key={key}>
                    {reason === undefined ? key : t('rights.request.keptEntry', reasonIn(reason, i18n.language))}
                  </li>
                );
              })}
            </ul>
          </>
        )}
      </CardContent>
    </Card>
  );
}
