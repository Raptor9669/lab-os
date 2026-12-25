import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  getListMySigningHelpersQueryKey,
  type MySigningHelpers,
  type SigningHelper,
  useListMySigningHelpers,
  usePairSigningHelper,
  useRevokeMySigningHelper,
} from '@labos/api-client/connect';
import { useGetMySigningCertificate } from '@labos/api-client/reporting';
import { formatDateTime } from '@labos/i18n';
import { Alert, Badge, Button, Card, CardContent, CardHeader, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { type ReactNode, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { ConnectPermissions, DEVICES_FEATURE } from '../lab-connect/permissions';
import { ReportPermissions } from '../reports/permissions';
import { HELPER_STATUS_TONES } from './helper-format';

/** How often the list asks again, so a helper that starts or stops shows without a reload. */
const REFRESH_MS = 15_000;

/** The longest name a helper may have (server: InvalidHelperName). */
const NAME_LENGTH = 100;

export function SigningHelperPage() {
  const { t } = useTranslation('connect');
  useDocumentTitle(t('helpers.title'));
  return (
    <ScreenAccess feature={DEVICES_FEATURE} permission={ConnectPermissions.pairSigningHelper}>
      <SigningHelpers />
    </ScreenAccess>
  );
}

/**
 * A signatory's signing helpers (REQ-CONN-008, ADR-049): pairing one with the code it shows, those
 * paired and whether they are connected, revoking one, and the token certificate they sign with.
 */
function SigningHelpers() {
  const { t } = useTranslation(['connect', 'common']);
  const canSign = useCan(ReportPermissions.authorise);
  const helpers = useListMySigningHelpers({ query: { refetchInterval: REFRESH_MS } });

  return (
    <div className="flex flex-col gap-6">
      <header className="flex max-w-3xl flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('helpers.title')}</h1>
        <p className="text-muted-foreground">{t('helpers.intro')}</p>
        <ol className="list-decimal pl-5 text-muted-foreground">
          <li>{t('helpers.steps.install')}</li>
          <li>
            {t('helpers.steps.code')}
            <dl className="mt-1 grid w-fit grid-cols-[auto_1fr] gap-x-4 text-foreground">
              <dt>{t('helpers.steps.server')}</dt>
              <dd>
                <code>{window.location.origin}</code>
              </dd>
              <dt>{t('helpers.steps.lab')}</dt>
              <dd>
                <code>{helpers.data?.lab ?? '…'}</code>
              </dd>
            </dl>
          </li>
          <li>{t('helpers.steps.enter')}</li>
        </ol>
      </header>
      <PairForm onPaired={() => void helpers.refetch()} />
      {canSign ? <Certificate /> : null}
      <section className="flex flex-col gap-3">
        <h2 className="text-lg font-semibold">{t('helpers.mine')}</h2>
        {helpers.isError ? (
          <ProblemAlert problem={helpers.error} onRetry={() => void helpers.refetch()} />
        ) : helpers.isPending ? (
          <p aria-busy className="text-muted-foreground">
            {t('common:status.loading')}
          </p>
        ) : helpers.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('helpers.empty')}</p>
        ) : (
          helpers.data.items.map((helper) => <HelperCard key={helper.id} helper={helper} />)
        )}
      </section>
    </div>
  );
}

type FormProblem = 'codeRequired' | 'nameRequired';

function PairForm({ onPaired }: { onPaired: () => void }) {
  const { t } = useTranslation(['connect', 'common']);
  const id = useId();
  const codeInput = useRef<HTMLInputElement>(null);
  const nameInput = useRef<HTMLInputElement>(null);
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [problem, setProblem] = useState<FormProblem>();
  const [paired, setPaired] = useState<SigningHelper>();
  const pair = usePairSigningHelper({
    mutation: {
      onSuccess: (helper) => {
        setPaired(helper);
        setCode('');
        setName('');
        onPaired();
      },
    },
  });

  return (
    <Card aria-labelledby={`${id}-title`} className="max-w-3xl">
      <CardHeader>
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('helpers.pair.title')}
        </h2>
      </CardHeader>
      <CardContent>
        <form
          noValidate
          className="flex flex-col gap-4"
          onSubmit={(event) => {
            event.preventDefault();
            const entered = code.trim();
            const helperName = name.trim();
            if (entered === '' || helperName === '') {
              setProblem(entered === '' ? 'codeRequired' : 'nameRequired');
              (entered === '' ? codeInput : nameInput).current?.focus();
              return;
            }
            setProblem(undefined);
            setPaired(undefined);
            pair.mutate({
              data: { code: entered, name: helperName },
              headers: { 'Idempotency-Key': newIdempotencyKey() },
            });
          }}
        >
          {paired === undefined ? null : <Alert tone="success">{t('helpers.pair.done', { name: paired.name })}</Alert>}
          {pair.error === null ? null : <ProblemAlert problem={pair.error} />}
          <Field
            id={`${id}-code`}
            label={t('helpers.pair.code')}
            hint={t('helpers.pair.codeHint')}
            error={problem === 'codeRequired' ? t('helpers.validation.codeRequired') : undefined}
            required
          >
            {(control) => (
              <Input
                {...control}
                ref={codeInput}
                className="max-w-xs font-mono uppercase tracking-wider"
                autoComplete="off"
                spellCheck={false}
                maxLength={32}
                value={code}
                onChange={(event) => {
                  setCode(event.target.value);
                }}
              />
            )}
          </Field>
          <Field
            id={`${id}-name`}
            label={t('helpers.pair.name')}
            hint={t('helpers.pair.nameHint')}
            error={problem === 'nameRequired' ? t('helpers.validation.nameRequired') : undefined}
            required
          >
            {(control) => (
              <Input
                {...control}
                ref={nameInput}
                className="max-w-md"
                autoComplete="off"
                maxLength={NAME_LENGTH}
                value={name}
                onChange={(event) => {
                  setName(event.target.value);
                }}
              />
            )}
          </Field>
          <Button type="submit" className="w-fit" disabled={pair.isPending}>
            {pair.isPending ? t('helpers.pair.submitting') : t('helpers.pair.submit')}
          </Button>
        </form>
      </CardContent>
    </Card>
  );
}

