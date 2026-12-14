import { type ApiProblem, newIdempotencyKey } from '@labos/api-client';
import { getListTestMappingsQueryKey, useImportTestList } from '@labos/api-client/catalog';
import { Alert, Button, Card, CardContent, CardHeader, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useRowProblemText } from './row-problems';

const FILE_INPUT_ID = 'test-list-file';

/** The largest test list the server takes, in characters (contract: TestListImport); bytes are at least as many. */
const MAX_FILE_BYTES = 1_000_000;

/**
 * Imports the lab's test list from a CSV file. Each file chosen gets its own idempotency key, so
 * importing the same file again after a lost reply doesn't import it twice.
 */
export function ImportPanel() {
  const { t } = useTranslation('catalog');
  const queryClient = useQueryClient();
  const [file, setFile] = useState<File>();
  const [idempotencyKey, setIdempotencyKey] = useState(newIdempotencyKey);
  const tooLarge = file !== undefined && file.size > MAX_FILE_BYTES;
  const importList = useImportTestList({
    mutation: {
      // A list still on its first load would only finish that load, which may predate the import:
      // cancelling it first makes the list load again.
      onSuccess: async () => {
        const queryKey = getListTestMappingsQueryKey();
        await queryClient.cancelQueries({ queryKey });
        await queryClient.invalidateQueries({ queryKey });
      },
    },
  });

  const choose = (chosen: File | undefined) => {
    setFile(chosen);
    setIdempotencyKey(newIdempotencyKey());
    importList.reset();
  };

  const submit = async () => {
    if (file === undefined || tooLarge) return;
    const csv = await file.text();
    importList.mutate({ data: { csv }, headers: { 'Idempotency-Key': idempotencyKey } });
  };

  return (
    <Card>
      <CardHeader>
        <h2 className="text-lg font-semibold">{t('import.title')}</h2>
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
          <Button type="submit" disabled={file === undefined || tooLarge || importList.isPending}>
            {importList.isPending ? t('import.importing') : t('import.submit')}
          </Button>
        </form>
        {importList.isSuccess ? <Alert tone="success">{t('import.done', { ...importList.data })}</Alert> : null}
        {importList.error === null ? null : <ImportProblem problem={importList.error} />}
      </CardContent>
    </Card>
  );
}

function ImportProblem({ problem }: { problem: ApiProblem }) {
  const { t } = useTranslation('catalog');
  const describe = useRowProblemText();
  return (
    <div className="flex flex-col gap-2">
      <ProblemAlert problem={problem} />
      {problem.errors.length === 0 ? null : (
        <div className="flex flex-col gap-1 text-sm">
          <p className="font-medium">{t('import.fixRows')}</p>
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
