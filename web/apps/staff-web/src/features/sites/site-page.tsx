import { ApiProblem } from '@labos/api-client';
import {
  type EstablishmentRegistration,
  getGetSiteQueryKey,
  type SiteDetails,
  useChangeSiteDetails,
  useGetSite,
} from '@labos/api-client/platform';
import { Alert, Button, Card, CardContent, CardHeader, Field, Input, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useParams } from '@tanstack/react-router';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { SitePermissions } from './permissions';

/** The address documents print, as the server takes it (server: SiteRules). */
const MAX_ADDRESS = 300;
const MAX_ADDRESS_LINES = 4;
/** A registration number as the server takes it (server: SiteRules.REGISTRATION_NUMBER). */
const REGISTRATION_NUMBER = /^[A-Za-z0-9][A-Za-z0-9 ./-]{0,39}$/;
const MAX_REGISTRATION_NUMBER = 40;
const GSTIN_LENGTH = 15;

export function SitePage() {
  const { t } = useTranslation('platform');
  useDocumentTitle(t('sites.title'));
  return (
    <ScreenAccess permission={SitePermissions.manage}>
      <SiteScreen />
    </ScreenAccess>
  );
}

function SiteScreen() {
  const { t } = useTranslation('common');
  const { siteId } = useParams({ from: '/sites/$siteId' });
  const site = useGetSite(siteId);
  if (site.isError) return <ProblemAlert problem={site.error} onRetry={() => void site.refetch()} />;
  if (site.isPending)
    return (
      <p aria-busy className="text-muted-foreground">
        {t('status.loading')}
      </p>
    );
  return <SiteCard site={site.data} />;
}

/** A site, the rule-pack its state gives it, and the details its documents print (ADR-045). */
function SiteCard({ site }: { site: SiteDetails }) {
  const { t } = useTranslation('platform');
  const titleId = useId();
  const registration = site.rules.establishmentRegistration;
  return (
    <Card aria-labelledby={titleId} className="max-w-3xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 id={titleId} className="text-xl font-semibold">
          {site.name} <span className="font-mono text-base text-muted-foreground">{site.code}</span>
        </h1>
        <p className="text-muted-foreground">
          {t('site.rulesBody', { name: site.rules.name, version: site.rules.version })}{' '}
          {registration === undefined ? t('site.noRegistration') : t('site.registrationLaw', { law: registration.law })}
        </p>
      </CardHeader>
      <CardContent>
        <DetailsForm site={site} registration={registration} />
      </CardContent>
    </Card>
  );
}

type Problem = 'address' | 'registrationNumber' | 'notApplicable' | 'gstin';

interface Problems {
  address?: Problem;
  registrationNumber?: Problem;
  gstin?: Problem;
}

interface DetailsFormProps {
  site: SiteDetails;
  /** The registration its rule-pack requires; absent where none is, and then the form takes no number. */
  registration: EstablishmentRegistration | undefined;
}

