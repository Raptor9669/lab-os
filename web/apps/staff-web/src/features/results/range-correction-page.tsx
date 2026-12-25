import { useOutcome } from '@labos/api-client/outcomes';
import {
  type AffectedResult,
  type AffectedResultList,
  getListAffectedResultsQueryKey,
  type RangeChange,
  useCorrectRanges,
  useListAffectedResults,
} from '@labos/api-client/results';
import { formatDateTime, formatUnit } from '@labos/i18n';
import {
  Alert,
  Badge,
  Button,
  Card,
  CardContent,
  CardHeader,
  Field,
  Select,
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
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { rangeCorrectionRoute } from '../../app/router';
import { ScreenAccess } from '../../app/screen-access';
import { RESULTS_FEATURE, ResultPermissions } from './permissions';
import { FLAG_TONES, formatRange } from './result-format';

/** As long as the server keeps a reason (contract: NewRangeCorrection). */
const REASON_LENGTH = 500;
/** How far back the list may look, in days (contract: listAffectedResults). */
const PERIODS = [30, 90, 365, 1095] as const;

/**
 * The results a corrected reference range changes (REQ-RSLT-034, REQ-RSLT-035, ADR-145): the signatory
 * chooses which are read against it, with a reason. Nothing is read again unasked.
 */
export function RangeCorrectionPage() {
  const { t } = useTranslation('results');
  useDocumentTitle(t('ranges.title'));
  return (
    <ScreenAccess feature={RESULTS_FEATURE} permission={ResultPermissions.correctRanges}>
      <AffectedResults />
    </ScreenAccess>
  );
}

function AffectedResults() {
  const { t } = useTranslation(['results', 'common']);
  const { testId } = rangeCorrectionRoute.useParams();
  const id = useId();
  const queryClient = useQueryClient();
  const [days, setDays] = useState<number>(90);
  const [done, setDone] = useOutcome();
  const list = useListAffectedResults({ testId, days });
  return (
    <Card aria-labelledby={id} className="max-w-6xl">
      <CardHeader className="flex flex-col gap-3">
        <h1 id={id} className="text-xl font-semibold">
          {list.data === undefined ? t('ranges.title') : t('ranges.titleOf', { test: list.data.testName })}
        </h1>
        <p className="max-w-prose text-muted-foreground">{t('ranges.intro')}</p>
        <Field id={`${id}-days`} label={t('ranges.period')}>
          {(control) => (
            <Select
              {...control}
              className="max-w-56"
              value={days}
              onChange={(event) => {
                setDone(undefined);
                setDays(Number(event.target.value));
              }}
            >
              {PERIODS.map((period) => (
                <option key={period} value={period}>
                  {t('ranges.days', { count: period })}
                </option>
              ))}
            </Select>
          )}
        </Field>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {list.isError ? (
          <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p aria-busy className="text-muted-foreground">
            {t('common:status.loading')}
          </p>
        ) : list.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('ranges.none')}</p>
        ) : (
          <CorrectionForm
            key={`${list.data.versionId} ${String(days)}`}
            testId={testId}
            affected={list.data}
            onCorrected={(message) => {
              setDone(message);
              void queryClient.invalidateQueries({ queryKey: getListAffectedResultsQueryKey() });
            }}
          />
        )}
      </CardContent>
    </Card>
  );
}

interface CorrectionFormProps {
  testId: string;
  affected: AffectedResultList;
  onCorrected: (message: string) => void;
}

