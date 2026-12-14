import { newIdempotencyKey } from '@labos/api-client';
import {
  getGetPatientRightsRequestsQueryKey,
  type IdentityProof,
  type MobileCheck,
  NomineeRelationship,
  type RightsRequest,
  type RightsRequestOpening,
  RightsRequestType,
  StaffRequestChannel,
  useOpenRightsRequest,
} from '@labos/api-client/consent';
import { type Patient, useGetPatient } from '@labos/api-client/identity';
import { formatDateTime } from '@labos/i18n';
import { Alert, Button, ChoiceGroup, Field, Input, Select, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link, useParams } from '@tanstack/react-router';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert, useProblemMessage } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { CODE_WRONG } from '../consent/code-check';
import { languageOfScript } from '../patients/format';
import { useLatestNotice } from '../privacy-notice/latest-notice';
import { languageName } from '../privacy-notice/notice-document';
import { ConsentPermissions } from '../privacy-notice/permissions';
import { type IdentityChoice, IdentityFields, proofOf, useIdentityProblems } from './identity-fields';

const MOBILE = /^[6-9][0-9]{9}$/;
const MAX_TEXT = 2000;

export function RecordRightsRequestPage() {
  const { patientId } = useParams({ from: '/patients/$patientId/rights-requests/new' });
  return (
    <ScreenAccess permission={ConsentPermissions.openRights}>
      <Record patientId={patientId} />
    </ScreenAccess>
  );
}

/**
 * The desk records a rights request the patient makes there, by phone, by email or by letter
 * (guide §19, 1a.3; ADR-033), and checks their identity now if it can.
 */
function Record({ patientId }: { patientId: string }) {
  const { t, i18n } = useTranslation(['consent', 'common']);
  const queryClient = useQueryClient();
  const patient = useGetPatient(patientId);
  const notice = useLatestNotice();
  const [recorded, setRecorded] = useState<RightsRequest>();
  const heading = useRef<HTMLHeadingElement>(null);
  useDocumentTitle(t('rights.record.title'));

  // Lands keyboard and screen reader users on the screen, not on the record they came from.
  useEffect(() => {
    heading.current?.focus();
  }, []);

  const languages = notice.status === 'published' ? notice.version.texts.map((text) => text.language) : [];

  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-col gap-1">
        <h1 ref={heading} tabIndex={-1} className="text-xl font-semibold outline-none">
          {t('rights.record.title')}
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
      ) : notice.status === 'failed' ? (
        <ProblemAlert problem={notice.problem} />
      ) : patient.isPending || notice.status === 'loading' ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : notice.status === 'unpublished' ? (
        <Alert tone="info">{t('notice.none')}</Alert>
      ) : recorded !== undefined ? (
        <Done request={recorded} />
      ) : (
        <RequestForm
          patient={patient.data}
          languages={languages}
          defaultLanguage={languages.includes(i18n.language) ? i18n.language : (languages[0] ?? 'en')}
          onRecorded={(request) => {
            void queryClient.invalidateQueries({ queryKey: getGetPatientRightsRequestsQueryKey(patientId) });
            setRecorded(request);
          }}
        />
      )}
      <Button asChild variant="ghost" className="w-fit">
        <Link to="/patients/$patientId" params={{ patientId }}>
          {t('rights.record.back')}
        </Link>
      </Button>
    </div>
  );
}

interface RequestFormProps {
  patient: Patient;
  /** The languages of the lab's notice, which the patient is written to in. */
  languages: string[];
  defaultLanguage: string;
  onRecorded: (request: RightsRequest) => void;
}

interface Problems {
  type?: string;
  details?: string;
  nomineeName?: string;
  nomineeRelationship?: string;
  nomineeMobile?: string;
  method?: string;
  document?: string;
  code?: string;
}

/**
 * What the patient asks, how, and their identity. A request keeps its idempotency key while what
 * is sent stays the same, so a retry after a lost reply records once.
 */
