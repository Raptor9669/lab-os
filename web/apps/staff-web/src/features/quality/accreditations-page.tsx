import { newIdempotencyKey } from '@labos/api-client';
import { useListTests } from '@labos/api-client/catalog';
import { type Site, useListSites } from '@labos/api-client/platform';
import {
  type Accreditation,
  type AccreditationStatus,
  getListAccreditationsQueryKey,
  useAddAccreditation,
  useChangeAccreditation,
  useLiftAccreditationSuspension,
  useListAccreditations,
  useSetAccreditationScope,
  useSuspendAccreditation,
  useUploadAccreditationSymbol,
} from '@labos/api-client/quality';
import { formatDate, formatDateTime, parseDate } from '@labos/i18n';
import { Alert, Badge, Button, Card, CardContent, CardHeader, Field, Input, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { ACCREDITATION_FEATURE, QualityPermissions } from './permissions';

/** A certificate number as NABL prints it (server: Accreditation.CERTIFICATE). */
const CERTIFICATE = /^[A-Za-z0-9][A-Za-z0-9/-]{0,29}$/;
const MAX_CERTIFICATE = 30;
const MAX_REASON = 500;
/** The symbol's largest size (server: SymbolImage.MAX_BYTES); the server also checks its sides. */
const MAX_SYMBOL_BYTES = 256 * 1024;

const STATUS_TONES = {
  valid: 'success',
  'not-yet-valid': 'info',
  expired: 'warning',
  suspended: 'danger',
} as const satisfies Record<AccreditationStatus, 'success' | 'info' | 'warning' | 'danger'>;

/**
 * NABL symbol control (ADR-084), for the quality manager and the lab admin: each site's
 * accreditation, the symbol NABL issued, suspension, and the tests in its scope. A report prints the
 * symbol only when a test it holds is in scope, and marks the others.
 */
export function AccreditationsPage() {
  const { t } = useTranslation(['quality', 'common']);
  useDocumentTitle(t('accreditation.title'));
  const sites = useListSites();
  const accreditations = useListAccreditations();
  const canManage = useCan(QualityPermissions.manageAccreditations);
  const failed = sites.error ?? accreditations.error;
  return (
    <ScreenAccess feature={ACCREDITATION_FEATURE} permission={QualityPermissions.viewAccreditations}>
      <div className="flex max-w-5xl flex-col gap-6">
        <header className="flex flex-col gap-2">
          <h1 className="text-xl font-semibold">{t('accreditation.title')}</h1>
          <p className="max-w-prose text-muted-foreground">{t('accreditation.intro')}</p>
        </header>
        {failed !== null ? (
          <ProblemAlert
            problem={failed}
            onRetry={() => {
              void sites.refetch();
              void accreditations.refetch();
            }}
          />
        ) : sites.data === undefined || accreditations.data === undefined ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : (
          sites.data.items.map((site) => (
            <SiteAccreditation
              key={site.id}
              site={site}
              accreditation={accreditations.data.items.find((each) => each.site.id === site.id)}
              canManage={canManage}
            />
          ))
        )}
      </div>
    </ScreenAccess>
  );
}

function SiteAccreditation({
  site,
  accreditation,
  canManage,
}: {
  site: Site;
  accreditation: Accreditation | undefined;
  canManage: boolean;
}) {
  const { t } = useTranslation('quality');
  return (
    <Card>
      <CardHeader className="flex flex-col gap-1">
        <h2 className="text-lg font-semibold">{site.name}</h2>
        {accreditation === undefined ? (
          <p className="text-muted-foreground">{t('accreditation.none')}</p>
        ) : (
          <Summary accreditation={accreditation} />
        )}
      </CardHeader>
      {accreditation === undefined && !canManage ? null : (
        <CardContent className="flex flex-col gap-6">
          {accreditation === undefined ? (
            <DetailsForm siteId={site.id} />
          ) : canManage ? (
            <>
              <SymbolForm accreditation={accreditation} />
              <ScopeForm accreditation={accreditation} />
              <DetailsForm siteId={site.id} accreditation={accreditation} />
              <SuspensionForm accreditation={accreditation} />
            </>
          ) : (
            <ScopeList accreditation={accreditation} />
          )}
        </CardContent>
      )}
    </Card>
  );
}

function Summary({ accreditation }: { accreditation: Accreditation }) {
  const { t } = useTranslation('quality');
  const clock = useLabClock();
  return (
    <div className="flex flex-col gap-2">
      <p className="flex flex-wrap items-center gap-2">
        <span className="font-mono">{accreditation.certificateNumber}</span>
        <Badge tone={STATUS_TONES[accreditation.status]}>{t(`accreditation.status.${accreditation.status}`)}</Badge>
        <span className="text-muted-foreground">
          {t('accreditation.validity', {
            from: formatDate(accreditation.validFrom),
            until: formatDate(accreditation.validUntil),
          })}
        </span>
      </p>
      {accreditation.suspendedAt === undefined ? null : (
        <Alert tone="danger">
          {t('accreditation.suspension.notice', {
            at: formatDateTime(accreditation.suspendedAt, clock),
            reason: accreditation.suspensionReason ?? '',
          })}
        </Alert>
      )}
      {accreditation.symbol ? null : <Alert tone="warning">{t('accreditation.symbol.missing')}</Alert>}
      <p className="text-sm text-muted-foreground">
        {t('accreditation.scope.count', { count: accreditation.scope.length })}
      </p>
    </div>
  );
}

function useRefresh() {
  const queryClient = useQueryClient();
  return () => queryClient.invalidateQueries({ queryKey: getListAccreditationsQueryKey() });
}

const ifMatch = (accreditation: Accreditation) => ({ 'If-Match': `"${String(accreditation.version)}"` });

type DetailsField = 'certificateNumber' | 'validFrom' | 'validUntil';

/** Adds a site's accreditation, or changes its certificate and dates on renewal (REQ-QUAL-007). */
function DetailsForm({ siteId, accreditation }: { siteId: string; accreditation?: Accreditation }) {
  const { t } = useTranslation(['quality', 'common']);
  const id = useId();
  const refresh = useRefresh();
  const [key] = useState(newIdempotencyKey);
  const [certificate, setCertificate] = useState(accreditation?.certificateNumber ?? '');
  const [validFrom, setValidFrom] = useState(accreditation === undefined ? '' : formatDate(accreditation.validFrom));
  const [validUntil, setValidUntil] = useState(accreditation === undefined ? '' : formatDate(accreditation.validUntil));
  const [problems, setProblems] = useState<Partial<Record<DetailsField, string>>>({});
  const [done, setDone] = useState(false);
  const onSuccess = () => {
    setDone(true);
    void refresh();
  };
  const add = useAddAccreditation({ mutation: { onSuccess } });
  const change = useChangeAccreditation({ mutation: { onSuccess } });
  const pending = add.isPending || change.isPending;
  const error = add.error ?? change.error;
  const label = accreditation === undefined ? t('accreditation.details.add') : t('accreditation.details.change');
  return (
    <form
      noValidate
      aria-label={label}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        setDone(false);
        const from = parseDate(validFrom);
        const until = parseDate(validUntil);
        const found: Partial<Record<DetailsField, string>> = {};
        if (!CERTIFICATE.test(certificate.trim()))
          found.certificateNumber = t('accreditation.details.problems.certificate');
        if (from === undefined) found.validFrom = t('accreditation.details.problems.date');
        if (until === undefined) found.validUntil = t('accreditation.details.problems.date');
        else if (from !== undefined && until < from) found.validUntil = t('accreditation.details.problems.order');
        setProblems(found);
        if (Object.keys(found).length > 0 || from === undefined || until === undefined) return;
        const details = { certificateNumber: certificate.trim(), validFrom: from, validUntil: until };
        if (accreditation === undefined) {
          add.mutate({ data: { siteId, ...details }, headers: { 'Idempotency-Key': key } });
        } else {
          change.mutate({ accreditationId: accreditation.id, data: details, headers: ifMatch(accreditation) });
        }
      }}
    >
      <h3 className="font-semibold">{label}</h3>
      {error === null ? null : <ProblemAlert problem={error} />}
      {done && accreditation !== undefined ? <Alert tone="success">{t('accreditation.details.changed')}</Alert> : null}
      <div className="flex flex-wrap gap-4">
        <Field
          id={`${id}-certificate`}
          label={t('accreditation.details.certificate')}
          error={problems.certificateNumber}
          className="w-56"
          required
        >
          {(control) => (
            <Input
              {...control}
              value={certificate}
              maxLength={MAX_CERTIFICATE}
              autoComplete="off"
              onChange={(event) => {
                setCertificate(event.target.value);
              }}
            />
          )}
        </Field>
        <Field
          id={`${id}-from`}
          label={t('accreditation.details.validFrom')}
          hint={t('common:period.dateHint')}
          error={problems.validFrom}
          className="w-44"
          required
        >
          {(control) => (
            <Input
              {...control}
              value={validFrom}
              inputMode="numeric"
              autoComplete="off"
              onChange={(event) => {
                setValidFrom(event.target.value);
              }}
            />
          )}
        </Field>
        <Field
          id={`${id}-until`}
          label={t('accreditation.details.validUntil')}
          hint={t('common:period.dateHint')}
          error={problems.validUntil}
          className="w-44"
          required
        >
          {(control) => (
            <Input
              {...control}
              value={validUntil}
              inputMode="numeric"
              autoComplete="off"
              onChange={(event) => {
                setValidUntil(event.target.value);
              }}
            />
          )}
        </Field>
      </div>
      <div>
        <Button type="submit" disabled={pending}>
          {pending ? t('accreditation.saving') : label}
        </Button>
      </div>
    </form>
  );
}

