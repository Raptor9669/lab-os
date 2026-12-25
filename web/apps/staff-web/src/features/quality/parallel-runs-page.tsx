import { type ApiProblem, type FieldProblem, newIdempotencyKey } from '@labos/api-client';
import { useOutcome } from '@labos/api-client/outcomes';
import {
  getGetParallelRunQueryKey,
  getListParallelRunsQueryKey,
  type ParallelRunDifference,
  useCompareParallelRun,
  useExplainDifference,
  useGetParallelRun,
  useListParallelRuns,
} from '@labos/api-client/quality';
import { formatDateTime } from '@labos/i18n';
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
import { Link, useNavigate, useParams } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { QUALITY_FEATURE, QualityPermissions } from './permissions';

const FILE_INPUT_ID = 'parallel-run-file';

/** The largest export the server takes, in characters (contract: NewParallelRun); bytes are at least as many. */
const MAX_FILE_BYTES = 5_000_000;

/** The most problems the server lists for one file (server: ParallelRunCsv). */
const MAX_PROBLEMS = 100;

/** The longest explanation (contract: DifferenceExplanation). */
const MAX_EXPLANATION = 500;

/**
 * The parallel run's comparisons (ADR-094): the quality manager or the lab admin uploads the old
 * LIS's export, and everyone who explains differences sees how many each comparison has left.
 */
export function ParallelRunsPage() {
  const { t } = useTranslation('quality');
  useDocumentTitle(t('parallelRun.title'));
  return (
    <ScreenAccess feature={QUALITY_FEATURE} permission={QualityPermissions.explainDifferences}>
      <div className="flex max-w-5xl flex-col gap-4">
        <Card>
          <CardHeader>
            <h1 className="text-xl font-semibold">{t('parallelRun.title')}</h1>
            <p className="max-w-prose text-sm text-muted-foreground">{t('parallelRun.intro')}</p>
          </CardHeader>
          <CardContent>{useCan(QualityPermissions.runParallelRuns) ? <Compare /> : null}</CardContent>
        </Card>
        <Comparisons />
      </div>
    </ScreenAccess>
  );
}

/** Uploads an export, with a key of its own for each file chosen, and opens the comparison made. */
function Compare() {
  const { t } = useTranslation('quality');
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [file, setFile] = useState<File>();
  const [idempotencyKey, setIdempotencyKey] = useState(newIdempotencyKey);
  const tooLarge = file !== undefined && file.size > MAX_FILE_BYTES;
  const compare = useCompareParallelRun({
    mutation: {
      onSuccess: (run) => {
        void queryClient.invalidateQueries({ queryKey: getListParallelRunsQueryKey() });
        void navigate({ to: '/parallel-runs/$runId', params: { runId: run.id } });
      },
    },
  });
  const submit = async () => {
    if (file === undefined || tooLarge) return;
    const csv = await file.text();
    compare.mutate({ data: { csv }, headers: { 'Idempotency-Key': idempotencyKey } });
  };
  return (
    <div className="flex flex-col gap-4">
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
          label={t('parallelRun.file')}
          hint={t('parallelRun.hint')}
          error={tooLarge ? t('parallelRun.tooLarge') : undefined}
          className="max-w-xl flex-1"
        >
          {(control) => (
            <Input
              {...control}
              type="file"
              accept=".csv,text/csv"
              onChange={(event) => {
                setFile(event.target.files?.[0]);
                setIdempotencyKey(newIdempotencyKey());
                compare.reset();
              }}
            />
          )}
        </Field>
        <Button type="submit" disabled={file === undefined || tooLarge || compare.isPending}>
          {compare.isPending ? t('parallelRun.comparing') : t('parallelRun.submit')}
        </Button>
      </form>
      {compare.error === null ? null : <CompareProblem problem={compare.error} />}
    </div>
  );
}