function CorrectionForm({ testId, affected, onCorrected }: CorrectionFormProps) {
  const { t } = useTranslation('results');
  const id = useId();
  const reasonInput = useRef<HTMLTextAreaElement>(null);
  const [left, setLeft] = useState<ReadonlySet<string>>(new Set());
  const [reason, setReason] = useState('');
  // One key for one approval: trying again after a lost answer never corrects twice.
  const [idempotencyKey, setIdempotencyKey] = useState(() => crypto.randomUUID());
  const [missing, setMissing] = useState<'reason' | 'tests'>();
  const chosen = affected.items.filter(({ test }) => !left.has(test.id)).map(({ test }) => test.id);
  const correct = useCorrectRanges({
    mutation: {
      onSuccess: ({ reread, toSendBack }) => {
        setReason('');
        setIdempotencyKey(crypto.randomUUID());
        onCorrected(
          [
            t('ranges.reread', { count: reread }),
            toSendBack === 0 ? undefined : t('ranges.toSendBack', { count: toSendBack }),
          ]
            .filter((line) => line !== undefined)
            .join(' '),
        );
      },
    },
  });
  return (
    <form
      noValidate
      className="flex flex-col gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        const written = reason.trim();
        if (chosen.length === 0) {
          setMissing('tests');
          return;
        }
        if (written === '') {
          setMissing('reason');
          reasonInput.current?.focus();
          return;
        }
        setMissing(undefined);
        correct.mutate({
          data: { testId, versionId: affected.versionId, testResultIds: chosen, reason: written },
          headers: { 'Idempotency-Key': idempotencyKey },
        });
      }}
    >
      {affected.more ? <Alert tone="warning">{t('ranges.more', { count: affected.items.length })}</Alert> : null}
      <Table>
        <TableHead>
          <tr>
            <TableHeader>{t('ranges.columns.choose')}</TableHeader>
            <TableHeader>{t('ranges.columns.visit')}</TableHeader>
            <TableHeader>{t('ranges.columns.status')}</TableHeader>
            <TableHeader>{t('ranges.columns.changes')}</TableHeader>
          </tr>
        </TableHead>
        <TableBody>
          {affected.items.map((item) => (
            <AffectedRow
              key={item.test.id}
              item={item}
              chosen={!left.has(item.test.id)}
              onChoose={(choose) => {
                setMissing(undefined);
                setLeft((others) => {
                  const next = new Set(others);
                  if (choose) next.delete(item.test.id);
                  else next.add(item.test.id);
                  return next;
                });
              }}
            />
          ))}
        </TableBody>
      </Table>
      {correct.error === null ? null : <ProblemAlert problem={correct.error} />}
      {missing === 'tests' ? <Alert tone="danger">{t('ranges.chooseOne')}</Alert> : null}
      <Field
        id={`${id}-reason`}
        label={t('ranges.reason')}
        hint={t('ranges.reasonHint')}
        error={missing === 'reason' ? t('ranges.reasonRequired') : undefined}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            ref={reasonInput}
            rows={2}
            maxLength={REASON_LENGTH}
            className="max-w-xl"
            value={reason}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      <div>
        <Button type="submit" disabled={correct.isPending}>
          {correct.isPending ? t('ranges.submitting') : t('ranges.submit', { count: chosen.length })}
        </Button>
      </div>
    </form>
  );
}

interface AffectedRowProps {
  item: AffectedResult;
  chosen: boolean;
  onChoose: (choose: boolean) => void;
}

function AffectedRow({ item: { test, changes }, chosen, onChoose }: AffectedRowProps) {
  const { t } = useTranslation('results');
  const clock = useLabClock();
  return (
    <TableRow>
      <TableCell>
        <input
          type="checkbox"
          className="size-4 accent-primary"
          aria-label={t('ranges.choose', { sampleId: test.sampleId })}
          checked={chosen}
          onChange={(event) => {
            onChoose(event.target.checked);
          }}
        />
      </TableCell>
      <TableCell>
        <Link
          to="/results/$testResultId"
          params={{ testResultId: test.id }}
          className="font-mono text-primary underline-offset-4 hover:underline"
        >
          {test.visitNumber}
        </Link>
        <span className="block">{test.patientName}</span>
        <span className="block text-sm text-muted-foreground">{formatDateTime(test.collectedAt, clock)}</span>
      </TableCell>
      <TableCell>{t(`status.${test.status}`)}</TableCell>
      <TableCell>
        <ul className="flex flex-col gap-1">
          {changes.map((change) => (
            <li key={change.parameterCode}>
              <Change change={change} />
            </li>
          ))}
        </ul>
      </TableCell>
    </TableRow>
  );
}

function Change({ change }: { change: RangeChange }) {
  const { t } = useTranslation('results');
  const range = (used: RangeChange['rangeBefore']) => formatRange(used) ?? t('ranges.noRange');
  return (
    <>
      <span className="font-medium">{change.parameterName}</span>{' '}
      {change.value === undefined ? null : (
        <span className="tabular-nums">
          {change.value} {change.unit === undefined ? null : formatUnit(change.unit)}{' '}
        </span>
      )}
      {change.flagBefore === undefined || change.flagAfter === undefined ? null : (
        <>
          <Badge tone={FLAG_TONES[change.flagBefore]}>{t(`flags.${change.flagBefore}`)}</Badge>{' '}
          <span className="text-sm text-muted-foreground">{t('ranges.becomes')}</span>{' '}
          <Badge tone={FLAG_TONES[change.flagAfter]}>{t(`flags.${change.flagAfter}`)}</Badge>
        </>
      )}
      <span className="block text-sm text-muted-foreground">
        {t('ranges.rangeChange', { before: range(change.rangeBefore), after: range(change.rangeAfter) })}
      </span>
    </>
  );
}
