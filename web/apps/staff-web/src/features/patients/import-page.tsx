import { type ApiProblem, type FieldProblem, newIdempotencyKey } from '@labos/api-client';
import { useImportPatients } from '@labos/api-client/identity';
import { Alert, Button, Card, CardContent, CardHeader, Field, Input } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { PatientPermissions } from './permissions';

const FILE_INPUT_ID = 'patient-list-file';

/** The largest patient list the server takes, in characters (contract: PatientImport); bytes are at least as many. */
const MAX_FILE_BYTES = 5_000_000;

/** The most problems the server lists for one file (server: PatientCsv). */
const MAX_PROBLEMS = 100;

export function ImportPatientsPage() {
  const { t } = useTranslation('identity');
  useDocumentTitle(t('import.title'));
  // Bringing a lab's patients in from its own LIS is part of the privacy kit, in every plan (ADR-036).
  return (
    <ScreenAccess permission={PatientPermissions.import}>
      <ImportPatients />
    </ScreenAccess>
  );
}

/**
 * Imports the lab's patients from a CSV export of its own LIS. Each file chosen gets its own
 * idempotency key, so importing the same file again after a lost reply doesn't import it twice;
 * importing it again later changes nothing either, since known patients are left as they are.
 */
function ImportPatients() {
  const { t } = useTranslation(['identity', 'common']);
  const [file, setFile] = useState<File>();
  const [idempotencyKey, setIdempotencyKey] = useState(newIdempotencyKey);
  const tooLarge = file !== undefined && file.size > MAX_FILE_BYTES;
  const importPatients = useImportPatients();

  const choose = (chosen: File | undefined) => {
    setFile(chosen);
    setIdempotencyKey(newIdempotencyKey());
    importPatients.reset();
  };

  const submit = async () => {
    if (file === undefined || tooLarge) return;
    const csv = await file.text();
    importPatients.mutate({ data: { csv }, headers: { 'Idempotency-Key': idempotencyKey } });
  };

  return (
    <div className="flex flex-col gap-4">
      <Card>
        <CardHeader>
          <h1 className="text-xl font-semibold">{t('import.title')}</h1>
          <p className="text-sm text-muted-foreground">{t('import.intro')}</p>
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
              label={t('import.file')}
              hint={t('import.hint')}
              error={tooLarge ? t('import.tooLarge') : undefined}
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
            <Button type="submit" disabled={file === undefined || tooLarge || importPatients.isPending}>
              {importPatients.isPending ? t('import.importing') : t('import.submit')}
            </Button>
          </form>
          {importPatients.isSuccess ? (
            <Alert tone="success" className="flex flex-col gap-1">
              <p>{t('import.added', { count: importPatients.data.added })}</p>
              {importPatients.data.known === 0 ? null : (
                <p>{t('import.known', { count: importPatients.data.known })}</p>
              )}
            </Alert>
          ) : null}
          {importPatients.error === null ? null : <ImportProblem problem={importPatients.error} />}
        </CardContent>
      </Card>
      <ColumnGuide />
      <Button asChild variant="secondary" className="w-fit">
        <Link to="/patients">{t('lookup.title')}</Link>
      </Button>
    </div>
  );
}

/** The columns the file needs, as the contract describes them. */
function ColumnGuide() {
  const { t } = useTranslation('identity');
  const columns = [
    'lab_reference',
    'full_name',
    'sex',
    'date_of_birth',
    'birth_year',
    'age_years',
    'mobile',
    'mobile_relationship',
    'address',
    'pincode',
  ] as const;
  return (
    <Card>
      <CardHeader>
        <h2 className="text-lg font-semibold">{t('import.columns.title')}</h2>
        <p className="text-sm text-muted-foreground">{t('import.columns.intro')}</p>
      </CardHeader>
      <CardContent>
        <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-[max-content_1fr]">
          {columns.map((column) => (
            <div key={column} className="contents">
              <dt className="font-mono text-sm">{column}</dt>
              <dd className="text-sm">{t(`import.columns.${column}`)}</dd>
            </div>
          ))}
        </dl>
      </CardContent>
    </Card>
  );
}

function ImportProblem({ problem }: { problem: ApiProblem }) {
  const { t } = useTranslation('identity');
  const describe = useImportProblemText();
  return (
    <div className="flex flex-col gap-2">
      <ProblemAlert problem={problem} />
      {problem.errors.length === 0 ? null : (
        <div className="flex flex-col gap-1 text-sm">
          <p className="font-medium">
            {problem.errors.length >= MAX_PROBLEMS ? t('import.fixFirstRows') : t('import.fixRows')}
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

/** A problem in a row of the file: `rows[3].sex`, counting the header as row 1. */
const ROW_FIELD = /^rows\[(\d+)\]\.(\w+)$/;

/** Problem codes the server gives for a cell (server: PatientCsv). */
const CELL_CODES = ['Required', 'Format', 'Range', 'Size', 'Duplicate', 'Aadhaar'] as const;
type CellCode = (typeof CELL_CODES)[number];

function isCellCode(code: string): code is CellCode {
  return (CELL_CODES as readonly string[]).includes(code);
}

/** Says what is wrong with an imported patient list, for each problem the server found in it. */
function useImportProblemText(): (problem: FieldProblem) => string {
  const { t } = useTranslation('identity');
  return ({ field, code }) => {
    const inRow = ROW_FIELD.exec(field);
    if (inRow !== null) {
      const [, row = '', column = ''] = inRow;
      if (column === 'birth') {
        return code === 'OneOf'
          ? t('import.problems.birthOneOf', { row })
          : t('import.problems.birthRequired', { row });
      }
      return t(`import.problems.cell.${isCellCode(code) ? code : 'Format'}`, { row, column });
    }
    if (field === 'rows') return code === 'Size' ? t('import.problems.tooMany') : t('import.problems.noRows');
    if (field === 'file') return t('import.problems.unreadable');
    return t('import.problems.columnRequired', { column: field });
  };
}