/** The token certificate the signatory's helper registered, which their reports are signed with. */
function Certificate() {
  const { t } = useTranslation(['connect', 'common']);
  const clock = useLabClock();
  const headingId = useId();
  const certificate = useGetMySigningCertificate({ query: { retry: false } });
  const none = certificate.error instanceof ApiProblem && certificate.error.status === 404;
  return (
    <section aria-labelledby={headingId} className="flex max-w-3xl flex-col gap-2">
      <h2 id={headingId} className="text-lg font-semibold">
        {t('helpers.certificate.title')}
      </h2>
      {none ? (
        <p className="text-muted-foreground">{t('helpers.certificate.none')}</p>
      ) : certificate.isError ? (
        <ProblemAlert problem={certificate.error} onRetry={() => void certificate.refetch()} />
      ) : certificate.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : (
        <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-2">
          <Detail term={t('helpers.certificate.subject')}>{certificate.data.subject}</Detail>
          <Detail term={t('helpers.certificate.issuer')}>{certificate.data.issuer}</Detail>
          <Detail term={t('helpers.certificate.validUntil')}>{formatDateTime(certificate.data.notAfter, clock)}</Detail>
          <Detail term={t('helpers.certificate.registered')}>
            {formatDateTime(certificate.data.registeredAt, clock)}
          </Detail>
        </dl>
      )}
    </section>
  );
}

function HelperCard({ helper }: { helper: SigningHelper }) {
  const { t } = useTranslation(['connect', 'common']);
  const titleId = useId();
  const clock = useLabClock();
  const queryClient = useQueryClient();
  const [confirming, setConfirming] = useState(false);
  const revoke = useRevokeMySigningHelper({
    mutation: {
      onSuccess: (revoked) => {
        queryClient.setQueryData<MySigningHelpers>(getListMySigningHelpersQueryKey(), (mine) =>
          mine === undefined
            ? mine
            : { ...mine, items: mine.items.map((each) => (each.id === revoked.id ? revoked : each)) },
        );
        setConfirming(false);
      },
    },
  });
  const active = helper.status !== 'revoked';
  return (
    <Card aria-labelledby={titleId} className="max-w-3xl">
      <CardHeader className="flex flex-row flex-wrap items-center gap-3">
        <h3 id={titleId} className="font-semibold">
          {helper.name}
        </h3>
        <Badge tone={HELPER_STATUS_TONES[helper.status]}>{t(`devices.status.${helper.status}`)}</Badge>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        {revoke.error === null ? null : <ProblemAlert problem={revoke.error} />}
        <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-3">
          <Detail term={t('devices.details.lastSeen')}>
            {helper.lastSeenAt === undefined
              ? t('devices.details.neverSeen')
              : formatDateTime(helper.lastSeenAt, clock)}
          </Detail>
          <Detail term={t('devices.details.version')}>{helper.helperVersion ?? '—'}</Detail>
          <Detail term={t('helpers.paired')}>{formatDateTime(helper.pairedAt, clock)}</Detail>
        </dl>
        {!active ? null : confirming ? (
          <div role="group" aria-labelledby={`${titleId}-revoke`} className="flex flex-col gap-3">
            <p id={`${titleId}-revoke`} className="font-medium">
              {t('helpers.revokeQuestion', { name: helper.name })}
            </p>
            <div className="flex gap-3">
              <Button
                variant="danger"
                disabled={revoke.isPending}
                onClick={() => {
                  revoke.mutate({ deviceId: helper.id });
                }}
              >
                {revoke.isPending ? t('devices.revoking') : t('helpers.revokeConfirm')}
              </Button>
              <Button
                variant="secondary"
                disabled={revoke.isPending}
                onClick={() => {
                  setConfirming(false);
                }}
              >
                {t('common:actions.cancel')}
              </Button>
            </div>
          </div>
        ) : (
          <Button
            variant="ghost"
            className="w-fit text-danger"
            aria-label={t('helpers.revokeLabel', { name: helper.name })}
            onClick={() => {
              setConfirming(true);
            }}
          >
            {t('devices.revoke')}
          </Button>
        )}
      </CardContent>
    </Card>
  );
}

function Detail({ term, children }: { term: string; children: ReactNode }) {
  return (
    <div className="flex flex-col gap-1">
      <dt className="text-sm text-muted-foreground">{term}</dt>
      <dd>{children}</dd>
    </div>
  );
}
