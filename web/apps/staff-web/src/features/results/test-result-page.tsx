import { useOutcome } from '@labos/api-client/outcomes';
import {
  getGetTestResultQueryKey,
  type ParameterResult,
  type Revision,
  type TestResultDetails,
  useGetTestResult,
  useValidateTestResult,
} from '@labos/api-client/results';
import { formatDateTime, formatUnit } from '@labos/i18n';
import {
  Alert,
  Badge,
  Button,
  Card,
  CardContent,
  CardHeader,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link, useParams } from '@tanstack/react-router';
import { type ReactNode, useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan, useIncludes } from '../../app/session';
import { OpenInEmergency } from '../emergency-access/open-in-emergency';
import { usePatientFormat } from '../patients/format';
import { QUALITY_FEATURE, QualityPermissions } from '../quality/permissions';
import { VisitPermissions } from '../visits/permissions';
import { RESULTS_FEATURE, ResultPermissions } from './permissions';
import { ReflexNotice } from './reflex-notice';
import { ageAtCollection, FLAG_TONES, formatRange, STATUS_TONES } from './result-format';
import { ValueForm } from './value-form';
import { WithdrawalForm } from './withdrawal-form';

/** How often the screen asks again while the test is open at the bench, so an analyzer's values show. */
const REFRESH_MS = 15_000;

export function TestResultPage() {
  const { t } = useTranslation('results');
  useDocumentTitle(t('test.title'));
  return (
    <ScreenAccess feature={RESULTS_FEATURE} permission={ResultPermissions.view}>
      <TestResultScreen />
    </ScreenAccess>
  );
}

function TestResultScreen() {
  const { t } = useTranslation(['results', 'common']);
  const { testResultId } = useParams({ from: '/results/$testResultId' });
  const test = useGetTestResult(testResultId, {
    query: { refetchInterval: (query) => (query.state.data?.status === 'validated' ? false : REFRESH_MS) },
  });
  if (test.isError)
    return (
      // The screen's own permission was checked, so a refusal means a sensitive test's values (ADR-079).
      test.error.status === 403 ? (
        <div className="flex flex-col gap-3">
          <Alert tone="warning">{t('test.restricted')}</Alert>
          <OpenInEmergency recordKind="test-result" recordId={testResultId} onOpened={() => void test.refetch()} />
        </div>
      ) : (
        <ProblemAlert problem={test.error} onRetry={() => void test.refetch()} />
      )
    );
  if (test.isPending)
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  return <TestResultCard test={test.data} />;
}

/**
 * One test of a sample (ADR-044): each parameter's value, as reported and flagged against the range
 * used, every value it had before, and its technical validation.
 */