/** Uploads the symbol NABL issued to the lab: a PNG of at most 256 KB (REQ-QUAL-007). */
function SymbolForm({ accreditation }: { accreditation: Accreditation }) {
  const { t } = useTranslation('quality');
  const id = useId();
  const refresh = useRefresh();
  const [file, setFile] = useState<File>();
  const [problem, setProblem] = useState<string>();
  const [done, setDone] = useState(false);
  const upload = useUploadAccreditationSymbol({
    mutation: {
      onSuccess: () => {
        setDone(true);
        void refresh();
      },
    },
  });
  return (
    <form
      noValidate
      aria-label={t('accreditation.symbol.title')}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        setDone(false);
        const refusal =
          file === undefined
            ? t('accreditation.symbol.problems.missing')
            : file.type !== 'image/png'
              ? t('accreditation.symbol.problems.type')
              : file.size > MAX_SYMBOL_BYTES
                ? t('accreditation.symbol.problems.size')
                : undefined;
        setProblem(refusal);
        if (refusal !== undefined || file === undefined) return;
        upload.mutate({ accreditationId: accreditation.id, data: { file }, headers: ifMatch(accreditation) });
      }}
    >
      <h3 className="font-semibold">{t('accreditation.symbol.title')}</h3>
      {upload.error === null ? null : <ProblemAlert problem={upload.error} />}
      {done ? <Alert tone="success">{t('accreditation.symbol.uploaded')}</Alert> : null}
      <Field
        id={`${id}-symbol`}
        label={accreditation.symbol ? t('accreditation.symbol.replace') : t('accreditation.symbol.file')}
        hint={t('accreditation.symbol.hint')}
        error={problem}
        className="w-96"
        required
      >
        {(control) => (
          <Input
            {...control}
            type="file"
            accept="image/png"
            disabled={upload.isPending}
            onChange={(event) => {
              setProblem(undefined);
              setFile(event.target.files?.[0]);
            }}
          />
        )}
      </Field>
      <div>
        <Button type="submit" disabled={upload.isPending}>
          {upload.isPending ? t('accreditation.saving') : t('accreditation.symbol.upload')}
        </Button>
      </div>
    </form>
  );
}

