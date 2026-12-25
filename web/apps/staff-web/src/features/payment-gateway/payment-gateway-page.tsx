import { ApiProblem } from '@labos/api-client';
import {
  type ConnectedPaymentGateway,
  getGetPaymentGatewayQueryKey,
  type PaymentProvider,
  useConnectPaymentGateway,
  useDisconnectPaymentGateway,
  useGetPaymentGateway,
} from '@labos/api-client/integration';
import { useOutcome } from '@labos/api-client/outcomes';
import { formatDateTime } from '@labos/i18n';
import { Alert, Button, Card, CardContent, CardHeader, ChoiceGroup, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { type ReactNode, type SyntheticEvent, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { PaymentGatewayPermissions } from './permissions';

/** The secrets each provider needs, by the name the server knows them by (server: PaymentGatewayAdapter). */
const SECRETS: Record<PaymentProvider, readonly 'webhookSecret'[]> = {
  simulator: ['webhookSecret'],
};

/** The codes the server gives a field it can't take, which the page explains. */
const FIELD_CODES = ['Required', 'Format', 'Size', 'Unavailable'] as const;
type FieldCode = (typeof FIELD_CODES)[number];

function isFieldCode(code: string | undefined): code is FieldCode {
  return FIELD_CODES.some((known) => known === code);
}

export function PaymentGatewayPage() {
  const { t } = useTranslation('billing');
  useDocumentTitle(t('gateway.title'));
  return (
    <ScreenAccess permission={PaymentGatewayPermissions.manage}>
      <PaymentGateway />
    </ScreenAccess>
  );
}

/** The lab's own payment gateway (ADR-062): connecting it, replacing it, and disconnecting it. */
function PaymentGateway() {
  const { t } = useTranslation(['billing', 'common']);
  const settings = useGetPaymentGateway();
  const [done, setDone] = useOutcome();

  return (
    <div className="flex max-w-3xl flex-col gap-6">
      <Card>
        <CardHeader className="flex flex-col gap-2">
          <h1 className="text-xl font-semibold">{t('gateway.title')}</h1>
          <p className="text-muted-foreground">{t('gateway.intro')}</p>
        </CardHeader>
        <CardContent className="flex flex-col gap-4">
          {done === undefined ? null : <Alert tone="success">{done}</Alert>}
          {settings.isError ? (
            <ProblemAlert problem={settings.error} onRetry={() => void settings.refetch()} />
          ) : settings.isPending ? (
            <p aria-busy className="text-muted-foreground">
              {t('common:status.loading')}
            </p>
          ) : settings.data.connected === undefined ? (
            <p className="text-muted-foreground">{t('gateway.none')}</p>
          ) : (
            <Connected gateway={settings.data.connected} onDisconnected={setDone} />
          )}
        </CardContent>
      </Card>
      {settings.data === undefined ? null : settings.data.providers.length === 0 ? (
        <p className="text-muted-foreground">{t('gateway.noProviders')}</p>
      ) : (
        <Connect
          providers={settings.data.providers}
          replacing={settings.data.connected !== undefined}
          onConnected={setDone}
        />
      )}
    </div>
  );
}

function Connected({
  gateway,
  onDisconnected,
}: {
  gateway: ConnectedPaymentGateway;
  onDisconnected: (message: string) => void;
}) {
  const { t } = useTranslation('billing');
  const clock = useLabClock();
  const connectedAt = formatDateTime(gateway.connectedAt, clock);
  return (
    <div className="flex flex-col gap-4">
      <dl className="grid gap-x-6 gap-y-4 sm:grid-cols-2">
        <Detail term={t('gateway.provider')}>{t(`gateway.providers.${gateway.provider}`)}</Detail>
        <Detail term={t('gateway.payeeVpa')}>
          <span className="font-mono">{gateway.payeeVpa}</span>
        </Detail>
        <Detail term={t('gateway.payeeName')}>{gateway.payeeName}</Detail>
        <Detail term={t('gateway.connectedAt')}>
          {gateway.connectedBy === undefined
            ? connectedAt
            : t('gateway.connectedBy', { time: connectedAt, name: gateway.connectedBy })}
        </Detail>
      </dl>
      <div className="flex flex-col gap-1">
        <p className="text-sm text-muted-foreground">{t('gateway.webhook')}</p>
        <p className="font-mono text-sm break-all">{window.location.origin + gateway.webhookPath}</p>
        <p className="text-sm text-muted-foreground">{t('gateway.webhookHint')}</p>
      </div>
      <Disconnect onDisconnected={onDisconnected} />
    </div>
  );
}

/** Disconnecting takes a second press, since the desk then makes no more QRs. */
function Disconnect({ onDisconnected }: { onDisconnected: (message: string) => void }) {
  const { t } = useTranslation(['billing', 'common']);
  const queryClient = useQueryClient();
  const [confirming, setConfirming] = useState(false);
  const disconnect = useDisconnectPaymentGateway({
    mutation: {
      onSuccess: () => {
        onDisconnected(t('gateway.disconnect.done'));
        void queryClient.invalidateQueries({ queryKey: getGetPaymentGatewayQueryKey() });
      },
    },
  });
  if (!confirming) {
    return (
      <Button
        variant="secondary"
        className="w-fit"
        onClick={() => {
          setConfirming(true);
        }}
      >
        {t('gateway.disconnect.start')}
      </Button>
    );
  }
  return (
    <div className="flex flex-col gap-2">
      <p className="text-sm">{t('gateway.disconnect.confirm')}</p>
      <div className="flex gap-2">
        <Button
          variant="primary"
          disabled={disconnect.isPending}
          onClick={() => {
            disconnect.mutate();
          }}
        >
          {t('gateway.disconnect.submit')}
        </Button>
        <Button
          variant="ghost"
          onClick={() => {
            setConfirming(false);
          }}
        >
          {t('common:actions.cancel')}
        </Button>
      </div>
      {disconnect.error === null ? null : <ProblemAlert problem={disconnect.error} />}
    </div>
  );
}

interface ConnectProps {
  providers: readonly PaymentProvider[];
  replacing: boolean;
  onConnected: (message: string) => void;
}

/** Connects a gateway, or replaces the connected one; its secrets go once and are never shown. */
function Connect({ providers, replacing, onConnected }: ConnectProps) {
  const { t } = useTranslation(['billing', 'common']);
  const queryClient = useQueryClient();
  const [provider, setProvider] = useState<PaymentProvider | undefined>(
    providers.length === 1 ? providers[0] : undefined,
  );
  const [payeeVpa, setPayeeVpa] = useState('');
  const [payeeName, setPayeeName] = useState('');
  const [secrets, setSecrets] = useState<Record<string, string>>({});
  const connect = useConnectPaymentGateway({
    mutation: {
      onSuccess: (settings) => {
        setSecrets({});
        queryClient.setQueryData(getGetPaymentGatewayQueryKey(), settings);
        onConnected(t('gateway.connect.done'));
      },
    },
  });
  const fieldError = (field: string) => {
    const code = connect.error instanceof ApiProblem ? connect.error.errorFor(field) : undefined;
    return code === undefined
      ? undefined
      : isFieldCode(code)
        ? t(`gateway.errors.${code}`)
        : t('common:errors.fallback');
  };
  const placed = connect.error instanceof ApiProblem && connect.error.errors.length > 0;

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    if (provider === undefined) return;
    const needed = Object.fromEntries(SECRETS[provider].map((name) => [name, secrets[name] ?? '']));
    connect.mutate({ data: { provider, payeeVpa: payeeVpa.trim(), payeeName: payeeName.trim(), secrets: needed } });
  };

  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h2 className="text-lg font-semibold">
          {replacing ? t('gateway.connect.replaceTitle') : t('gateway.connect.title')}
        </h2>
        <p className="text-muted-foreground">{t('gateway.connect.body')}</p>
      </CardHeader>
      <CardContent>
        <form noValidate className="flex flex-col gap-4" onSubmit={submit}>
          {connect.error === null || placed ? null : <ProblemAlert problem={connect.error} />}
          <ChoiceGroup<PaymentProvider>
            name="payment-gateway-provider"
            legend={t('gateway.provider')}
            choices={providers.map((value) => ({ value, label: t(`gateway.providers.${value}`) }))}
            value={provider}
            onChange={setProvider}
            error={fieldError('provider')}
            required
          />
          <Field
            id="payment-gateway-vpa"
            label={t('gateway.payeeVpa')}
            hint={t('gateway.payeeVpaHint')}
            error={fieldError('payeeVpa')}
            required
            className="max-w-md"
          >
            {(control) => (
              <Input
                {...control}
                value={payeeVpa}
                autoComplete="off"
                className="font-mono"
                onChange={(event) => {
                  setPayeeVpa(event.target.value);
                }}
              />
            )}
          </Field>
          <Field
            id="payment-gateway-name"
            label={t('gateway.payeeName')}
            error={fieldError('payeeName')}
            required
            className="max-w-md"
          >
            {(control) => (
              <Input
                {...control}
                value={payeeName}
                maxLength={100}
                onChange={(event) => {
                  setPayeeName(event.target.value);
                }}
              />
            )}
          </Field>
          {provider === undefined
            ? null
            : SECRETS[provider].map((name) => (
                <Field
                  key={name}
                  id={`payment-gateway-${name}`}
                  label={t(`gateway.connect.secrets.${name}`)}
                  hint={t('gateway.connect.secretHint')}
                  error={fieldError(name)}
                  required
                  className="max-w-md"
                >
                  {(control) => (
                    <Input
                      {...control}
                      type="password"
                      autoComplete="off"
                      value={secrets[name] ?? ''}
                      onChange={(event) => {
                        setSecrets((current) => ({ ...current, [name]: event.target.value }));
                      }}
                    />
                  )}
                </Field>
              ))}
          <Button type="submit" className="w-fit" disabled={connect.isPending || provider === undefined}>
            {connect.isPending ? t('gateway.connect.submitting') : t('gateway.connect.submit')}
          </Button>
        </form>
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
