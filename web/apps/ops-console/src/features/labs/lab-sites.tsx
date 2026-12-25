import { useOutcome } from '@labos/api-client/outcomes';
import {
  getListLabSitesQueryKey,
  type LabSite,
  useAddLabSite,
  useChangeLabSite,
  useListLabSites,
} from '@labos/api-client/saas';
import { newIdempotencyKey } from '@labos/api-client';
import {
  Alert,
  Badge,
  Button,
  Card,
  CardContent,
  CardHeader,
  CardTitle,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { LabPermissions } from './permissions';
import { MAX_SITE_NAME, PINCODE, SITE_CODE, STATE_CODE } from './site-rules';
import { TextField } from './text-field';

/** A lab's sites (REQ-PLAT-031, ADR-146): adding a branch, and renaming, moving, closing or opening one. */
export function LabSites({ labId }: { labId: string }) {
  const { t } = useTranslation(['ops', 'common']);
  const headingId = useId();
  const queryClient = useQueryClient();
  const canManage = useCan(LabPermissions.manageSites);
  const sites = useListLabSites(labId);
  const [form, setForm] = useState<LabSite | 'new'>();
  const [done, setDone] = useOutcome();
  const open = (which: LabSite | 'new') => {
    setDone(undefined);
    setForm(which);
  };
  return (
    <Card aria-labelledby={headingId}>
      <CardHeader>
        <CardTitle id={headingId}>{t('lab.sites.title')}</CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {sites.isError ? (
          <ProblemAlert problem={sites.error} onRetry={() => void sites.refetch()} />
        ) : sites.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('lab.sites.columns.site')}</TableHeader>
                <TableHeader>{t('lab.sites.columns.place')}</TableHeader>
                <TableHeader>{t('lab.sites.columns.status')}</TableHeader>
                {canManage ? <TableHeader>{t('lab.sites.columns.action')}</TableHeader> : null}
              </tr>
            </TableHead>
            <TableBody>
              {sites.data.items.map((site) => (
                <TableRow key={site.id}>
                  <TableCell>
                    {site.name} <span className="block font-mono text-sm text-muted-foreground">{site.code}</span>
                  </TableCell>
                  <TableCell>
                    {site.stateCode} {site.pincode}{' '}
                    <span className="block text-sm text-muted-foreground">{site.rules}</span>
                  </TableCell>
                  <TableCell>
                    <Badge tone={site.status === 'active' ? 'success' : 'neutral'}>
                      {t(`lab.sites.statuses.${site.status}`)}
                    </Badge>
                  </TableCell>
                  {canManage ? (
                    <TableCell>
                      <Button
                        size="sm"
                        variant="secondary"
                        aria-label={t('lab.sites.changeLabel', { name: site.name })}
                        onClick={() => {
                          open(site);
                        }}
                      >
                        {t('lab.sites.change')}
                      </Button>
                    </TableCell>
                  ) : null}
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
        {form === undefined ? (
          canManage ? (
            <Button
              variant="secondary"
              className="w-fit"
              onClick={() => {
                open('new');
              }}
            >
              {t('lab.sites.add')}
            </Button>
          ) : null
        ) : (
          <SiteForm
            key={form === 'new' ? form : `${form.id} ${String(form.version)}`}
            labId={labId}
            site={form === 'new' ? undefined : form}
            onDone={(message) => {
              void queryClient.invalidateQueries({ queryKey: getListLabSitesQueryKey(labId) });
              setForm(undefined);
              setDone(message);
            }}
            onCancel={() => {
              setForm(undefined);
            }}
          />
        )}
      </CardContent>
    </Card>
  );
}

type SiteField = 'code' | 'name' | 'stateCode' | 'pincode';

interface SiteFormProps {
  labId: string;
  /** The site to change; a new one without it. */
  site: LabSite | undefined;
  onDone: (message: string) => void;
  onCancel: () => void;
}

function SiteForm({ labId, site, onDone, onCancel }: SiteFormProps) {
  const { t } = useTranslation('ops');
  const id = useId();
  const [values, setValues] = useState<Record<SiteField, string>>({
    code: site?.code ?? '',
    name: site?.name ?? '',
    stateCode: site?.stateCode ?? '',
    pincode: site?.pincode ?? '',
  });
  const [closed, setClosed] = useState(site?.status === 'closed');
  const [problems, setProblems] = useState<Partial<Record<SiteField, string>>>({});
  const [idempotencyKey, setIdempotencyKey] = useState(newIdempotencyKey);
  const add = useAddLabSite({
    mutation: {
      onSuccess: ({ name }) => {
        onDone(t('lab.sites.added', { name }));
      },
    },
  });
  const change = useChangeLabSite({
    mutation: {
      onSuccess: ({ name }) => {
        onDone(t('lab.sites.changed', { name }));
      },
    },
  });
  const problem = add.error ?? change.error;
  const pending = add.isPending || change.isPending;
  const title = site === undefined ? t('lab.sites.addTitle') : t('lab.sites.changeTitle', { name: site.name });

  const submit = () => {
    const code = values.code.trim();
    const place = { name: values.name.trim(), stateCode: values.stateCode.trim(), pincode: values.pincode.trim() };
    const found: Partial<Record<SiteField, string>> = {
      ...(site !== undefined || SITE_CODE.test(code) ? {} : { code: t('setUp.problems.siteCode') }),
      ...(place.name === '' ? { name: t('setUp.problems.required') } : {}),
      ...(STATE_CODE.test(place.stateCode) ? {} : { stateCode: t('setUp.problems.stateCode') }),
      ...(PINCODE.test(place.pincode) ? {} : { pincode: t('setUp.problems.pincode') }),
    };
    setProblems(found);
    if (Object.keys(found).length > 0) return;
    if (site === undefined) {
      add.mutate({ labId, data: { code, ...place }, headers: { 'Idempotency-Key': idempotencyKey } });
    } else {
      change.mutate({
        labId,
        siteId: site.id,
        data: { ...place, status: closed ? 'closed' : 'active' },
        headers: { 'If-Match': `"${String(site.version)}"` },
      });
    }
  };

  const text = (field: SiteField, props: { label: string; hint?: string; maxLength: number; mono?: boolean }) => (
    <TextField
      {...props}
      id={`${id}-${field}`}
      value={values[field]}
      error={problems[field]}
      onChange={(value) => {
        setValues((current) => ({ ...current, [field]: value }));
        // Changed details are another request; the same ones sent again after a lost reply aren't.
        setIdempotencyKey(newIdempotencyKey());
      }}
    />
  );
  return (
    <form
      noValidate
      aria-label={title}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      <h3 className="font-medium">{title}</h3>
      {site === undefined
        ? text('code', { label: t('setUp.siteCode'), hint: t('setUp.siteCodeHint'), maxLength: 6, mono: true })
        : null}
      {text('name', { label: t('setUp.siteName'), maxLength: MAX_SITE_NAME })}
      {text('stateCode', { label: t('setUp.stateCode'), hint: t('setUp.stateCodeHint'), maxLength: 5, mono: true })}
      {site !== undefined && values.stateCode.trim() !== site.stateCode ? (
        <Alert tone="warning">{t('lab.sites.stateWarning')}</Alert>
      ) : null}
      {text('pincode', { label: t('setUp.pincode'), maxLength: 6, mono: true })}
      {site === undefined ? null : (
        <label className="flex items-start gap-2">
          <input
            type="checkbox"
            className="mt-1 size-4 accent-primary"
            checked={closed}
            onChange={(event) => {
              setClosed(event.target.checked);
            }}
          />
          <span>
            {t('lab.sites.closed')}{' '}
            <span className="block text-sm text-muted-foreground">{t('lab.sites.closedHint')}</span>
          </span>
        </label>
      )}
      {problem === null ? null : <ProblemAlert problem={problem} />}
      <div className="flex gap-2">
        <Button type="submit" disabled={pending}>
          {pending ? t('lab.sites.saving') : t('lab.sites.save')}
        </Button>
        <Button variant="secondary" disabled={pending} onClick={onCancel}>
          {t('lab.sites.cancel')}
        </Button>
      </div>
    </form>
  );
}
