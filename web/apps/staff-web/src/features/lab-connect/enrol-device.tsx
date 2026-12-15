import { newIdempotencyKey } from '@labos/api-client';
import { type EnrolmentCode, useCreateEnrolmentCode } from '@labos/api-client/connect';
import { type Site, useListSites } from '@labos/api-client/platform';
import { formatDateTime } from '@labos/i18n';
import { Button, Card, CardContent, CardHeader, Field, Input, Select } from '@labos/ui';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';

/** The longest name a device may have (server: Device). */
const NAME_LENGTH = 60;

interface EnrolDeviceProps {
  /** Closes the card, once the code is used or no longer wanted. */
  onClose: () => void;
}

/**
 * Makes a one-time code for a new PC at a site, then shows it with the lab's ID and the command
 * that enrols Lab Connect with them (ADR-042). The code is shown only here: the server keeps its
 * hash alone.
 */
export function EnrolDevice({ onClose }: EnrolDeviceProps) {
  const { t } = useTranslation(['connect', 'common']);
  const titleId = useId();
  const [made, setMade] = useState<EnrolmentCode>();

  return (
    <Card aria-labelledby={titleId} className="max-w-3xl">
      <CardHeader className="flex flex-col gap-2">
        <h2 id={titleId} className="text-lg font-semibold">
          {made === undefined ? t('enrol.title') : t('enrol.codeTitle', { name: made.deviceName })}
        </h2>
        {made === undefined ? <p className="text-muted-foreground">{t('enrol.intro')}</p> : null}
      </CardHeader>
      <CardContent>
        {made === undefined ? <CodeForm onMade={setMade} onCancel={onClose} /> : <Code made={made} onDone={onClose} />}
      </CardContent>
    </Card>
  );
}

type NameProblem = 'nameRequired';

interface CodeFormProps {
  onMade: (made: EnrolmentCode) => void;
  onCancel: () => void;
}

/** The form, once the sites a PC can be at are known. */
function CodeForm(props: CodeFormProps) {
  const { t } = useTranslation('common');
  const sites = useListSites();
  if (sites.isError) return <ProblemAlert problem={sites.error} onRetry={() => void sites.refetch()} />;
  if (sites.isPending) return <p className="text-muted-foreground">{t('status.loading')}</p>;
  return <CodeFields {...props} sites={sites.data.items.filter((site) => site.status === 'active')} />;
}

function CodeFields({ onMade, onCancel, sites }: CodeFormProps & { sites: Site[] }) {
  const { t } = useTranslation(['connect', 'common']);
  const id = useId();
  const nameInput = useRef<HTMLInputElement>(null);
  const [siteId, setSiteId] = useState(sites[0]?.id);
  const [name, setName] = useState('');
  const [problem, setProblem] = useState<NameProblem>();
  const make = useCreateEnrolmentCode({ mutation: { onSuccess: onMade } });

  useEffect(() => {
    nameInput.current?.focus();
  }, []);

  return (
    <form
      noValidate
      className="flex flex-col gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        const deviceName = name.trim();
        if (deviceName === '') {
          setProblem('nameRequired');
          nameInput.current?.focus();
          return;
        }
        if (siteId === undefined) return;
        setProblem(undefined);
        // A key for each attempt, not each form: the code is only in the response that made it, so
        // a replayed response could not show it. An unused code expires on its own.
        make.mutate({
          data: { siteId, deviceName },
          headers: { 'Idempotency-Key': newIdempotencyKey() },
        });
      }}
    >
      {make.error === null ? null : <ProblemAlert problem={make.error} />}
      <Field id={`${id}-site`} label={t('enrol.site')} required>
        {(control) => (
          <Select
            {...control}
            className="max-w-md"
            value={siteId ?? ''}
            onChange={(event) => {
              setSiteId(event.target.value);
            }}
          >
            {sites.map((site) => (
              <option key={site.id} value={site.id}>
                {site.name}
              </option>
            ))}
          </Select>
        )}
      </Field>
      <Field
        id={`${id}-name`}
        label={t('enrol.name')}
        hint={t('enrol.nameHint')}
        error={problem === undefined ? undefined : t(`validation.${problem}`)}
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
      <div className="flex gap-3">
        <Button type="submit" disabled={make.isPending || siteId === undefined}>
          {make.isPending ? t('enrol.submitting') : t('enrol.submit')}
        </Button>
        <Button variant="secondary" disabled={make.isPending} onClick={onCancel}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}

function Code({ made, onDone }: { made: EnrolmentCode; onDone: () => void }) {
  const { t } = useTranslation('connect');
  const clock = useLabClock();
  const done = useRef<HTMLButtonElement>(null);
  const command = `lab-connect enrol --server ${window.location.origin} --lab ${made.lab} --code ${made.code ?? ''}`;

  useEffect(() => {
    done.current?.focus();
  }, []);

  return (
    <div className="flex flex-col gap-4">
      <dl className="grid gap-x-6 gap-y-4 sm:grid-cols-2">
        <div className="flex flex-col gap-1">
          <dt className="text-sm text-muted-foreground">{t('enrol.lab')}</dt>
          <dd className="font-mono text-lg">{made.lab}</dd>
        </div>
        <div className="flex flex-col gap-1">
          <dt className="text-sm text-muted-foreground">{t('enrol.code')}</dt>
          <dd className="font-mono text-lg tracking-wider">{made.code}</dd>
        </div>
      </dl>
      <p>{t('enrol.expires', { time: formatDateTime(made.expiresAt, clock) })}</p>
      <div className="flex flex-col gap-1">
        <p className="text-sm text-muted-foreground">{t('enrol.command')}</p>
        <pre className="rounded-md bg-muted px-3 py-2 text-sm break-all whitespace-pre-wrap">
          <code>{command}</code>
        </pre>
      </div>
      <Button ref={done} className="w-fit" onClick={onDone}>
        {t('enrol.done')}
      </Button>
    </div>
  );
}
