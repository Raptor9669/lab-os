import { ApiProblem } from '@labos/api-client';
import {
  type BillPrefix,
  type BillPrefixList,
  getListBillPrefixesQueryKey,
  useListBillPrefixes,
  useSetBillPrefix,
} from '@labos/api-client/billing';
import { useOutcome } from '@labos/api-client/outcomes';
import {
  Alert,
  Badge,
  Button,
  Card,
  CardContent,
  CardHeader,
  Field,
  Input,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Fragment, useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { BillWordingCard } from './bill-wording';
import { BILLS_FEATURE, BillPermissions } from './permissions';

/** A prefix as the server takes it (server: BillPrefix). */
const PREFIX = /^[A-Z][A-Z0-9]{0,3}$/;

export function BillPrefixesPage() {
  const { t } = useTranslation('billing');
  useDocumentTitle(t('prefixes.title'));
  const canSetWording = useCan(BillPermissions.manageWording);
  return (
    <ScreenAccess feature={BILLS_FEATURE} permission={BillPermissions.managePrefixes}>
      <div className="flex flex-col gap-6">
        <BillPrefixes />
        {canSetWording ? <BillWordingCard /> : null}
      </div>
    </ScreenAccess>
  );
}

/** Each site's bill prefix and its next bill number, and a way to set the prefix until the site's first bill. */
function BillPrefixes() {
  const { t } = useTranslation(['billing', 'common']);
  const prefixes = useListBillPrefixes();
  const [editing, setEditing] = useState<string>();
  const [saved, setSaved] = useOutcome();

  return (
    <Card className="max-w-4xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('prefixes.title')}</h1>
        <p className="text-muted-foreground">{t('prefixes.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {saved === undefined ? null : <Alert tone="success">{saved}</Alert>}
        {prefixes.isError ? (
          <ProblemAlert problem={prefixes.error} onRetry={() => void prefixes.refetch()} />
        ) : prefixes.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('prefixes.columns.site')}</TableHeader>
                <TableHeader>{t('prefixes.columns.prefix')}</TableHeader>
                <TableHeader>{t('prefixes.columns.next')}</TableHeader>
                <TableHeader>
                  <span className="sr-only">{t('prefixes.columns.actions')}</span>
                </TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {prefixes.data.items.map((site) => (
                <Fragment key={site.siteId}>
                  <TableRow>
                    <TableCell>
                      {site.siteName} <span className="font-mono text-sm text-muted-foreground">{site.siteCode}</span>
                    </TableCell>
                    <TableCell>
                      {site.prefix === undefined ? (
                        <Badge tone="warning">{t('prefixes.none')}</Badge>
                      ) : (
                        <span className="font-mono">{site.prefix}</span>
                      )}
                    </TableCell>
                    <TableCell className="font-mono">{site.nextNumber ?? '—'}</TableCell>
                    <TableCell className="text-right">
                      {site.fixed ? (
                        <Badge tone="neutral">{t('prefixes.fixed')}</Badge>
                      ) : (
                        <Button
                          variant="ghost"
                          size="sm"
                          aria-label={t('prefixes.change', { site: site.siteName })}
                          onClick={() => {
                            setSaved(undefined);
                            setEditing(site.siteId);
                          }}
                        >
                          {t('prefixes.edit')}
                        </Button>
                      )}
                    </TableCell>
                  </TableRow>
                  {editing === site.siteId ? (
                    <TableRow>
                      <TableCell colSpan={4}>
                        <PrefixForm
                          site={site}
                          onCancel={() => {
                            setEditing(undefined);
                          }}
                          onSaved={(message) => {
                            setEditing(undefined);
                            setSaved(message);
                          }}
                        />
                      </TableCell>
                    </TableRow>
                  ) : null}
                </Fragment>
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  );
}

interface PrefixFormProps {
  site: BillPrefix;
  onCancel: () => void;
  onSaved: (message: string) => void;
}

type PrefixProblem = 'prefixFormat' | 'prefixTaken';

function PrefixForm({ site, onCancel, onSaved }: PrefixFormProps) {
  const { t } = useTranslation(['billing', 'common']);
  const id = useId();
  const input = useRef<HTMLInputElement>(null);
  const queryClient = useQueryClient();
  const [prefix, setPrefix] = useState(site.prefix ?? '');
  const [problem, setProblem] = useState<PrefixProblem>();
  const save = useSetBillPrefix({
    mutation: {
      onSuccess: (updated) => {
        queryClient.setQueryData<BillPrefixList>(getListBillPrefixesQueryKey(), (list) =>
          list === undefined
            ? list
            : { items: list.items.map((each) => (each.siteId === updated.siteId ? updated : each)) },
        );
        onSaved(t('prefixes.saved', { site: updated.siteName, prefix: updated.prefix ?? '' }));
      },
      onError: (error) => {
        if (error instanceof ApiProblem && error.errors.some((each) => each.field === 'prefix')) {
          setProblem(error.errors.some((each) => each.code === 'Taken') ? 'prefixTaken' : 'prefixFormat');
          input.current?.focus();
        }
      },
    },
  });
  const placed = save.error instanceof ApiProblem && save.error.errors.some((each) => each.field === 'prefix');

  useEffect(() => {
    input.current?.focus();
  }, []);

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-3 py-2"
      onSubmit={(event) => {
        event.preventDefault();
        const typed = prefix.trim().toUpperCase();
        if (!PREFIX.test(typed)) {
          setProblem('prefixFormat');
          input.current?.focus();
          return;
        }
        setProblem(undefined);
        save.mutate({ siteId: site.siteId, data: { prefix: typed } });
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {t('prefixes.form.title', { site: site.siteName })}
      </h2>
      {save.error === null || placed ? null : <ProblemAlert problem={save.error} />}
      <Field
        id={`${id}-prefix`}
        label={t('prefixes.form.prefix')}
        hint={t('prefixes.form.prefixHint')}
        error={problem === undefined ? undefined : t(`prefixes.validation.${problem}`)}
        required
      >
        {(control) => (
          <Input
            {...control}
            ref={input}
            value={prefix}
            maxLength={4}
            autoComplete="off"
            className="max-w-24 font-mono uppercase"
            onChange={(event) => {
              setPrefix(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="flex gap-3">
        <Button type="submit" disabled={save.isPending}>
          {save.isPending ? t('prefixes.form.saving') : t('prefixes.form.submit')}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t('prefixes.form.cancel')}
        </Button>
      </div>
    </form>
  );
}