function TestResultCard({ test }: { test: TestResultDetails }) {
  const { t } = useTranslation(['results', 'common']);
  const titleId = useId();
  const clock = useLabClock();
  const format = usePatientFormat();
  const queryClient = useQueryClient();
  const canRecord = useCan(ResultPermissions.record);
  const canValidate = useCan(ResultPermissions.validate);
  const qcIncluded = useIncludes(QUALITY_FEATURE);
  const canViewQc = useCan(QualityPermissions.view) && qcIncluded;
  const canViewVisit = useCan(VisitPermissions.view);
  const [entering, setEntering] = useState<string>();
  const [withdrawing, setWithdrawing] = useState(false);
  const [done, setDone] = useOutcome();
  const show = (changed: TestResultDetails) => {
    queryClient.setQueryData(getGetTestResultQueryKey(test.id), changed);
  };
  const validate = useValidateTestResult({
    mutation: {
      onSuccess: (validated) => {
        show(validated);
        setDone(t('test.validated'));
      },
    },
  });
  const open = test.status === 'in-process' || test.status === 'to-validate';
  const parameter = test.results.find((each) => each.code === entering);
  const withdrawable = canRecord && open && test.results.some((each) => each.value !== undefined);

  return (
    <Card aria-labelledby={titleId} className="max-w-5xl">
      <CardHeader className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center gap-3">
          <h1 id={titleId} className="text-xl font-semibold">
            {test.testName} <span className="font-mono text-base text-muted-foreground">{test.testCode}</span>
          </h1>
          <Badge tone={STATUS_TONES[test.status]}>{t(`status.${test.status}`)}</Badge>
          {test.urgent === true ? <Badge tone="danger">{t('worklist.urgent')}</Badge> : null}
        </div>
        <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-3">
          <Detail term={t('test.details.sampleId')}>
            <span className="font-mono tabular-nums">{test.sampleId}</span>
          </Detail>
          <Detail term={t('test.details.patient')}>
            {test.patientName}{' '}
            <span className="text-sm text-muted-foreground">
              {format.sexAndAge(test.patientSex, ageAtCollection(test))}
            </span>{' '}
            <span className="font-mono text-sm text-muted-foreground">{test.patientNumber}</span>
          </Detail>
          {test.patientPregnancy === undefined ? null : (
            <Detail term={t('test.details.pregnancy')}>{t(`test.pregnancy.${test.patientPregnancy}`)}</Detail>
          )}
          <Detail term={t('test.details.visit')}>
            {canViewVisit ? (
              <Link to="/visits/$visitId" params={{ visitId: test.visitId }} className="text-primary hover:underline">
                {test.visitNumber}
              </Link>
            ) : (
              test.visitNumber
            )}
          </Detail>
          <Detail term={t('test.details.collected')}>{formatDateTime(test.collectedAt, clock)}</Detail>
          <Detail term={t('test.details.accepted')}>{formatDateTime(test.acceptedAt, clock)}</Detail>
          {test.method === undefined ? null : <Detail term={t('test.details.method')}>{test.method}</Detail>}
          {test.validatedAt === undefined ? null : (
            <Detail term={t('test.details.validatedAt')}>{formatDateTime(test.validatedAt, clock)}</Detail>
          )}
        </dl>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {test.reopened === undefined ? null : (
          <Alert tone="warning">
            {t('test.reopened', { reason: test.reopened.reason, at: formatDateTime(test.reopened.reopenedAt, clock) })}
          </Alert>
        )}
        {test.patientCorrected === true ? <Alert tone="warning">{t('test.patientCorrected')}</Alert> : null}
        {test.rangesCorrected === true ? <Alert tone="warning">{t('test.rangesCorrected')}</Alert> : null}
        {open && test.patientPregnancy === 'unknown' ? <Alert tone="warning">{t('test.weeksUnknown')}</Alert> : null}
        {open && test.patientAgeFromDays !== undefined ? <Alert tone="warning">{t('test.ageUncertain')}</Alert> : null}
        {test.sampleRemarks === undefined ? null : (
          <Alert tone="warning">
            {t('test.sampleRemarks', {
              remarks: test.sampleRemarks.map((remark) => t(`sampleRemarks.${remark}`)).join(', '),
            })}
          </Alert>
        )}
        {open && test.flagged > 0 ? <Alert tone="warning">{t('test.reviewNeeded')}</Alert> : null}
        {open && test.qcHeld ? (
          <Alert tone="danger" urgent={false}>
            {t(test.qcMissing === true ? 'test.qcMissingHeld' : 'test.qcHeld')}{' '}
            {canViewQc ? (
              <Link to="/qc" className="font-medium underline">
                {t('test.openQc')}
              </Link>
            ) : null}
          </Alert>
        ) : null}
        {open && test.qcMissing === true && !test.qcHeld ? <Alert tone="warning">{t('test.qcMissing')}</Alert> : null}
        {validate.error === null ? null : <ProblemAlert problem={validate.error} />}
        {test.status === 'validated' ? <ReflexNotice visitId={test.visitId} /> : null}
        <ParameterTable
          results={test.results}
          entering={entering}
          onEnter={
            canRecord && open && !withdrawing
              ? (code) => {
                  setDone(undefined);
                  setEntering(code);
                }
              : undefined
          }
        />
        {parameter === undefined || !open ? null : (
          <ValueForm
            key={parameter.code}
            test={test}
            parameter={parameter}
            onCancel={() => {
              setEntering(undefined);
            }}
            onEntered={(changed) => {
              show(changed);
              setEntering(undefined);
              setDone(t('test.entered', { parameter: parameter.name }));
            }}
          />
        )}
        {test.results
          .filter(
            (each) => each.revisions.length > 1 || each.revisions.some((revision) => revision.withdrawn !== undefined),
          )
          .map((each) => (
            <History key={each.code} parameter={each} />
          ))}
        {canValidate && test.status === 'to-validate' ? (
          <Button
            className="w-fit"
            disabled={validate.isPending || entering !== undefined || withdrawing || test.qcHeld}
            onClick={() => {
              setDone(undefined);
              validate.mutate({ testResultId: test.id, headers: { 'If-Match': `"${String(test.version)}"` } });
            }}
          >
            {validate.isPending ? t('test.validating') : t('test.validate')}
          </Button>
        ) : null}
        {!withdrawable ? null : withdrawing ? (
          <WithdrawalForm
            test={test}
            onCancel={() => {
              setWithdrawing(false);
            }}
            onWithdrawn={(changed) => {
              show(changed);
              setWithdrawing(false);
              setDone(t('withdrawal.done'));
            }}
          />
        ) : (
          <Button
            variant="secondary"
            className="w-fit"
            disabled={validate.isPending || entering !== undefined}
            onClick={() => {
              setDone(undefined);
              setWithdrawing(true);
            }}
          >
            {t('withdrawal.open')}
          </Button>
        )}
      </CardContent>
    </Card>
  );
}

