import { useOutcome } from '@labos/api-client/outcomes';
import {
  Department,
  getListTestResultsQueryKey,
  type TestResultStatus,
  type TestResultSummary,
  useListTestResults,
  useValidateTestResults,
} from '@labos/api-client/results';
import {
  Alert,
  Badge,
  Button,
  Card,
  CardContent,
  CardHeader,
  ChoiceGroup,
  Field,
  Input,
  Select,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { MoreRows } from '../../app/more-rows';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { usePatientFormat } from '../patients/format';
import { RESULTS_FEATURE, ResultPermissions } from './permissions';
import { ageAtCollection, STATUS_TONES } from './result-format';

/** How often the worklist asks again, so values an analyzer sends show without a reload. */
const REFRESH_MS = 15_000;
/** The most tests validated together (server: ValidateResults.MAX_BATCH). */
const MAX_BATCH = 100;
/** A sample ID as its label's barcode holds it (server: the worklist's sampleId). */
const SAMPLE_ID = /^\d{10}$/;

/** What the worklist shows: the tests still at the bench, those waiting for validation, or those done. */
type View = 'open' | 'to-validate' | 'validated';

const DEPARTMENTS = Object.values(Department);
const VIEWS: readonly View[] = ['open', 'to-validate', 'validated'];

export function WorklistPage() {
  const { t } = useTranslation('results');
  useDocumentTitle(t('worklist.title'));
  return (
    <ScreenAccess feature={RESULTS_FEATURE} permission={ResultPermissions.view}>
      <Worklist />
    </ScreenAccess>
  );
}

/**
 * The bench's worklist (ADR-044): the tests of accepted samples at the user's sites, urgent visits first, then the oldest.
 * Tests whose values are all normal are validated together; any other is opened and validated on its own.
 */
function Worklist() {
  const { t } = useTranslation(['results', 'catalog', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const canValidate = useCan(ResultPermissions.validate);
  const [view, setView] = useState<View>('open');
  const [chosen, setChosen] = useState<ReadonlySet<string>>(new Set());
  const [done, setDone] = useOutcome();
  const [sampleId, setSampleId] = useState<string>();
  const [department, setDepartment] = useState<Department>();
  const status: TestResultStatus | undefined = view === 'open' ? undefined : view;
  const params = {
    ...(status === undefined ? {} : { status }),
    ...(sampleId === undefined ? {} : { sampleId }),
    ...(department === undefined ? {} : { department }),
  };
  const worklist = useListTestResults(params, { query: { refetchInterval: REFRESH_MS } });
  const tests = worklist.data?.items ?? [];
  const batchable = canValidate ? tests.filter(validatedTogether) : [];
  const selected = batchable.filter((test) => chosen.has(test.id));
  const validate = useValidateTestResults({
    mutation: {
      onSuccess: (validated) => {
        setChosen(new Set());
        setDone(t('worklist.validated', { count: validated.items.length }));
        void queryClient.invalidateQueries({ queryKey: getListTestResultsQueryKey() });
      },
    },
  });

  const choose = (test: TestResultSummary, ticked: boolean) => {
    setChosen((before) => {
      const after = new Set(before);
      if (ticked) after.add(test.id);
      else after.delete(test.id);
      return after;
    });
  };

  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('worklist.title')}</h1>
        <p className="max-w-3xl text-muted-foreground">{t('worklist.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <ChoiceGroup
          name={`${id}-view`}
          legend={t('worklist.show')}
          choices={VIEWS.map((each) => ({ value: each, label: t(`worklist.views.${each}`) }))}
          value={view}
          onChange={(next) => {
            setView(next);
            setChosen(new Set());
            setDone(undefined);
          }}
        />
        <Field id={`${id}-department`} label={t('worklist.department')} className="w-64">
          {(control) => (
            <Select
              {...control}
              value={department ?? ''}
              onChange={(event) => {
                setDepartment(DEPARTMENTS.find((each) => each === event.target.value));
                setChosen(new Set());
                setDone(undefined);
              }}
            >
              <option value="">{t('worklist.allDepartments')}</option>
              {DEPARTMENTS.map((each) => (
                <option key={each} value={each}>
                  {t(`catalog:tests.departments.${each}`)}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <SampleSearch
          applied={sampleId}
          onApply={(next) => {
            setSampleId(next);
            setChosen(new Set());
            setDone(undefined);
          }}
        />
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {validate.error === null ? null : <ProblemAlert problem={validate.error} />}
        {batchable.length === 0 ? null : (
          <div className="flex flex-wrap items-center gap-3">
            <Button
              variant="secondary"
              size="sm"
              onClick={() => {
                setChosen(new Set(batchable.slice(0, MAX_BATCH).map((test) => test.id)));
              }}
            >
              {t('worklist.chooseNormal', { count: Math.min(batchable.length, MAX_BATCH) })}
            </Button>
            <Button
              size="sm"
              disabled={selected.length === 0 || validate.isPending}
              onClick={() => {
                setDone(undefined);
                validate.mutate({
                  data: { items: selected.map((test) => ({ testResultId: test.id, version: test.version })) },
                });
              }}
            >
              {validate.isPending ? t('worklist.validating') : t('worklist.validateChosen', { count: selected.length })}
            </Button>
          </div>
        )}
        {worklist.isError ? (
          <ProblemAlert problem={worklist.error} onRetry={() => void worklist.refetch()} />
        ) : worklist.isPending ? (
          <p aria-busy className="text-muted-foreground">
            {t('common:status.loading')}
          </p>
        ) : tests.length === 0 ? (
          <p className="text-muted-foreground">
            {sampleId === undefined ? t(`worklist.empty.${view}`) : t('worklist.search.none', { sampleId })}
          </p>
        ) : (
          <>
            <MoreRows more={worklist.data.more} hint={t('worklist.more')} />
            <WorklistTable tests={tests} chosen={chosen} onChoose={batchable.length === 0 ? undefined : choose} />
          </>
        )}
      </CardContent>
    </Card>
  );
}

/**
 * Finds a sample's tests on the worklist by its sample ID, typed or scanned from its label, however
 * many older tests wait (REQ-RSLT-014); [applied] is the sample shown, until the user shows all again.
 */
function SampleSearch({
  applied,
  onApply,
}: {
  applied: string | undefined;
  onApply: (sampleId: string | undefined) => void;
}) {
  const { t } = useTranslation('results');
  const id = useId();
  const [typed, setTyped] = useState('');
  const [invalid, setInvalid] = useState(false);
  return (
    <form
      role="search"
      aria-label={t('worklist.search.label')}
      noValidate
      className="flex flex-wrap items-end gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        const sampleId = typed.trim();
        const valid = SAMPLE_ID.test(sampleId);
        setInvalid(!valid);
        if (valid) onApply(sampleId);
      }}
    >
      <Field
        id={`${id}-sample`}
        label={t('worklist.search.sampleId')}
        hint={t('worklist.search.hint')}
        error={invalid ? t('worklist.search.invalid') : undefined}
      >
        {(control) => (
          <Input
            {...control}
            className="w-48 font-mono"
            inputMode="numeric"
            autoComplete="off"
            maxLength={10}
            value={typed}
            onChange={(event) => {
              setTyped(event.target.value);
            }}
          />
        )}
      </Field>
      <Button type="submit" variant="secondary">
        {t('worklist.search.find')}
      </Button>
      {applied === undefined ? null : (
        <Button
          variant="ghost"
          onClick={() => {
            setTyped('');
            setInvalid(false);
            onApply(undefined);
          }}
        >
          {t('worklist.search.showAll')}
        </Button>
      )}
    </form>
  );
}

/**
 * Whether a test may be validated with others: all its values are in, normal, unflagged by the
 * analyzer, and not held by a failed QC run (ADR-083).
 */
function validatedTogether(test: TestResultSummary): boolean {
  return test.status === 'to-validate' && !test.reviewNeeded && !test.qcHeld;
}

interface WorklistTableProps {
  tests: TestResultSummary[];
  chosen: ReadonlySet<string>;
  /** Chooses a test to validate with others; absent when none can be. */
  onChoose: ((test: TestResultSummary, ticked: boolean) => void) | undefined;
}

function WorklistTable({ tests, chosen, onChoose }: WorklistTableProps) {
  const { t } = useTranslation('results');
  const format = usePatientFormat();
  return (
    <Table>
      <TableHead>
        <tr>
          {onChoose === undefined ? null : (
            <TableHeader>
              <span className="sr-only">{t('worklist.columns.choose')}</span>
            </TableHeader>
          )}
          <TableHeader>{t('worklist.columns.sampleId')}</TableHeader>
          <TableHeader>{t('worklist.columns.patient')}</TableHeader>
          <TableHeader>{t('worklist.columns.test')}</TableHeader>
          <TableHeader>{t('worklist.columns.values')}</TableHeader>
          <TableHeader>{t('worklist.columns.status')}</TableHeader>
        </tr>
      </TableHead>
      <TableBody>
        {tests.map((test) => (
          <TableRow key={test.id}>
            {onChoose === undefined ? null : (
              <TableCell className="w-10">
                {validatedTogether(test) ? (
                  <input
                    type="checkbox"
                    className="size-5 accent-primary"
                    checked={chosen.has(test.id)}
                    aria-label={t('worklist.chooseLabel', { test: test.testCode, sampleId: test.sampleId })}
                    onChange={(event) => {
                      onChoose(test, event.target.checked);
                    }}
                  />
                ) : null}
              </TableCell>
            )}
            <TableCell className="font-mono tabular-nums">{test.sampleId}</TableCell>
            <TableCell>
              {test.patientName}{' '}
              <span className="text-sm text-muted-foreground">
                {format.sexAndAge(test.patientSex, ageAtCollection(test))}
              </span>{' '}
              <span className="font-mono text-sm text-muted-foreground">{test.patientNumber}</span>
            </TableCell>
            <TableCell>
              <Link
                to="/results/$testResultId"
                params={{ testResultId: test.id }}
                className="text-primary hover:underline"
              >
                {test.testName}
              </Link>{' '}
              <span className="font-mono text-sm text-muted-foreground">{test.testCode}</span>
            </TableCell>
            <TableCell className="tabular-nums">
              {t('worklist.valuesIn', { values: test.values, parameters: test.parameters })}{' '}
              {test.urgent === true ? <Badge tone="danger">{t('worklist.urgent')}</Badge> : null}
              {test.sampleRemarks === undefined ? null : <Badge tone="warning">{t('worklist.sampleRemarks')}</Badge>}
              {test.sensitive ? <Badge tone="warning">{t('worklist.sensitive')}</Badge> : null}
              {test.qcHeld ? <Badge tone="danger">{t('worklist.qcHeld')}</Badge> : null}
              {test.qcMissing === true && !test.qcHeld ? <Badge tone="warning">{t('worklist.qcMissing')}</Badge> : null}
              {test.flagged === 0 ? null : (
                <Badge tone="danger">{t('worklist.flagged', { count: test.flagged })}</Badge>
              )}
            </TableCell>
            <TableCell>
              <Badge tone={STATUS_TONES[test.status]}>{t(`status.${test.status}`)}</Badge>
            </TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}
