import { useOutcome } from '@labos/api-client/outcomes';
import {
  getGetLeveyJenningsQueryKey,
  getListQcReadingsQueryKey,
  getListQcRunsQueryKey,
  getListQcViolationsQueryKey,
  type QcAnalyzer,
  type QcAnalyzerReading,
  useDismissQcReading,
  useListQcReadings,
  useRereadQcReadings,
} from '@labos/api-client/quality';
import { formatDateTime, formatUnit } from '@labos/i18n';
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
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { MoreRows } from '../../app/more-rows';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { QualityPermissions } from './permissions';

/** The longest reason (server: QcReading.MAX_DISMISSAL). */
const MAX_REASON = 500;

/** The control values analyzers sent that couldn't be recorded, with what each needs (REQ-QUAL-014). Hidden when there are none. */
export function WaitingReadings() {
  const { t } = useTranslation('quality');
  const list = useListQcReadings();
  const [done, setDone] = useOutcome();
  if (list.isError) return <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />;
  const waiting = list.data?.items ?? [];
  if (waiting.length === 0) return done === undefined ? null : <Alert tone="success">{done}</Alert>;
  const analyzers = new Map<string, QcAnalyzer>(waiting.map(({ analyzer }) => [analyzer.id, analyzer]));
  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h2 className="text-lg font-semibold">{t('qc.waiting.title')}</h2>
        <p className="max-w-prose text-muted-foreground">{t('qc.waiting.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-6">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        <MoreRows more={list.data?.more} />
        {[...analyzers.values()].map((analyzer) => (
          <AnalyzerReadings
            key={analyzer.id}
            analyzer={analyzer}
            readings={waiting.filter((reading) => reading.analyzer.id === analyzer.id)}
            onDone={setDone}
          />
        ))}
      </CardContent>
    </Card>
  );
}

interface AnalyzerReadingsProps {
  analyzer: QcAnalyzer;
  readings: QcAnalyzerReading[];
  onDone: (done: string) => void;
}

function AnalyzerReadings({ analyzer, readings, onDone }: AnalyzerReadingsProps) {
  const { t } = useTranslation('quality');
  const id = useId();
  const clock = useLabClock();
  const queryClient = useQueryClient();
  const canRecord = useCan(QualityPermissions.record);
  const [dismissing, setDismissing] = useState<string>();
  const again = useRereadQcReadings({
    mutation: {
      onSuccess: (outcome) => {
        for (const key of [
          getListQcReadingsQueryKey(),
          getListQcViolationsQueryKey().slice(0, 1),
          getListQcRunsQueryKey().slice(0, 1),
          getGetLeveyJenningsQueryKey().slice(0, 1),
        ])
          void queryClient.invalidateQueries({ queryKey: key });
        onDone(t('qc.waiting.readAgain', { ...outcome, analyzer: analyzer.name }));
      },
    },
  });
  return (
    <section aria-labelledby={`${id}-heading`} className="flex flex-col gap-3">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h3 id={`${id}-heading`} className="font-semibold">
          {analyzer.name}
        </h3>
        {canRecord ? (
          <Button
            size="sm"
            variant="secondary"
            disabled={again.isPending}
            aria-label={t('qc.waiting.recordLabel', { analyzer: analyzer.name })}
            onClick={() => {
              again.mutate({ data: { analyzerId: analyzer.id } });
            }}
          >
            {t('qc.waiting.record')}
          </Button>
        ) : null}
      </div>
      {again.error === null ? null : <ProblemAlert problem={again.error} />}
      <Table>
        <TableHead>
          <TableRow>
            <TableHeader>{t('qc.waiting.receivedAt')}</TableHeader>
            <TableHeader>{t('qc.waiting.sampleId')}</TableHeader>
            <TableHeader>{t('qc.waiting.code')}</TableHeader>
            <TableHeader>{t('qc.columns.value')}</TableHeader>
            <TableHeader>{t('qc.waiting.needs')}</TableHeader>
            <TableHeader>
              <span className="sr-only">{t('setup.materials.actions')}</span>
            </TableHeader>
          </TableRow>
        </TableHead>
        <TableBody>
          {readings.map((reading) => (
            <TableRow key={reading.id}>
              <TableCell className="tabular-nums">{formatDateTime(reading.receivedAt, clock)}</TableCell>
              <TableCell className="font-mono">{reading.sampleId}</TableCell>
              <TableCell className="font-mono">{reading.code}</TableCell>
              <TableCell className="tabular-nums">
                {reading.value} {formatUnit(reading.units)}
              </TableCell>
              <TableCell>
                {reading.waitingFor === undefined ? null : t(`qc.waiting.for.${reading.waitingFor}`)}
              </TableCell>
              <TableCell>
                {!canRecord ? null : dismissing === reading.id ? (
                  <DismissForm
                    reading={reading}
                    onDismissed={() => {
                      setDismissing(undefined);
                      void queryClient.invalidateQueries({ queryKey: getListQcReadingsQueryKey() });
                      onDone(t('qc.waiting.dismissed', { sampleId: reading.sampleId, code: reading.code }));
                    }}
                    onCancel={() => {
                      setDismissing(undefined);
                    }}
                  />
                ) : (
                  <Button
                    size="sm"
                    variant="secondary"
                    aria-label={t('qc.waiting.dismissLabel', { sampleId: reading.sampleId, code: reading.code })}
                    onClick={() => {
                      setDismissing(reading.id);
                    }}
                  >
                    {t('qc.waiting.dismiss')}
                  </Button>
                )}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </section>
  );
}

interface DismissFormProps {
  reading: QcAnalyzerReading;
  onDismissed: () => void;
  onCancel: () => void;
}

/** Keeps a value out of QC for good, with the reason. */
function DismissForm({ reading, onDismissed, onCancel }: DismissFormProps) {
  const { t } = useTranslation(['quality', 'common']);
  const id = useId();
  const [reason, setReason] = useState('');
  const [missing, setMissing] = useState(false);
  const dismiss = useDismissQcReading({ mutation: { onSuccess: onDismissed } });
  return (
    <form
      noValidate
      aria-label={t('qc.waiting.dismissLabel', { sampleId: reading.sampleId, code: reading.code })}
      className="flex flex-col gap-2"
      onSubmit={(event) => {
        event.preventDefault();
        const kept = reason.trim();
        setMissing(kept === '');
        if (kept !== '') dismiss.mutate({ readingId: reading.id, data: { reason: kept } });
      }}
    >
      {dismiss.error === null ? null : <ProblemAlert problem={dismiss.error} />}
      <Field
        id={`${id}-reason`}
        label={t('qc.waiting.reason')}
        error={missing ? t('qc.waiting.reasonRequired') : undefined}
        required
      >
        {(control) => (
          <Input
            {...control}
            value={reason}
            maxLength={MAX_REASON}
            autoComplete="off"
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="flex gap-2">
        <Button type="submit" size="sm" disabled={dismiss.isPending}>
          {t('qc.waiting.dismiss')}
        </Button>
        <Button size="sm" variant="secondary" disabled={dismiss.isPending} onClick={onCancel}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}