interface ParameterTableProps {
  results: ParameterResult[];
  entering: string | undefined;
  /** Opens the form for a parameter's value; absent for staff who don't record values, and once validated. */
  onEnter: ((code: string) => void) | undefined;
}

function ParameterTable({ results, entering, onEnter }: ParameterTableProps) {
  const { t } = useTranslation('results');
  const clock = useLabClock();
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('test.columns.parameter')}</TableHeader>
          <TableHeader>{t('test.columns.value')}</TableHeader>
          <TableHeader>{t('test.columns.unit')}</TableHeader>
          <TableHeader>{t('test.columns.range')}</TableHeader>
          <TableHeader>{t('test.columns.flag')}</TableHeader>
          <TableHeader>{t('test.columns.source')}</TableHeader>
          {onEnter === undefined ? null : (
            <TableHeader>
              <span className="sr-only">{t('test.columns.actions')}</span>
            </TableHeader>
          )}
        </tr>
      </TableHead>
      <TableBody>
        {results.map((parameter) => {
          const value = parameter.value;
          return (
            <TableRow key={parameter.code}>
              <TableCell>
                {parameter.name} <span className="font-mono text-sm text-muted-foreground">{parameter.code}</span>
              </TableCell>
              <TableCell className="font-medium whitespace-pre-line tabular-nums">
                {value === undefined ? (
                  <span className="text-muted-foreground">{t('test.noValue')}</span>
                ) : (
                  value.reportedValue
                )}
                {parameter.printed === undefined ? null : (
                  <span className="block text-sm font-normal text-muted-foreground">
                    {t('printed', { value: parameter.printed.value, unit: parameter.printed.unit })}
                  </span>
                )}
              </TableCell>
              <TableCell>{parameter.unit === undefined ? '—' : formatUnit(parameter.unit)}</TableCell>
              <TableCell className="tabular-nums">
                {formatRange(value === undefined ? parameter.range : value.range) ?? '—'}
              </TableCell>
              <TableCell>
                {value?.flag === undefined ? null : (
                  <Badge tone={FLAG_TONES[value.flag]}>{t(`flags.${value.flag}`)}</Badge>
                )}{' '}
                {value?.analyzerFlags === undefined || !analyzerFlagged(value) ? null : (
                  <Badge tone="warning">{t('test.analyzerFlags', { flags: value.analyzerFlags })}</Badge>
                )}
                {value?.delta?.failed === true ? (
                  <>
                    {' '}
                    <Badge tone="warning">{t('test.delta')}</Badge>
                    <span className="block text-sm text-muted-foreground">
                      {t(value.delta.previousMigrated ? 'test.deltaLastMigrated' : 'test.deltaLast', {
                        value: value.delta.previousValue,
                        unit: formatUnit(parameter.unit ?? ''),
                        at: formatDateTime(value.delta.previousCollectedAt, clock),
                      })}
                    </span>
                  </>
                ) : null}
                {parameter.afterHandEntry === true ? (
                  <>
                    {' '}
                    <Badge tone="warning">{t('test.afterHandEntry')}</Badge>
                    <span className="block text-sm text-muted-foreground">{t('test.afterHandEntryHint')}</span>
                  </>
                ) : null}
                {parameter.analyzerRepeated === true ? (
                  <>
                    {' '}
                    <Badge tone="warning">{t('test.analyzerRepeated')}</Badge>
                    <span className="block text-sm text-muted-foreground">{t('test.analyzerRepeatedHint')}</span>
                  </>
                ) : null}
                {value?.analyzerUnsettled === true ? (
                  <>
                    {' '}
                    <Badge tone="warning">{t('test.analyzerUnsettled')}</Badge>
                    <span className="block text-sm text-muted-foreground">
                      {t('test.analyzerUnsettledHint', { status: value.analyzerStatus ?? '' })}
                    </span>
                  </>
                ) : null}
                {value?.analyzerUnitMissing === true ? (
                  <>
                    {' '}
                    <Badge tone="warning">{t('test.analyzerUnitMissing')}</Badge>
                    <span className="block text-sm text-muted-foreground">
                      {t('test.analyzerUnitMissingHint', { unit: formatUnit(parameter.unit ?? '') })}
                    </span>
                  </>
                ) : null}
                {(parameter.lateValues ?? []).map((late) => (
                  <span key={late.receivedAt + late.value} className="block text-sm text-warning-foreground">
                    {t('test.lateValue', {
                      value: late.value,
                      unit: late.analyzerUnits,
                      at: formatDateTime(late.receivedAt, clock),
                    })}
                  </span>
                ))}
              </TableCell>
              <TableCell>
                {value === undefined ? null : <Source revision={value} />}
                {parameter.formula === undefined ? null : (
                  <span className="block font-mono text-xs text-muted-foreground">
                    {t('test.formula', { formula: parameter.formula })}
                  </span>
                )}
              </TableCell>
              {onEnter === undefined ? null : (
                <TableCell className="text-right">
                  {/* A calculated parameter takes no value by hand (ADR-071). */}
                  {parameter.formula === undefined ? (
                    <Button
                      variant="ghost"
                      size="sm"
                      disabled={entering !== undefined}
                      aria-label={t(value === undefined ? 'test.enterLabel' : 'test.changeLabel', {
                        parameter: parameter.name,
                      })}
                      onClick={() => {
                        onEnter(parameter.code);
                      }}
                    >
                      {value === undefined ? t('test.enter') : t('test.change')}
                    </Button>
                  ) : null}
                </TableCell>
              )}
            </TableRow>
          );
        })}
      </TableBody>
    </Table>
  );
}

