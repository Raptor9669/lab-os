import { newIdempotencyKey } from '@labos/api-client';
import {
  getGetLeveyJenningsQueryKey,
  getListQcRunsQueryKey,
  getListQcViolationsQueryKey,
  type QcRun,
  type QcTarget,
  useGetLeveyJennings,
  useListQcTargets,
  useRecordQcRun,
} from '@labos/api-client/quality';
import { formatDateTimeInput, formatUnit, parseDateTime } from '@labos/i18n';
import { Alert, Badge, Button, Card, CardContent, CardHeader, Field, Input, Select } from '@labos/ui';
import { type QueryClient, useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { lastDays, type Period, PeriodForm } from '../../app/period-form';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { LeveyJenningsChart } from './levey-jennings-chart';
import { QUALITY_FEATURE, QualityPermissions } from './permissions';
import { byParameterAndLevel, DECIMAL, formatRules, RUN_TONES, rulesFailed, useQcNames } from './qc-format';
import { Readings } from './qc-readings';
import { OpenViolations } from './qc-violations';
import { WaitingReadings } from './qc-waiting';

/** The longest period the chart covers (server: FindQc.MAX_DAYS). */
const MAX_CHART_DAYS = 93;
const CHART_DAYS = 30;
const ALERT_TONES = { accepted: 'success', warning: 'warning', rejected: 'danger' } as const satisfies Record<
  QcRun['status'],
  string
>;

/**
 * Internal quality control (ADR-083): the open violations, which hold their tests' results until a
 * signatory or the quality manager records the corrective action; a form to record a run; and the
 * Levey-Jennings chart of each control material.
 */
export function QcPage() {
  const { t } = useTranslation('quality');
  useDocumentTitle(t('qc.title'));
  return (
    <ScreenAccess feature={QUALITY_FEATURE} permission={QualityPermissions.view}>
      <QualityControl />
    </ScreenAccess>
  );
}

function QualityControl() {
  const { t } = useTranslation(['quality', 'common']);
  const targets = useListQcTargets();
  const canRecord = useCan(QualityPermissions.record);
  const current = [...(targets.data?.items ?? [])].sort(
    (a, b) =>
      a.analyzer.name.localeCompare(b.analyzer.name) ||
      (a.test.code ?? '').localeCompare(b.test.code ?? '') ||
      byParameterAndLevel(a, b),
  );
  return (
    <div className="flex max-w-5xl flex-col gap-6">
      <header className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('qc.title')}</h1>
        <p className="max-w-prose text-muted-foreground">{t('qc.intro')}</p>
      </header>
      <OpenViolations />
      <WaitingReadings />
      {targets.isError ? (
        <ProblemAlert problem={targets.error} onRetry={() => void targets.refetch()} />
      ) : targets.isPending ? (
        <p className="text-muted-foreground">{t('common:status.loading')}</p>
      ) : (
        <>
          {canRecord ? <RecordRun targets={current} /> : null}
          {current.length === 0 ? null : <ChartSection targets={current} />}
        </>
      )}
    </div>
  );
}

/** An analyzer and a test with targets: what one run is of. */
interface Subject {
  key: string;
  analyzerId: string;
  testId: string;
  label: string;
}

function subjectsOf(targets: QcTarget[], label: (target: QcTarget) => string): Subject[] {
  const found = new Map<string, Subject>();
  for (const target of targets) {
    const key = `${target.analyzer.id}/${target.test.id}`;
    if (!found.has(key))
      found.set(key, { key, analyzerId: target.analyzer.id, testId: target.test.id, label: label(target) });
  }
  return [...found.values()];
}

/** After a run, its readings change the chart, the open violations and the runs of its subject. */
function refreshAfterRun(queryClient: QueryClient, run: QcRun) {
  void queryClient.invalidateQueries({ queryKey: getListQcViolationsQueryKey({ status: 'open' }) });
  void queryClient.invalidateQueries({ queryKey: getGetLeveyJenningsQueryKey().slice(0, 1) });
  void queryClient.invalidateQueries({
    queryKey: getListQcRunsQueryKey({ analyzerId: run.analyzer.id, testId: run.test.id }),
  });
}