/** Suspends the accreditation, so reports claim nothing, or lifts a suspension (REQ-QUAL-007). */
function SuspensionForm({ accreditation }: { accreditation: Accreditation }) {
  const { t } = useTranslation('quality');
  const id = useId();
  const refresh = useRefresh();
  const [reason, setReason] = useState('');
  const [problem, setProblem] = useState<string>();
  const onSuccess = () => {
    setReason('');
    void refresh();
  };
  const suspend = useSuspendAccreditation({ mutation: { onSuccess } });
  const lift = useLiftAccreditationSuspension({ mutation: { onSuccess } });
  if (accreditation.suspendedAt !== undefined) {
    return (
      <div className="flex flex-col gap-2 rounded-lg border border-border p-4">
        <h3 className="font-semibold">{t('accreditation.suspension.lift')}</h3>
        {lift.error === null ? null : <ProblemAlert problem={lift.error} />}
        <div>
          <Button
            variant="secondary"
            disabled={lift.isPending}
            onClick={() => {
              lift.mutate({ accreditationId: accreditation.id, headers: ifMatch(accreditation) });
            }}
          >
            {lift.isPending ? t('accreditation.saving') : t('accreditation.suspension.lift')}
          </Button>
        </div>
      </div>
    );
  }
  return (
    <form
      noValidate
      aria-label={t('accreditation.suspension.title')}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const given = reason.trim();
        setProblem(given === '' ? t('accreditation.suspension.problems.reason') : undefined);
        if (given === '') return;
        suspend.mutate({ accreditationId: accreditation.id, data: { reason: given }, headers: ifMatch(accreditation) });
      }}
    >
      <h3 className="font-semibold">{t('accreditation.suspension.title')}</h3>
      <p className="max-w-prose text-sm text-muted-foreground">{t('accreditation.suspension.intro')}</p>
      {suspend.error === null ? null : <ProblemAlert problem={suspend.error} />}
      <Field id={`${id}-reason`} label={t('accreditation.suspension.reason')} error={problem} required>
        {(control) => (
          <Textarea
            {...control}
            value={reason}
            maxLength={MAX_REASON}
            rows={2}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      <div>
        <Button type="submit" variant="danger" disabled={suspend.isPending}>
          {suspend.isPending ? t('accreditation.saving') : t('accreditation.suspension.suspend')}
        </Button>
      </div>
    </form>
  );
}

