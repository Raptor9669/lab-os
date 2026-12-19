import { type ApiProblem, type FieldProblem, newIdempotencyKey } from '@labos/api-client';
import { getListHistoryImportsQueryKey, useImportHistory, useListHistoryImports } from '@labos/api-client/results';
import { formatDateTime } from '@labos/i18n';
import {
  Alert,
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
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { RESULTS_FEATURE, ResultPermissions } from './permissions';

const FILE_INPUT_ID = 'earlier-results-file';

/** The largest file the server takes, in characters (contract: NewHistoryImport); bytes are at least as many. */
const MAX_FILE_BYTES = 5_000_000;

/** The most problems the server lists for one file (server: HistoryCsv). */
const MAX_PROBLEMS = 100;

/** The columns of the file, as the contract describes them. */
const COLUMNS = [
  'lab_reference',
  'source_reference',
  'collected_at',
  'test_code',
  'parameter_code',
  'value',
  'unit',
  'flag',
  'range_low',
  'range_high',
] as const;

export function HistoryImportPage() {
  const { t } = useTranslation('results');
  useDocumentTitle(t('history.title'));
  return (
    <ScreenAccess feature={RESULTS_FEATURE} permission={ResultPermissions.importHistory}>
      <HistoryImport />
    </ScreenAccess>
  );
}

/**
 * Imports the lab's earlier results from a CSV export of its old LIS (ADR-093), for delta checks
 * and the report's earlier results. Each file chosen gets its own idempotency key, so importing it
 * again after a lost reply doesn't import it twice; importing it again later adds nothing either.
 */
function HistoryImport() {
  const { t } = useTranslation(['results', 'common']);
  const queryClient = useQueryClient();
  const [file, setFile] = useState<File>();
  const [idempotencyKey, setIdempotencyKey] = useState(newIdempotencyKey);
  const tooLarge = file !== undefined && file.size > MAX_FILE_BYTES;
  const importHistory = useImportHistory({
    mutation: { onSuccess: () => void queryClient.invalidateQueries({ queryKey: getListHistoryImportsQueryKey() }) },
  });

  const choose = (chosen: File | undefined) => {
    setFile(chosen);
    setIdempotencyKey(newIdempotencyKey());
    importHistory.reset();
  };

  const submit = async () => {
    if (file === undefined || tooLarge) return;
    const csv = await file.text();
    importHistory.mutate({ data: { csv }, headers: { 'Idempotency-Key': idempotencyKey } });
  };

  return (
    <div className="flex max-w-5xl flex-col gap-4">
      <Card>
        <CardHeader>
          <h1 className="text-xl font-semibold">{t('history.title')}</h1>
          <p className="max-w-prose text-sm text-muted-foreground">{t('history.intro')}</p>
        </CardHeader>
        <CardContent className="flex flex-col gap-4">
          <form
            noValidate
            className="flex flex-wrap items-end gap-3"
            onSubmit={(event) => {
              event.preventDefault();
              void submit();
            }}
          >
            <Field
              id={FILE_INPUT_ID}
              label={t('history.file')}
              hint={t('history.hint')}
              error={tooLarge ? t('history.tooLarge') : undefined}
              className="max-w-xl flex-1"
            >
              {(control) => (
                <Input
                  {...control}
                  type="file"
                  accept=".csv,text/csv"
                  onChange={(event) => {
                    choose(event.target.files?.[0]);
                  }}
                />
              )}
            </Field>
            <Button type="submit" disabled={file === undefined || tooLarge || importHistory.isPending}>
              {importHistory.isPending ? t('history.importing') : t('history.submit')}
            </Button>
          </form>
          {importHistory.isSuccess ? (
            <Alert tone="success" className="flex flex-col gap-1">
              <p>{t('history.added', { count: importHistory.data.added })}</p>
              {importHistory.data.known === 0 ? null : <p>{t('history.known', { count: importHistory.data.known })}</p>}
            </Alert>
          ) : null}
          {importHistory.error === null ? null : <ImportProblem problem={importHistory.error} />}
        </CardContent>
      </Card>
      <Imports />
      <ColumnGuide />
    </div>
  );
}

/** The latest imports, with their counts. */
function Imports() {
  const { t } = useTranslation(['results', 'common']);
  const clock = useLabClock();
  const imports = useListHistoryImports();
  return (
    <Card>
      <CardHeader>
        <h2 className="text-lg font-semibold">{t('history.imports.title')}</h2>
      </CardHeader>
      <CardContent>
        {imports.isError ? (
          <ProblemAlert problem={imports.error} onRetry={() => void imports.refetch()} />
        ) : imports.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : imports.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('history.imports.empty')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('history.imports.columns.importedAt')}</TableHeader>
                <TableHeader>{t('history.imports.columns.importedBy')}</TableHeader>
                <TableHeader className="text-right">{t('history.imports.columns.rows')}</TableHeader>
                <TableHeader className="text-right">{t('history.imports.columns.added')}</TableHeader>
                <TableHeader className="text-right">{t('history.imports.columns.known')}</TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {imports.data.items.map((item) => (
                <TableRow key={item.id}>
                  <TableCell>{formatDateTime(item.importedAt, clock)}</TableCell>
                  <TableCell>{item.importedBy ?? '—'}</TableCell>
                  <TableCell className="text-right tabular-nums">{item.rows}</TableCell>
                  <TableCell className="text-right tabular-nums">{item.added}</TableCell>
                  <TableCell className="text-right tabular-nums">{item.known}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  );
}

/** The columns the file needs, as the contract describes them. */
function ColumnGuide() {
  const { t } = useTranslation('results');
  return (
    <Card>
      <CardHeader>
        <h2 className="text-lg font-semibold">{t('history.columns.title')}</h2>
        <p className="text-sm text-muted-foreground">{t('history.columns.intro')}</p>
      </CardHeader>
      <CardContent>
        <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-[max-content_1fr]">
          {COLUMNS.map((column) => (
            <div key={column} className="contents">
              <dt className="font-mono text-sm">{column}</dt>
              <dd className="text-sm">{t(`history.columns.${column}`)}</dd>
            </div>
          ))}
        </dl>
      </CardContent>
    </Card>
  );
}

function ImportProblem({ problem }: { problem: ApiProblem }) {
  const { t } = useTranslation('results');
  const describe = useImportProblemText();
  return (
    <div className="flex flex-col gap-2">
      <ProblemAlert problem={problem} />
      {problem.errors.length === 0 ? null : (
        <div className="flex flex-col gap-1 text-sm">
          <p className="font-medium">
            {problem.errors.length >= MAX_PROBLEMS ? t('history.fixFirstRows') : t('history.fixRows')}
          </p>
          <ul className="list-disc pl-5">
            {problem.errors.map((error) => (
              <li key={`${error.field} ${error.code}`}>{describe(error)}</li>
            ))}
          </ul>
        </div>
      )}
    </div>
  );
}

/** A problem in a row of the file: `rows[3].unit`, counting the header as row 1. */
const ROW_FIELD = /^rows\[(\d+)\]\.(\w+)$/;

/** Problem codes the server gives for a cell (server: HistoryCsv). */
const CELL_CODES = [
  'Required',
  'Format',
  'Unknown',
  'Narrative',
  'Unit',
  'NotInList',
  'Size',
  'Range',
  'Duplicate',
] as const;
type CellCode = (typeof CELL_CODES)[number];

function isCellCode(code: string): code is CellCode {
  return (CELL_CODES as readonly string[]).includes(code);
}

/** Says what is wrong with an imported file of earlier results, for each problem the server found in it. */
function useImportProblemText(): (problem: FieldProblem) => string {
  const { t } = useTranslation('results');
  return ({ field, code }) => {
    const inRow = ROW_FIELD.exec(field);
    if (inRow !== null) {
      const [, row = '', column = ''] = inRow;
      return t(`history.problems.cell.${isCellCode(code) ? code : 'Format'}`, { row, column });
    }
    if (field === 'rows') return code === 'Size' ? t('history.problems.tooMany') : t('history.problems.noRows');
    if (field === 'file') return t('history.problems.unreadable');
    return t('history.problems.columnRequired', { column: field });
  };
}