interface RunProblems {
  runAt?: string;
  values: Record<string, string>;
  none?: string;
}

/** Records a run (REQ-QUAL-003): a value for any of the subject's targets; blanks aren't sent. */
function RecordRun({ targets }: { targets: QcTarget[] }) {
  const { t } = useTranslation('quality');
  const id = useId();
  const names = useQcNames();
  const queryClient = useQueryClient();
  const subjects = subjectsOf(targets, (target) =>
    t('qc.run.subjectOption', { analyzer: target.analyzer.name, test: names.test(target.test) }),
  );
  const [key, setKey] = useState(newIdempotencyKey);
  const [chosen, setChosen] = useState(subjects[0]?.key ?? '');
  const [runAt, setRunAt] = useState(() => formatDateTimeInput(new Date()));
  const [values, setValues] = useState<Record<string, string>>({});
  const [problems, setProblems] = useState<RunProblems>({ values: {} });
  const [recorded, setRecorded] = useState<QcRun>();
  const record = useRecordQcRun({
    mutation: {
      onSuccess: (run) => {
        refreshAfterRun(queryClient, run);
        setRecorded(run);
        setValues({});
        // The next run is a later one: a violation is resolved only by a run after it (ADR-083).
        setRunAt(formatDateTimeInput(new Date()));
        setKey(newIdempotencyKey());
      },
    },
  });
  const subject = subjects.find((each) => each.key === chosen) ?? subjects[0];
  const rows = targets.filter(
    (target) => target.analyzer.id === subject?.analyzerId && target.test.id === subject.testId,
  );

  return (
    <Card>
      <CardHeader>
        <h2 className="text-lg font-semibold">{t('qc.run.title')}</h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {subject === undefined ? (
          <p className="text-muted-foreground">{t('qc.run.noTargets')}</p>
        ) : (
          <form
            noValidate
            aria-label={t('qc.run.title')}
            className="flex flex-col gap-4"
            onSubmit={(event) => {
              event.preventDefault();
              const at = parseDateTime(runAt);
              const found: RunProblems = { values: {} };
              if (at === undefined) found.runAt = t('qc.run.runAtInvalid');
              const filled = rows.filter((row) => (values[row.id] ?? '').trim() !== '');
              for (const row of filled)
                if (!DECIMAL.test((values[row.id] ?? '').trim())) found.values[row.id] = t('qc.run.valueInvalid');
              if (filled.length === 0) found.none = t('qc.run.noValues');
              setProblems(found);
              const failed =
                found.runAt !== undefined || found.none !== undefined || Object.keys(found.values).length > 0;
              if (failed || at === undefined) return;
              setRecorded(undefined);
              record.mutate({
                data: {
                  analyzerId: subject.analyzerId,
                  testId: subject.testId,
                  runAt: at,
                  readings: filled.map((row) => ({
                    materialId: row.material.id,
                    parameterCode: row.parameterCode,
                    value: Number((values[row.id] ?? '').trim()),
                  })),
                },
                headers: { 'Idempotency-Key': key },
              });
            }}
          >
            {recorded === undefined ? null : <RunOutcome run={recorded} />}
            {record.error === null ? null : <ProblemAlert problem={record.error} />}
            {problems.none === undefined ? null : <Alert tone="danger">{problems.none}</Alert>}
            <div className="flex flex-wrap gap-4">
              <Field id={`${id}-subject`} label={t('qc.run.subject')} className="w-80" required>
                {(control) => (
                  <Select
                    {...control}
                    value={subject.key}
                    onChange={(event) => {
                      setChosen(event.target.value);
                      setValues({});
                      setProblems({ values: {} });
                    }}
                  >
                    {subjects.map((each) => (
                      <option key={each.key} value={each.key}>
                        {each.label}
                      </option>
                    ))}
                  </Select>
                )}
              </Field>
              <Field
                id={`${id}-run-at`}
                label={t('qc.run.runAt')}
                hint={t('qc.run.runAtHint')}
                error={problems.runAt}
                className="w-56"
                required
              >
                {(control) => (
                  <Input
                    {...control}
                    value={runAt}
                    autoComplete="off"
                    onChange={(event) => {
                      setRunAt(event.target.value);
                    }}
                  />
                )}
              </Field>
            </div>
            <div className="grid gap-4 sm:grid-cols-2">
              {rows.map((row) => (
                <Field
                  key={row.id}
                  id={`${id}-${row.id}`}
                  label={t('qc.run.valueLabel', {
                    parameter: names.parameter(row),
                    material: names.material(row.material),
                  })}
                  hint={t('target', { mean: row.mean, sd: row.sd, unit: formatUnit(row.unit) })}
                  error={problems.values[row.id]}
                >
                  {(control) => (
                    <Input
                      {...control}
                      value={values[row.id] ?? ''}
                      inputMode="decimal"
                      autoComplete="off"
                      maxLength={20}
                      onChange={(event) => {
                        setValues((before) => ({ ...before, [row.id]: event.target.value }));
                      }}
                    />
                  )}
                </Field>
              ))}
            </div>
            <div>
              <Button type="submit" disabled={record.isPending}>
                {record.isPending ? t('qc.run.recording') : t('qc.run.record')}
              </Button>
            </div>
          </form>
        )}
      </CardContent>
    </Card>
  );
}