function DetailsForm({ site, registration }: DetailsFormProps) {
  const { t } = useTranslation('platform');
  const id = useId();
  const queryClient = useQueryClient();
  const addressInput = useRef<HTMLTextAreaElement>(null);
  const numberInput = useRef<HTMLInputElement>(null);
  const gstinInput = useRef<HTMLInputElement>(null);
  const [address, setAddress] = useState(site.address ?? '');
  const [number, setNumber] = useState(site.registrationNumber ?? '');
  const [gstin, setGstin] = useState(site.gstin ?? '');
  const [problems, setProblems] = useState<Problems>({});
  const [saved, setSaved] = useState(false);
  const show = (found: Problems) => {
    setProblems(found);
    if (found.address !== undefined) addressInput.current?.focus();
    else if (found.registrationNumber !== undefined) numberInput.current?.focus();
    else if (found.gstin !== undefined) gstinInput.current?.focus();
  };
  const save = useChangeSiteDetails({
    mutation: {
      onSuccess: (updated) => {
        queryClient.setQueryData(getGetSiteQueryKey(updated.id), updated);
        // As the server keeps them: lines trimmed, spaces collapsed, blank lines dropped.
        setAddress(updated.address ?? '');
        setNumber(updated.registrationNumber ?? '');
        setGstin(updated.gstin ?? '');
        setSaved(true);
      },
      onError: (error) => {
        if (error instanceof ApiProblem) show(fromServer(error));
      },
    },
  });
  const placed = save.error instanceof ApiProblem && save.error.errors.length > 0;

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        setSaved(false);
        const typedNumber = number.trim();
        const found = check(address, registration === undefined ? '' : typedNumber);
        if (found.address !== undefined || found.registrationNumber !== undefined) {
          show(found);
          return;
        }
        setProblems({});
        save.mutate({
          siteId: site.id,
          data: {
            address,
            ...(registration === undefined || typedNumber === '' ? {} : { registrationNumber: typedNumber }),
            // The server checks its form and check character; leaving it out clears it.
            ...(gstin.trim() === '' ? {} : { gstin: gstin.trim() }),
          },
          headers: { 'If-Match': `"${String(site.version)}"` },
        });
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {t('site.form.title')}
      </h2>
      {saved ? <Alert tone="success">{t('site.form.saved')}</Alert> : null}
      {save.error === null || placed ? null : <ProblemAlert problem={save.error} />}
      <Field
        id={`${id}-address`}
        label={t('site.form.address')}
        hint={t('site.form.addressHint')}
        error={problems.address === undefined ? undefined : t('site.problems.address')}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            ref={addressInput}
            rows={MAX_ADDRESS_LINES}
            maxLength={MAX_ADDRESS}
            autoComplete="street-address"
            value={address}
            onChange={(event) => {
              setAddress(event.target.value);
            }}
          />
        )}
      </Field>
      {registration === undefined ? null : (
        <Field
          id={`${id}-registration`}
          label={registration.label}
          hint={t('site.form.registrationHint', { law: registration.law })}
          error={
            problems.registrationNumber === undefined ? undefined : t(`site.problems.${problems.registrationNumber}`)
          }
        >
          {(control) => (
            <Input
              {...control}
              ref={numberInput}
              value={number}
              maxLength={MAX_REGISTRATION_NUMBER}
              autoComplete="off"
              className="max-w-sm font-mono"
              onChange={(event) => {
                setNumber(event.target.value);
              }}
            />
          )}
        </Field>
      )}
      <Field
        id={`${id}-gstin`}
        label={t('site.form.gstin')}
        hint={t('site.form.gstinHint')}
        error={problems.gstin === undefined ? undefined : t('site.problems.gstin')}
      >
        {(control) => (
          <Input
            {...control}
            ref={gstinInput}
            value={gstin}
            maxLength={GSTIN_LENGTH}
            autoComplete="off"
            className="max-w-sm font-mono uppercase"
            onChange={(event) => {
              setGstin(event.target.value);
            }}
          />
        )}
      </Field>
      <Button type="submit" className="w-fit" disabled={save.isPending}>
        {save.isPending ? t('site.form.submitting') : t('site.form.submit')}
      </Button>
    </form>
  );
}

/** What the server would refuse, so the form says so before sending: the same rules as SiteRules. */
function check(address: string, registrationNumber: string): Problems {
  const lines = address
    .split('\n')
    .map((line) => line.trim().replace(/\s+/g, ' '))
    .filter((line) => line !== '');
  const shown = lines.join('\n');
  return {
    ...(shown === '' || shown.length > MAX_ADDRESS || lines.length > MAX_ADDRESS_LINES ? { address: 'address' } : {}),
    ...(registrationNumber === '' || REGISTRATION_NUMBER.test(registrationNumber)
      ? {}
      : { registrationNumber: 'registrationNumber' }),
  };
}

/** The fields the server refused, each with what to tell the user. */
function fromServer(problem: ApiProblem): Problems {
  const found: Problems = {};
  for (const error of problem.errors) {
    if (error.field === 'address') found.address = 'address';
    if (error.field === 'gstin') found.gstin = 'gstin';
    if (error.field === 'registrationNumber')
      found.registrationNumber = error.code === 'NotApplicable' ? 'notApplicable' : 'registrationNumber';
  }
  return found;
}