function Comparisons() {
  const { t } = useTranslation(['quality', 'common']);
  const clock = useLabClock();
  const runs = useListParallelRuns();
  return (
    <Card>
      <CardHeader>
        <h2 className="text-lg font-semibold">{t('parallelRun.runs.title')}</h2>
      </CardHeader>
      <CardContent>
        {runs.isError ? (
          <ProblemAlert problem={runs.error} onRetry={() => void runs.refetch()} />
        ) : runs.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : runs.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('parallelRun.runs.empty')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('parallelRun.runs.columns.createdAt')}</TableHeader>
                <TableHeader>{t('parallelRun.runs.columns.createdBy')}</TableHeader>
                <TableHeader className="text-right">{t('parallelRun.runs.columns.samples')}</TableHeader>
                <TableHeader className="text-right">{t('parallelRun.runs.columns.matched')}</TableHeader>
                <TableHeader className="text-right">{t('parallelRun.runs.columns.differences')}</TableHeader>
                <TableHeader>{t('parallelRun.runs.columns.status')}</TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {runs.data.items.map((run) => (
                <TableRow key={run.id}>
                  <TableCell>
                    <Link to="/parallel-runs/$runId" params={{ runId: run.id }} className="text-primary underline">
                      {formatDateTime(run.createdAt, clock)}
                    </Link>
                  </TableCell>
                  <TableCell>{run.createdBy ?? '—'}</TableCell>
                  <TableCell className="text-right tabular-nums">{run.samples}</TableCell>
                  <TableCell className="text-right tabular-nums">{run.matched}</TableCell>
                  <TableCell className="text-right tabular-nums">{run.differences}</TableCell>
                  <TableCell>
                    <Unexplained count={run.unexplained} />
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  );
}

function Unexplained({ count }: { count: number }) {
  const { t } = useTranslation('quality');
  return count === 0 ? (
    <Badge tone="success">{t('parallelRun.explained')}</Badge>
  ) : (
    <Badge tone="warning">{t('parallelRun.unexplained', { count })}</Badge>
  );
}

/** A comparison and its differences, each explained once (REQ-QUAL-011, REQ-QUAL-012). */
export function ParallelRunPage() {
  const { t } = useTranslation(['quality', 'common']);
  const { runId } = useParams({ from: '/parallel-runs/$runId' });
  const [unexplainedOnly, setUnexplainedOnly] = useState(true);
  const details = useGetParallelRun(runId, { unexplained: unexplainedOnly });
  const clock = useLabClock();
  useDocumentTitle(t('parallelRun.details.title'));
  return (
    <ScreenAccess feature={QUALITY_FEATURE} permission={QualityPermissions.explainDifferences}>
      <div className="flex flex-col gap-4">
        <p>
          <Link to="/parallel-runs" className="text-primary underline">
            {t('parallelRun.details.back')}
          </Link>
        </p>
        {details.isError ? (
          <ProblemAlert problem={details.error} onRetry={() => void details.refetch()} />
        ) : details.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : (
          <Card>
            <CardHeader className="flex flex-col gap-2">
              <h1 className="text-xl font-semibold">
                {t('parallelRun.details.heading', { at: formatDateTime(details.data.run.createdAt, clock) })}
              </h1>
              <p className="text-sm text-muted-foreground">
                {t('parallelRun.details.summary', {
                  rows: details.data.run.rows,
                  samples: details.data.run.samples,
                  matched: details.data.run.matched,
                  differences: details.data.run.differences,
                })}
              </p>
              <div>
                <Unexplained count={details.data.run.unexplained} />
              </div>
            </CardHeader>
            <CardContent className="flex flex-col gap-4">
              <label className="flex items-center gap-2 text-sm">
                <input
                  type="checkbox"
                  checked={unexplainedOnly}
                  onChange={(event) => {
                    setUnexplainedOnly(event.target.checked);
                  }}
                />
                {t('parallelRun.details.unexplainedOnly')}
              </label>
              <Differences runId={runId} differences={details.data.differences} />
              {details.data.more ? (
                <p className="text-sm text-muted-foreground">{t('parallelRun.details.more')}</p>
              ) : null}
            </CardContent>
          </Card>
        )}
      </div>
    </ScreenAccess>
  );
}

function Differences({ runId, differences }: { runId: string; differences: ParallelRunDifference[] }) {
  const { t } = useTranslation('quality');
  const queryClient = useQueryClient();
  const [done, setDone] = useOutcome();
  const explain = useExplainDifference({
    mutation: {
      onSuccess: () => {
        setDone(t('parallelRun.details.done'));
        void queryClient.invalidateQueries({ queryKey: getGetParallelRunQueryKey(runId) });
        void queryClient.invalidateQueries({ queryKey: getListParallelRunsQueryKey() });
      },
    },
  });
  return (
    <div className="flex flex-col gap-3">
      {done === undefined ? null : <Alert tone="success">{done}</Alert>}
      {explain.error === null || explain.error.errors.length > 0 ? null : <ProblemAlert problem={explain.error} />}
      {differences.length === 0 ? (
        <p className="text-muted-foreground">{t('parallelRun.details.none')}</p>
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('parallelRun.details.columns.sample')}</TableHeader>
              <TableHeader>{t('parallelRun.details.columns.test')}</TableHeader>
              <TableHeader>{t('parallelRun.details.columns.kind')}</TableHeader>
              <TableHeader>{t('parallelRun.details.columns.earlier')}</TableHeader>
              <TableHeader>{t('parallelRun.details.columns.labOs')}</TableHeader>
              <TableHeader>{t('parallelRun.details.columns.explanation')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {differences.map((difference) => (
              <DifferenceRow
                key={difference.id}
                difference={difference}
                busy={explain.isPending}
                refused={
                  explain.isError && explain.variables.differenceId === difference.id && explain.error.errors.length > 0
                }
                onExplain={(explanation) => {
                  setDone(undefined);
                  explain.mutate({ runId, differenceId: difference.id, data: { explanation } });
                }}
              />
            ))}
          </TableBody>
        </Table>
      )}
    </div>
  );
}

interface DifferenceRowProps {
  difference: ParallelRunDifference;
  busy: boolean;
  /** Whether the server refused this row's explanation. */
  refused: boolean;
  onExplain: (explanation: string) => void;
}

function DifferenceRow({ difference, busy, refused, onExplain }: DifferenceRowProps) {
  const { t } = useTranslation('quality');
  const id = useId();
  const clock = useLabClock();
  const canExplain = useCan(QualityPermissions.explainDifferences);
  const [text, setText] = useState('');
  const [problem, setProblem] = useState<'required' | 'size'>();
  const name = `${difference.sampleId} ${difference.testCode} ${difference.parameterCode ?? ''}`.trim();
  return (
    <TableRow>
      <TableCell className="font-mono">{difference.sampleId}</TableCell>
      <TableCell>
        {difference.testCode}
        {difference.parameterCode === undefined ? null : ` · ${difference.parameterCode}`}
      </TableCell>
      <TableCell>{t(`parallelRun.kind.${difference.kind}`)}</TableCell>
      <TableCell>{difference.earlier ?? '—'}</TableCell>
      <TableCell>{difference.labOs ?? '—'}</TableCell>
      <TableCell>
        {difference.explanation !== undefined ? (
          <span className="flex flex-col">
            <span>{difference.explanation}</span>
            <span className="text-xs text-muted-foreground">
              {t('parallelRun.details.explainedBy', {
                at: difference.explainedAt === undefined ? '' : formatDateTime(difference.explainedAt, clock),
                name: difference.explainedBy ?? '—',
              })}
            </span>
          </span>
        ) : canExplain ? (
          <form
            noValidate
            className="flex flex-wrap items-start gap-2"
            onSubmit={(event) => {
              event.preventDefault();
              const explanation = text.trim();
              const found = explanation === '' ? 'required' : explanation.length > MAX_EXPLANATION ? 'size' : undefined;
              setProblem(found);
              if (found === undefined) onExplain(explanation);
            }}
          >
            <Field
              id={`${id}-explanation`}
              label={<span className="sr-only">{t('parallelRun.details.explanationFor', { name })}</span>}
              error={
                problem === 'required'
                  ? t('parallelRun.details.problems.required')
                  : problem === 'size' || refused
                    ? t('parallelRun.details.problems.size')
                    : undefined
              }
              className="w-64"
            >
              {(control) => (
                <Input
                  {...control}
                  value={text}
                  placeholder={t('parallelRun.details.placeholder')}
                  onChange={(event) => {
                    setText(event.target.value);
                  }}
                />
              )}
            </Field>
            <Button type="submit" size="sm" disabled={busy} aria-label={t('parallelRun.details.explainFor', { name })}>
              {t('parallelRun.details.explain')}
            </Button>
          </form>
        ) : null}
      </TableCell>
    </TableRow>
  );
}

function CompareProblem({ problem }: { problem: ApiProblem }) {
  const { t } = useTranslation('quality');
  const describe = useCompareProblemText();
  return (
    <div className="flex flex-col gap-2">
      <ProblemAlert problem={problem} />
      {problem.errors.length === 0 ? null : (
        <div className="flex flex-col gap-1 text-sm">
          <p className="font-medium">
            {problem.errors.length >= MAX_PROBLEMS ? t('parallelRun.fixFirstRows') : t('parallelRun.fixRows')}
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

/** A problem in a row of the file: `rows[3].flag`, counting the header as row 1. */
const ROW_FIELD = /^rows\[(\d+)\]\.(\w+)$/;

/** Problem codes the server gives for a cell (server: ParallelRunCsv). */
const CELL_CODES = ['Required', 'Format', 'Size', 'Range', 'Duplicate'] as const;
type CellCode = (typeof CELL_CODES)[number];

function isCellCode(code: string): code is CellCode {
  return (CELL_CODES as readonly string[]).includes(code);
}

/** Says what is wrong with an export, for each problem the server found in it. */
function useCompareProblemText(): (problem: FieldProblem) => string {
  const { t } = useTranslation('quality');
  return ({ field, code }) => {
    const inRow = ROW_FIELD.exec(field);
    if (inRow !== null) {
      const [, row = '', column = ''] = inRow;
      return t(`parallelRun.problems.cell.${isCellCode(code) ? code : 'Format'}`, { row, column });
    }
    if (field === 'rows') return code === 'Size' ? t('parallelRun.problems.tooMany') : t('parallelRun.problems.noRows');
    if (field === 'file') return t('parallelRun.problems.unreadable');
    return t('parallelRun.problems.columnRequired', { column: field });
  };
}
