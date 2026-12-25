import { ApiProblem } from '@labos/api-client';
import {
  type BillWording,
  type BillWordingList,
  getListBillWordingsQueryKey,
  useListBillWordings,
  useSetBillWording,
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
  Textarea,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Fragment, useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** A Services Accounting Code, and the closing words, as the server takes them (server: BillWordings). */
const SAC_CODE = /^99[0-9]{2,4}$/;
const SAC_LENGTH = 6;
const MAX_STATEMENT = 300;
const MAX_STATEMENT_LINES = 4;

/**
 * What each site's bills say of the lab besides its name (ADR-135): the address and GSTIN, which are
 * the site's own details, and the accounting code and closing words the lab's accountant advises.
 */
export function BillWordingCard() {
  const { t } = useTranslation(['billing', 'common']);
  const id = useId();
  const wordings = useListBillWordings();
  const [editing, setEditing] = useState<string>();
  const [saved, setSaved] = useOutcome();

  return (
    <Card aria-labelledby={`${id}-title`} className="max-w-4xl">
      <CardHeader className="flex flex-col gap-2">
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('wording.title')}
        </h2>
        <p className="text-muted-foreground">{t('wording.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {saved === undefined ? null : <Alert tone="success">{saved}</Alert>}
        {wordings.isError ? (
          <ProblemAlert problem={wordings.error} onRetry={() => void wordings.refetch()} />
        ) : wordings.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('wording.columns.site')}</TableHeader>
                <TableHeader>{t('wording.columns.details')}</TableHeader>
                <TableHeader>{t('wording.columns.sacCode')}</TableHeader>
                <TableHeader>{t('wording.columns.statement')}</TableHeader>
                <TableHeader>
                  <span className="sr-only">{t('prefixes.columns.actions')}</span>
                </TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {wordings.data.items.map((site) => (
                <Fragment key={site.siteId}>
                  <TableRow>
                    <TableCell>
                      {site.siteName} <span className="font-mono text-sm text-muted-foreground">{site.siteCode}</span>
                    </TableCell>
                    <TableCell className="text-sm">
                      {site.address === undefined ? (
                        <Badge tone="warning">{t('wording.noAddress')}</Badge>
                      ) : (
                        <span className="whitespace-pre-line">{site.address}</span>
                      )}
                      {site.gstin === undefined ? null : (
                        <span className="block font-mono">
                          {t('supplier.gstin')} {site.gstin}
                        </span>
                      )}
                    </TableCell>
                    <TableCell className="font-mono">{site.sacCode ?? '—'}</TableCell>
                    <TableCell className="text-sm whitespace-pre-line">{site.statement ?? '—'}</TableCell>
                    <TableCell className="text-right">
                      <Button
                        variant="ghost"
                        size="sm"
                        aria-label={t('wording.change', { site: site.siteName })}
                        onClick={() => {
                          setSaved(undefined);
                          setEditing(site.siteId);
                        }}
                      >
                        {t('prefixes.edit')}
                      </Button>
                    </TableCell>
                  </TableRow>
                  {editing === site.siteId ? (
                    <TableRow>
                      <TableCell colSpan={5}>
                        <WordingForm
                          site={site}
                          onCancel={() => {
                            setEditing(undefined);
                          }}
                          onSaved={() => {
                            setEditing(undefined);
                            setSaved(t('wording.saved', { site: site.siteName }));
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

interface WordingFormProps {
  site: BillWording;
  onCancel: () => void;
  onSaved: () => void;
}

type WordingField = 'sacCode' | 'statement';

function WordingForm({ site, onCancel, onSaved }: WordingFormProps) {
  const { t } = useTranslation('billing');
  const id = useId();
  const queryClient = useQueryClient();
  const sacInput = useRef<HTMLInputElement>(null);
  const statementInput = useRef<HTMLTextAreaElement>(null);
  const [sacCode, setSacCode] = useState(site.sacCode ?? '');
  const [statement, setStatement] = useState(site.statement ?? '');
  const [problems, setProblems] = useState<ReadonlySet<WordingField>>(new Set());
  const show = (found: ReadonlySet<WordingField>) => {
    setProblems(found);
    if (found.has('sacCode')) sacInput.current?.focus();
    else if (found.has('statement')) statementInput.current?.focus();
  };
  const save = useSetBillWording({
    mutation: {
      onSuccess: (updated) => {
        queryClient.setQueryData<BillWordingList>(getListBillWordingsQueryKey(), (list) =>
          list === undefined
            ? list
            : { items: list.items.map((each) => (each.siteId === updated.siteId ? updated : each)) },
        );
        onSaved();
      },
      onError: (error) => {
        if (error instanceof ApiProblem) show(fieldsOf(error));
      },
    },
  });
  const placed = save.error instanceof ApiProblem && fieldsOf(save.error).size > 0;

  useEffect(() => {
    sacInput.current?.focus();
  }, []);

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-3 py-2"
      onSubmit={(event) => {
        event.preventDefault();
        const found = check(sacCode, statement);
        show(found);
        if (found.size > 0) return;
        save.mutate({
          siteId: site.siteId,
          data: {
            ...(sacCode.trim() === '' ? {} : { sacCode: sacCode.trim() }),
            ...(statement.trim() === '' ? {} : { statement }),
          },
        });
      }}
    >
      <h3 id={`${id}-title`} className="font-medium">
        {t('wording.form.title', { site: site.siteName })}
      </h3>
      {save.error === null || placed ? null : <ProblemAlert problem={save.error} />}
      <Field
        id={`${id}-sac`}
        label={t('supplier.sacCode')}
        hint={t('wording.form.sacCodeHint')}
        error={problems.has('sacCode') ? t('wording.form.sacCodeProblem') : undefined}
      >
        {(control) => (
          <Input
            {...control}
            ref={sacInput}
            value={sacCode}
            maxLength={SAC_LENGTH}
            inputMode="numeric"
            autoComplete="off"
            className="max-w-32 font-mono"
            onChange={(event) => {
              setSacCode(event.target.value);
            }}
          />
        )}
      </Field>
      <Field
        id={`${id}-statement`}
        label={t('wording.columns.statement')}
        hint={t('wording.form.statementHint')}
        error={problems.has('statement') ? t('wording.form.statementProblem') : undefined}
      >
        {(control) => (
          <Textarea
            {...control}
            ref={statementInput}
            rows={MAX_STATEMENT_LINES}
            maxLength={MAX_STATEMENT}
            value={statement}
            onChange={(event) => {
              setStatement(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="flex gap-3">
        <Button type="submit" disabled={save.isPending}>
          {save.isPending ? t('prefixes.form.saving') : t('wording.form.submit')}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t('prefixes.form.cancel')}
        </Button>
      </div>
    </form>
  );
}

/** The fields the server would refuse, by the same rules. */
function check(sacCode: string, statement: string): ReadonlySet<WordingField> {
  const lines = statement.split('\n').filter((line) => line.trim() !== '');
  const found = new Set<WordingField>();
  if (sacCode.trim() !== '' && !SAC_CODE.test(sacCode.trim())) found.add('sacCode');
  if (lines.length > MAX_STATEMENT_LINES || lines.join('\n').length > MAX_STATEMENT) found.add('statement');
  return found;
}

function fieldsOf(problem: ApiProblem): ReadonlySet<WordingField> {
  return new Set(
    problem.errors.map((error) => error.field).filter((field) => field === 'sacCode' || field === 'statement'),
  );
}