function RequestForm({ patient, languages, defaultLanguage, onRecorded }: RequestFormProps) {
  const { t } = useTranslation('consent');
  const message = useProblemMessage();
  const identityProblems = useIdentityProblems();
  const typeError = useId();
  const [type, setType] = useState<RightsRequestType>();
  const [channel, setChannel] = useState<StaffRequestChannel>(StaffRequestChannel.desk);
  const [language, setLanguage] = useState(defaultLanguage);
  const [details, setDetails] = useState('');
  const [nomineeName, setNomineeName] = useState('');
  const [nomineeRelationship, setNomineeRelationship] = useState<NomineeRelationship | ''>('');
  const [nomineeMobile, setNomineeMobile] = useState('');
  const [identity, setIdentity] = useState<IdentityChoice>({ code: '' });
  const [check, setCheck] = useState<MobileCheck>();
  const [problems, setProblems] = useState<Problems>({});
  const attempt = useRef<{ body: string; key: string }>(undefined);
  const typeInput = useRef<HTMLInputElement>(null);
  const detailsInput = useRef<HTMLTextAreaElement>(null);
  const nomineeNameInput = useRef<HTMLInputElement>(null);
  const nomineeRelationshipInput = useRef<HTMLSelectElement>(null);
  const nomineeMobileInput = useRef<HTMLInputElement>(null);
  const methodInput = useRef<HTMLInputElement>(null);
  const documentInput = useRef<HTMLSelectElement>(null);
  const codeInput = useRef<HTMLInputElement>(null);
  const open = useOpenRightsRequest({
    mutation: {
      onSuccess: onRecorded,
      onError: (problem) => {
        if (problem.code === CODE_WRONG) codeInput.current?.focus();
      },
    },
  });

  const nominating = type === RightsRequestType.nomination;
  const submit = () => {
    const found: Problems = {
      ...(type === undefined ? { type: t('rights.record.typeRequired') } : {}),
      ...(details.trim() === '' ? { details: t('rights.record.detailsRequired') } : {}),
      ...(nominating && nomineeName.trim() === '' ? { nomineeName: t('rights.record.nomineeNameRequired') } : {}),
      ...(nominating && nomineeRelationship === ''
        ? { nomineeRelationship: t('rights.record.nomineeRelationshipRequired') }
        : {}),
      ...(nominating && !MOBILE.test(nomineeMobile) ? { nomineeMobile: t('rights.record.nomineeMobileInvalid') } : {}),
      ...identityProblems(identity, check),
    };
    setProblems(found);
    // In the order the fields come, so the first one wrong takes the focus.
    const inputs: [keyof Problems, { current: HTMLElement | null }][] = [
      ['type', typeInput],
      ['details', detailsInput],
      ['nomineeName', nomineeNameInput],
      ['nomineeRelationship', nomineeRelationshipInput],
      ['nomineeMobile', nomineeMobileInput],
      ['method', methodInput],
      ['document', documentInput],
      ['code', codeInput],
    ];
    const first = inputs.find(([field]) => found[field] !== undefined);
    if (first !== undefined || type === undefined) {
      first?.[1].current?.focus();
      return;
    }
    const proof: IdentityProof | undefined = proofOf(identity, check);
    const data: RightsRequestOpening = {
      type,
      channel,
      language,
      details: details.trim(),
      ...(nominating && nomineeRelationship !== ''
        ? { nominee: { name: nomineeName.trim(), relationship: nomineeRelationship, mobile: nomineeMobile } }
        : {}),
      ...(proof === undefined ? {} : { identity: proof }),
    };
    const body = JSON.stringify(data);
    if (attempt.current?.body !== body) attempt.current = { body, key: newIdempotencyKey() };
    open.mutate({ patientId: patient.id, data, headers: { 'Idempotency-Key': attempt.current.key } });
  };

  const wrongCode = open.error?.code === CODE_WRONG ? message(open.error) : undefined;

  return (
    <form
      noValidate
      className="flex max-w-2xl flex-col gap-8"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      <p className="max-w-prose text-muted-foreground">{t('rights.record.intro')}</p>
      <fieldset aria-describedby={problems.type === undefined ? undefined : typeError} className="flex flex-col gap-2">
        <legend className="mb-2 font-semibold">{t('rights.record.type')}</legend>
        {problems.type === undefined ? null : (
          <p id={typeError} className="text-sm font-medium text-danger">
            {problems.type}
          </p>
        )}
        {Object.values(RightsRequestType).map((value, index) => (
          <label
            key={value}
            className="flex cursor-pointer items-center gap-3 rounded-md bg-muted px-3 py-3 font-medium has-checked:bg-info-soft"
          >
            <input
              ref={index === 0 ? typeInput : undefined}
              type="radio"
              name="type"
              className="size-5 shrink-0 accent-primary"
              checked={type === value}
              onChange={() => {
                setType(value);
                setProblems((current) => {
                  const next = { ...current };
                  delete next.type;
                  return next;
                });
              }}
            />
            <span>{t(`rights.types.${value}`)}</span>
          </label>
        ))}
      </fieldset>
      <ChoiceGroup
        name="channel"
        legend={t('rights.record.channel')}
        choices={Object.values(StaffRequestChannel).map((value) => ({ value, label: t(`rights.channels.${value}`) }))}
        value={channel}
        onChange={setChannel}
      />
      {languages.length > 1 ? (
        <ChoiceGroup
          name="language"
          legend={t('rights.record.language')}
          choices={languages.map((value) => ({ value, label: <span lang={value}>{languageName(value)}</span> }))}
          value={language}
          onChange={setLanguage}
        />
      ) : null}
      <Field
        id="details"
        label={t('rights.record.details')}
        hint={t('rights.record.detailsHint')}
        error={problems.details}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            ref={detailsInput}
            rows={5}
            maxLength={MAX_TEXT}
            value={details}
            onChange={(event) => {
              setDetails(event.target.value);
            }}
          />
        )}
      </Field>
      {nominating ? (
        <fieldset className="flex flex-col gap-4">
          <legend className="mb-2 font-semibold">{t('rights.record.nomineeTitle')}</legend>
          <Field id="nominee-name" label={t('rights.record.nomineeName')} error={problems.nomineeName} required>
            {(control) => (
              <Input
                {...control}
                ref={nomineeNameInput}
                maxLength={100}
                autoComplete="off"
                value={nomineeName}
                onChange={(event) => {
                  setNomineeName(event.target.value);
                }}
              />
            )}
          </Field>
          <Field
            id="nominee-relationship"
            label={t('rights.record.nomineeRelationship')}
            error={problems.nomineeRelationship}
            required
            className="max-w-xs"
          >
            {(control) => (
              <Select
                {...control}
                ref={nomineeRelationshipInput}
                value={nomineeRelationship}
                onChange={(event) => {
                  setNomineeRelationship(event.target.value as NomineeRelationship | '');
                }}
              >
                <option value="">{t('rights.record.nomineeRelationshipChoose')}</option>
                {Object.values(NomineeRelationship).map((value) => (
                  <option key={value} value={value}>
                    {t(`rights.relationships.${value}`)}
                  </option>
                ))}
              </Select>
            )}
          </Field>
          <Field
            id="nominee-mobile"
            label={t('rights.record.nomineeMobile')}
            hint={t('rights.record.nomineeMobileHint')}
            error={problems.nomineeMobile}
            required
            className="max-w-xs"
          >
            {(control) => (
              <Input
                {...control}
                ref={nomineeMobileInput}
                inputMode="numeric"
                autoComplete="off"
                maxLength={10}
                value={nomineeMobile}
                onChange={(event) => {
                  setNomineeMobile(event.target.value.replace(/\D/g, ''));
                }}
              />
            )}
          </Field>
        </fieldset>
      ) : null}
      <IdentityFields
        patient={patient}
        language={language}
        allowLater
        choice={identity}
        onChange={setIdentity}
        check={check}
        onSent={(sent) => {
          setCheck(sent);
          setIdentity((current) => ({ ...current, code: '' }));
          open.reset();
        }}
        problems={{ method: problems.method, document: problems.document, code: problems.code ?? wrongCode }}
        methodInput={methodInput}
        documentInput={documentInput}
        codeInput={codeInput}
      />
      {open.error === null || wrongCode !== undefined ? null : <ProblemAlert problem={open.error} />}
      <Button type="submit" size="lg" className="w-fit" disabled={open.isPending}>
        {open.isPending ? t('rights.record.submitting') : t('rights.record.submit')}
      </Button>
    </form>
  );
}

/** What was recorded, which the patient also gets as a receipt. */
function Done({ request }: { request: RightsRequest }) {
  const { t } = useTranslation('consent');
  const clock = useLabClock();
  const done = useRef<HTMLDivElement>(null);

  // The form is gone; the outcome takes the focus its button had.
  useEffect(() => {
    done.current?.focus();
  }, []);

  return (
    <Alert ref={done} tabIndex={-1} tone="success" className="max-w-2xl outline-none">
      <p>
        {t(`rights.types.${request.type}`)}: {t('rights.record.done', { due: formatDateTime(request.dueAt, clock) })}
      </p>
    </Alert>
  );
}