function RunOutcome({ run }: { run: QcRun }) {
  const { t } = useTranslation('quality');
  const rules = formatRules(rulesFailed(run.readings));
  return (
    <div className="flex flex-col gap-3">
      <Alert tone={ALERT_TONES[run.status]} urgent={run.status === 'rejected'}>
        <Badge tone={RUN_TONES[run.status]} className="mr-2">
          {t(`status.${run.status}`)}
        </Badge>
        {t(`qc.run.outcome.${run.status}`, { rules })}
      </Alert>
      <Readings readings={run.readings} />
    </div>
  );
}

/** The Levey-Jennings chart (REQ-QUAL-006) of the chosen target's parameter and material, over a chosen period. */
function ChartSection({ targets }: { targets: QcTarget[] }) {
  const { t } = useTranslation(['quality', 'common']);
  const id = useId();
  const names = useQcNames();
  const [chosen, setChosen] = useState(targets[0]?.id ?? '');
  const [period, setPeriod] = useState<Period>(() => lastDays(CHART_DAYS));
  const target = targets.find((each) => each.id === chosen) ?? targets[0];
  const chart = useGetLeveyJennings(
    {
      analyzerId: target?.analyzer.id ?? '',
      testId: target?.test.id ?? '',
      parameterCode: target?.parameterCode ?? '',
      materialId: target?.material.id ?? '',
      from: period.from,
      to: period.until,
    },
    { query: { enabled: target !== undefined } },
  );
  if (target === undefined) return null;
  return (
    <Card>
      <CardHeader className="flex flex-col gap-4">
        <h2 className="text-lg font-semibold">{t('qc.chart.title')}</h2>
        <Field id={`${id}-target`} label={t('qc.chart.subject')} className="max-w-xl">
          {(control) => (
            <Select
              {...control}
              value={target.id}
              onChange={(event) => {
                setChosen(event.target.value);
              }}
            >
              {targets.map((each) => (
                <option key={each.id} value={each.id}>
                  {t('qc.chart.subjectOption', {
                    analyzer: each.analyzer.name,
                    test: names.test(each.test),
                    parameter: names.parameter(each),
                    material: names.material(each.material),
                  })}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <PeriodForm period={period} onChange={setPeriod} maxDays={MAX_CHART_DAYS} />
      </CardHeader>
      <CardContent>
        {chart.isError ? (
          <ProblemAlert problem={chart.error} onRetry={() => void chart.refetch()} />
        ) : chart.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : (
          <LeveyJenningsChart chart={chart.data} />
        )}
      </CardContent>
    </Card>
  );
}
