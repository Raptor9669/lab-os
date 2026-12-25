import { useOutcome } from '@labos/api-client/outcomes';
import {
  getGetQcResultsAtRiskQueryKey,
  getListQcViolationsQueryKey,
  type QcResultsAtRisk,
  type QcViolation,
  useGetQcResultsAtRisk,
  useListQcViolations,
  useRecordQcCorrectiveAction,
  useResolveQcViolation,
} from '@labos/api-client/quality';
import { formatDateTime } from '@labos/i18n';
import {
  Alert,
  Button,
  Card,
  CardContent,
  CardHeader,
  Field,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
  Textarea,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { MoreRows } from '../../app/more-rows';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { QualityPermissions } from './permissions';
import { formatRules, useQcNames } from './qc-format';
import { Readings } from './qc-readings';

const RESOLUTION_INVALID = 'QUALITY_RESOLUTION_INVALID';
/** The longest corrective action or review (server: QcViolation.MAX_TEXT). */
const MAX_TEXT = 2000;

/** The open violations (REQ-QUAL-005), each with what was done about it and the results it puts in doubt. */
export function OpenViolations() {
  const { t } = useTranslation(['quality', 'common']);
  const list = useListQcViolations({ status: 'open' });
  const [done, setDone] = useOutcome();
  return (
    <Card>
      <CardHeader>
        <h2 className="text-lg font-semibold">{t('qc.violations.title')}</h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        <MoreRows more={list.data?.more} />
        {list.isError ? (
          <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : list.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('qc.violations.none')}</p>
        ) : (
          list.data.items.map((violation) => (
            <OpenViolation key={violation.id} violation={violation} onResolved={setDone} />
          ))
        )}
      </CardContent>
    </Card>
  );
}

function OpenViolation({ violation, onResolved }: { violation: QcViolation; onResolved: (done: string) => void }) {
  const { t } = useTranslation(['quality', 'common']);
  const id = useId();
  const clock = useLabClock();
  const names = useQcNames();
  const canResolve = useCan(QualityPermissions.resolve);
  const atRisk = useGetQcResultsAtRisk(violation.id);
  const subject = { test: names.test(violation.test), analyzer: violation.analyzer.name };
  return (
    <section aria-labelledby={`${id}-heading`} className="flex flex-col gap-3 rounded-lg border border-danger/40 p-4">
      <h3 id={`${id}-heading`} className="font-semibold">
        {t('qc.violations.heading', subject)}
      </h3>
      <p>
        {t('qc.violations.raised', {
          at: formatDateTime(violation.raisedAt, clock),
          rules: formatRules(violation.rules),
        })}
      </p>
      <p className="text-muted-foreground">{t('qc.violations.holds')}</p>
      <Readings readings={violation.run.readings} />
      {atRisk.isError ? (
        <ProblemAlert problem={atRisk.error} onRetry={() => void atRisk.refetch()} />
      ) : atRisk.isPending ? (
        <p className="text-muted-foreground">{t('common:status.loading')}</p>
      ) : (
        <ResultsAtRisk atRisk={atRisk.data} />
      )}
      {violation.actionRecordedAt === undefined ? null : (
        <p className="whitespace-pre-line">
          {t(violation.countsAfresh === true ? 'qc.violations.doneAfresh' : 'qc.violations.done', {
            at: formatDateTime(violation.actionRecordedAt, clock),
            action: violation.correctiveAction,
          })}
        </p>
      )}
      {!canResolve ? null : violation.actionRecordedAt === undefined ? (
        <ActionForm violation={violation} />
      ) : (
        <ResolveForm
          violation={violation}
          mustReview={
            atRisk.data !== undefined &&
            (atRisk.data.more || atRisk.data.items.some((each) => each.validatedAt !== undefined))
          }
          onResolved={() => {
            onResolved(t('qc.violations.resolved', subject));
          }}
        />
      )}
    </section>
  );
}