/** Whether the analyzer flagged the value: anything but blank or N, its mark for normal (server: AnalyzerSource). */
function analyzerFlagged(revision: Revision): boolean {
  const flags = revision.analyzerFlags?.trim() ?? '';
  return flags !== '' && flags !== 'N';
}

function Source({ revision }: { revision: Revision }) {
  const { t } = useTranslation('results');
  if (revision.source !== 'analyzer') return <>{t(`test.source.${revision.source}`)}</>;
  return (
    <>
      {t('test.source.analyzer')}
      {revision.analyzerUnits === undefined || revision.flag !== 'unit-mismatch' ? null : (
        <span className="block text-sm text-muted-foreground">
          {t('test.analyzerUnits', { units: revision.analyzerUnits })}
        </span>
      )}
    </>
  );
}

/** Every value [parameter] had, oldest first, each replacement with its reason, each rerun and dilution marked (ADR-069). */
function History({ parameter }: { parameter: ParameterResult }) {
  const { t } = useTranslation('results');
  const clock = useLabClock();
  return (
    <details className="rounded-md border border-border px-4 py-3">
      <summary className="cursor-pointer font-medium">
        {t('test.history', { parameter: parameter.name, count: parameter.revisions.length })}
      </summary>
      <ol className="mt-3 flex flex-col gap-2">
        {parameter.revisions.map((revision) => (
          <li key={revision.number} className="flex flex-col gap-0.5">
            <span>
              <span className="font-medium whitespace-pre-line tabular-nums">{revision.reportedValue}</span>{' '}
              {revision.flag === undefined ? null : (
                <Badge tone={FLAG_TONES[revision.flag]}>{t(`flags.${revision.flag}`)}</Badge>
              )}{' '}
              <span className="text-sm text-muted-foreground">
                {t('test.recorded', {
                  source: t(`test.source.${revision.source}`),
                  at: formatDateTime(revision.recordedAt, clock),
                })}
              </span>
            </span>
            {revision.delta?.failed === true ? (
              <span className="text-sm">
                {t(revision.delta.previousMigrated ? 'test.deltaFailedMigrated' : 'test.deltaFailed', {
                  value: revision.delta.previousValue,
                  unit: formatUnit(parameter.unit ?? ''),
                  at: formatDateTime(revision.delta.previousCollectedAt, clock),
                })}
              </span>
            ) : null}
            {revision.formula === undefined ? null : (
              <span className="font-mono text-xs">{t('test.formula', { formula: revision.formula })}</span>
            )}
            {revision.kind === 'rerun' ? <span className="text-sm">{t('test.rerun')}</span> : null}
            {revision.kind === 'dilution' && revision.dilutionFactor !== undefined ? (
              <span className="text-sm">
                {t('test.dilution', {
                  factor: revision.dilutionFactor,
                  reading: revision.value,
                  unit: formatUnit(parameter.unit ?? ''),
                })}
              </span>
            ) : null}
            {revision.reason === undefined ? null : (
              <span className="text-sm">{t('test.reason', { reason: revision.reason })}</span>
            )}
            {revision.withdrawn === undefined ? null : (
              <span className="text-sm text-danger">
                {t('test.withdrawn', {
                  reason: revision.withdrawn.reason,
                  at: formatDateTime(revision.withdrawn.at, clock),
                })}
              </span>
            )}
          </li>
        ))}
      </ol>
    </details>
  );
}

function Detail({ term, children }: { term: string; children: ReactNode }) {
  return (
    <div className="flex flex-col gap-1">
      <dt className="text-sm text-muted-foreground">{term}</dt>
      <dd>{children}</dd>
    </div>
  );
}