/** Picks the tests in scope from the lab's tests (REQ-QUAL-008); the server keeps when each came and went. */
function ScopeForm({ accreditation }: { accreditation: Accreditation }) {
  const { t } = useTranslation(['quality', 'common']);
  const id = useId();
  const refresh = useRefresh();
  const tests = useListTests();
  const [chosen, setChosen] = useState(() => new Set(accreditation.scope.map((item) => item.test.id)));
  const [filter, setFilter] = useState('');
  const [done, setDone] = useState(false);
  const save = useSetAccreditationScope({
    mutation: {
      onSuccess: () => {
        setDone(true);
        void refresh();
      },
    },
  });
  const orderable = (tests.data?.items ?? [])
    .filter((test) => test.activeVersion !== undefined)
    .sort((a, b) => a.name.localeCompare(b.name));
  const query = filter.trim().toLowerCase();
  const shown = orderable.filter((test) => query === '' || `${test.code} ${test.name}`.toLowerCase().includes(query));
  return (
    <form
      noValidate
      aria-label={t('accreditation.scope.title')}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        setDone(false);
        save.mutate({
          accreditationId: accreditation.id,
          data: { testIds: [...chosen] },
          headers: ifMatch(accreditation),
        });
      }}
    >
      <h3 className="font-semibold">{t('accreditation.scope.title')}</h3>
      <p className="max-w-prose text-sm text-muted-foreground">{t('accreditation.scope.intro')}</p>
      {save.error === null ? null : <ProblemAlert problem={save.error} />}
      {done ? <Alert tone="success">{t('accreditation.scope.saved', { count: chosen.size })}</Alert> : null}
      {tests.isError ? (
        <ProblemAlert problem={tests.error} onRetry={() => void tests.refetch()} />
      ) : tests.isPending ? (
        <p className="text-muted-foreground">{t('common:status.loading')}</p>
      ) : (
        <>
          <Field id={`${id}-filter`} label={t('accreditation.scope.filter')} className="w-72">
            {(control) => (
              <Input
                {...control}
                type="search"
                value={filter}
                autoComplete="off"
                onChange={(event) => {
                  setFilter(event.target.value);
                }}
              />
            )}
          </Field>
          <fieldset className="flex max-h-80 flex-col gap-1 overflow-y-auto">
            <legend className="sr-only">{t('accreditation.scope.title')}</legend>
            {shown.map((test) => (
              <label key={test.id} htmlFor={`${id}-${test.id}`} className="flex items-center gap-2 text-sm">
                <input
                  id={`${id}-${test.id}`}
                  type="checkbox"
                  className="size-4 accent-primary"
                  checked={chosen.has(test.id)}
                  onChange={(event) => {
                    const next = new Set(chosen);
                    if (event.target.checked) next.add(test.id);
                    else next.delete(test.id);
                    setChosen(next);
                  }}
                />
                <span className="font-mono">{test.code}</span> {test.name}
              </label>
            ))}
          </fieldset>
        </>
      )}
      <Removed accreditation={accreditation} />
      <div>
        <Button type="submit" disabled={save.isPending || tests.isPending}>
          {save.isPending ? t('accreditation.saving') : t('accreditation.scope.save')}
        </Button>
      </div>
    </form>
  );
}

/** The scope as a signatory sees it: which tests reports may claim. */
function ScopeList({ accreditation }: { accreditation: Accreditation }) {
  const { t } = useTranslation('quality');
  return (
    <div className="flex flex-col gap-2">
      <h3 className="font-semibold">{t('accreditation.scope.title')}</h3>
      {accreditation.scope.length === 0 ? (
        <p className="text-muted-foreground">{t('accreditation.scope.empty')}</p>
      ) : (
        <ul className="flex flex-col gap-1 text-sm">
          {accreditation.scope.map((item) => (
            <li key={item.test.id}>
              <span className="font-mono">{item.test.code}</span> {item.test.name}
            </li>
          ))}
        </ul>
      )}
      <Removed accreditation={accreditation} />
    </div>
  );
}

function Removed({ accreditation }: { accreditation: Accreditation }) {
  const { t } = useTranslation('quality');
  const clock = useLabClock();
  if (accreditation.removed.length === 0) return null;
  return (
    <details className="text-sm">
      <summary className="cursor-pointer">
        {t('accreditation.scope.removed', { count: accreditation.removed.length })}
      </summary>
      <ul className="mt-2 flex flex-col gap-1">
        {accreditation.removed.map((item) => (
          <li key={`${item.test.id}-${item.addedAt}`}>
            {t('accreditation.scope.removedItem', {
              test: item.test.name ?? item.test.code ?? item.test.id,
              added: formatDateTime(item.addedAt, clock),
              removed: item.removedAt === undefined ? '' : formatDateTime(item.removedAt, clock),
            })}
          </li>
        ))}
      </ul>
    </details>
  );
}