/** What the analyzer measured since the last good run (REQ-QUAL-016): the validated ones may be on a report. */
function ResultsAtRisk({ atRisk }: { atRisk: QcResultsAtRisk }) {
  const { t } = useTranslation('quality');
  const id = useId();
  const clock = useLabClock();
  const since =
    atRisk.lastGoodRunAt === undefined
      ? t('qc.atRisk.noGoodRun', { from: formatDateTime(atRisk.from, clock) })
      : t('qc.atRisk.since', { at: formatDateTime(atRisk.lastGoodRunAt, clock) });
  return (
    <div className="flex flex-col gap-2">
      <h4 id={`${id}-at-risk`} className="font-semibold">
        {t('qc.atRisk.title')}
      </h4>
      <p>{since}</p>
      {atRisk.items.length === 0 ? (
        <p className="text-muted-foreground">{t('qc.atRisk.none')}</p>
      ) : (
        <>
          <p className="text-muted-foreground">{t('qc.atRisk.todo')}</p>
          {atRisk.more ? <Alert tone="warning">{t('qc.atRisk.more', { count: atRisk.items.length })}</Alert> : null}
          <Table aria-labelledby={`${id}-at-risk`}>
            <TableHead>
              <TableRow>
                <TableHeader>{t('qc.atRisk.columns.sample')}</TableHeader>
                <TableHeader>{t('qc.atRisk.columns.measuredAt')}</TableHeader>
                <TableHeader>{t('qc.atRisk.columns.status')}</TableHeader>
              </TableRow>
            </TableHead>
            <TableBody>
              {atRisk.items.map((each) => (
                <TableRow key={each.testResultId}>
                  <TableCell>
                    <Link
                      to="/results/$testResultId"
                      params={{ testResultId: each.testResultId }}
                      className="text-primary underline"
                    >
                      {each.sampleId}
                    </Link>
                  </TableCell>
                  <TableCell>{formatDateTime(each.measuredAt, clock)}</TableCell>
                  <TableCell>
                    {each.validatedAt === undefined
                      ? t('qc.atRisk.held')
                      : t('qc.atRisk.validated', { at: formatDateTime(each.validatedAt, clock) })}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </>
      )}
    </div>
  );
}

/** Records what was done about the fault, once (REQ-QUAL-015). */
function ActionForm({ violation }: { violation: QcViolation }) {
  const { t } = useTranslation('quality');
  const id = useId();
  const queryClient = useQueryClient();
  const [action, setAction] = useState('');
  const [countsAfresh, setCountsAfresh] = useState(false);
  const [problem, setProblem] = useState<string>();
  const record = useRecordQcCorrectiveAction({
    mutation: {
      onSuccess: () => queryClient.invalidateQueries({ queryKey: getListQcViolationsQueryKey({ status: 'open' }) }),
      onError: (error) => {
        if (error.code === RESOLUTION_INVALID) setProblem(t('qc.violations.actionRequired'));
      },
    },
  });
  return (
    <form
      noValidate
      aria-label={t('qc.violations.action')}
      className="flex flex-col gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        const kept = action.trim();
        setProblem(kept === '' ? t('qc.violations.actionRequired') : undefined);
        if (kept === '') return;
        record.mutate({
          violationId: violation.id,
          data: { correctiveAction: kept, countsAfresh },
          headers: { 'If-Match': `"${String(violation.version)}"` },
        });
      }}
    >
      {record.error === null || record.error.code === RESOLUTION_INVALID ? null : (
        <ProblemAlert problem={record.error} />
      )}
      <Field
        id={`${id}-action`}
        label={t('qc.violations.action')}
        hint={t('qc.violations.actionHint')}
        error={problem}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            value={action}
            rows={3}
            maxLength={MAX_TEXT}
            onChange={(event) => {
              setAction(event.target.value);
            }}
          />
        )}
      </Field>
      <label className="flex items-start gap-2">
        <input
          type="checkbox"
          className="mt-1"
          checked={countsAfresh}
          onChange={(event) => {
            setCountsAfresh(event.target.checked);
          }}
        />
        {t('qc.violations.countsAfresh')}
      </label>
      <div>
        <Button type="submit" disabled={record.isPending}>
          {record.isPending ? t('qc.violations.recording') : t('qc.violations.record')}
        </Button>
      </div>
    </form>
  );
}

/** Resolves the violation once a later run passed, with what the review of the results at risk found (REQ-QUAL-016). */
function ResolveForm({
  violation,
  mustReview,
  onResolved,
}: {
  violation: QcViolation;
  mustReview: boolean;
  onResolved: () => void;
}) {
  const { t } = useTranslation('quality');
  const id = useId();
  const queryClient = useQueryClient();
  const [review, setReview] = useState('');
  const [problem, setProblem] = useState<string>();
  const resolve = useResolveQcViolation({
    mutation: {
      onSuccess: () => {
        void queryClient.invalidateQueries({ queryKey: getListQcViolationsQueryKey({ status: 'open' }) });
        onResolved();
      },
      onError: (error) => {
        if (error.code !== RESOLUTION_INVALID) return;
        // A result was validated since the list was read.
        setProblem(t('qc.violations.reviewRequired'));
        void queryClient.invalidateQueries({ queryKey: getGetQcResultsAtRiskQueryKey(violation.id) });
      },
    },
  });
  return (
    <form
      noValidate
      aria-label={t('qc.violations.resolveTitle')}
      className="flex flex-col gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        const kept = review.trim();
        const missing = mustReview && kept === '';
        setProblem(missing ? t('qc.violations.reviewRequired') : undefined);
        if (missing) return;
        resolve.mutate({
          violationId: violation.id,
          data: kept === '' ? {} : { resultsReview: kept },
          headers: { 'If-Match': `"${String(violation.version)}"` },
        });
      }}
    >
      {resolve.error === null || resolve.error.code === RESOLUTION_INVALID ? null : (
        <ProblemAlert problem={resolve.error} />
      )}
      <Field
        id={`${id}-review`}
        label={t('qc.violations.review')}
        hint={t('qc.violations.reviewHint')}
        error={problem}
        required={mustReview}
      >
        {(control) => (
          <Textarea
            {...control}
            value={review}
            rows={3}
            maxLength={MAX_TEXT}
            onChange={(event) => {
              setReview(event.target.value);
            }}
          />
        )}
      </Field>
      <div>
        <Button type="submit" disabled={resolve.isPending}>
          {resolve.isPending ? t('qc.violations.resolving') : t('qc.violations.resolve')}
        </Button>
      </div>
    </form>
  );
}
