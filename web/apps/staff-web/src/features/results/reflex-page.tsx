import { useOutcome } from '@labos/api-client/outcomes';
import {
  getListReflexOrdersQueryKey,
  type ReflexOrder,
  useApproveReflexOrder,
  useDeclineReflexOrder,
  useListReflexOrders,
} from '@labos/api-client/results';
import { formatDateTime, formatUnit } from '@labos/i18n';
import { Alert, Badge, Button, Card, CardContent, CardHeader, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { MoreRows } from '../../app/more-rows';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { RESULTS_FEATURE, ResultPermissions } from './permissions';
import { FLAG_TONES, formatRange } from './result-format';

/** How often the screen looks for newly proposed tests. */
const REFRESH_MS = 30_000;
/** As long as the server keeps a reason (server: ReflexOrder). */
const NOTE_LENGTH = 500;

/**
 * The reflex tests waiting for a signatory (REQ-RSLT-027, REQ-RSLT-028, ADR-112): each with the value
 * that called for it, to add to its visit and sample or to decline with a reason.
 */
export function ReflexPage() {
  const { t } = useTranslation('results');
  useDocumentTitle(t('reflex.title'));
  return (
    <ScreenAccess feature={RESULTS_FEATURE} permission={ResultPermissions.decideReflex}>
      <WaitingReflexes />
    </ScreenAccess>
  );
}

function WaitingReflexes() {
  const { t } = useTranslation(['results', 'common']);
  const queryClient = useQueryClient();
  const list = useListReflexOrders({}, { query: { refetchInterval: REFRESH_MS } });
  const [done, setDone] = useOutcome();
  const decided = (message: string) => {
    setDone(message);
    void queryClient.invalidateQueries({ queryKey: getListReflexOrdersQueryKey() });
  };
  return (
    <Card className="max-w-5xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('reflex.title')}</h1>
        <p className="max-w-prose text-muted-foreground">{t('reflex.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        <MoreRows more={list.data?.more} />
        {list.isError ? (
          <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : list.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('reflex.empty')}</p>
        ) : (
          list.data.items.map((reflex) => <Reflex key={reflex.id} reflex={reflex} onDecided={decided} />)
        )}
      </CardContent>
    </Card>
  );
}

interface ReflexProps {
  reflex: ReflexOrder;
  onDecided: (message: string) => void;
}

function Reflex({ reflex, onDecided }: ReflexProps) {
  const { t } = useTranslation('results');
  const titleId = useId();
  const clock = useLabClock();
  const [declining, setDeclining] = useState(false);
  const { source, test } = reflex;
  const name = test?.name ?? t('reflex.unavailable');
  const approve = useApproveReflexOrder({
    mutation: {
      onSuccess: () => {
        onDecided(t('reflex.approved', { test: name, patient: source.patientName, visit: source.visitNumber }));
      },
    },
  });
  return (
    <section aria-labelledby={titleId} className="flex flex-col gap-3 rounded-lg border border-border p-4">
      <div className="flex flex-col gap-1">
        <h2 id={titleId} className="font-medium">
          {t('reflex.heading', { test: name, patient: source.patientName })}
        </h2>
        <p className="text-sm text-muted-foreground">
          {t('reflex.details', {
            visit: source.visitNumber,
            patientNumber: source.patientNumber,
            sampleId: source.sampleId,
            at: formatDateTime(reflex.proposedAt, clock),
          })}
        </p>
      </div>
      <CallingValue reflex={reflex} />
      <p className="text-sm">
        {t('reflex.rule', { source: reflex.ruleSource })}{' '}
        {test === undefined ? null : reflex.keepsUntil === undefined ? (
          <span className="font-medium text-warning">{t('reflex.noLimits')}</span>
        ) : (
          <span>{t('reflex.keepsUntil', { at: formatDateTime(reflex.keepsUntil, clock) })}</span>
        )}
      </p>
      {approve.error === null ? null : <ProblemAlert problem={approve.error} />}
      {declining ? (
        <DeclineForm
          reflex={reflex}
          name={name}
          onDeclined={() => {
            onDecided(t('reflex.declined', { test: name, patient: source.patientName }));
          }}
          onCancel={() => {
            setDeclining(false);
          }}
        />
      ) : (
        <div className="flex flex-wrap gap-3">
          {test === undefined ? null : (
            <Button
              disabled={approve.isPending}
              aria-label={t('reflex.approveLabel', { test: name, patient: source.patientName })}
              onClick={() => {
                approve.mutate({ reflexOrderId: reflex.id, headers: { 'If-Match': `"${String(reflex.version)}"` } });
              }}
            >
              {approve.isPending ? t('reflex.approving') : t('reflex.approve')}
            </Button>
          )}
          <Button
            variant="secondary"
            disabled={approve.isPending}
            aria-label={t('reflex.declineLabel', { test: name, patient: source.patientName })}
            onClick={() => {
              setDeclining(true);
            }}
          >
            {t('reflex.decline')}
          </Button>
        </div>
      )}
    </section>
  );
}

/** The value that called for the test; a sensitive test's is seen only by opening it, which is audited (ADR-079). */
function CallingValue({ reflex }: { reflex: ReflexOrder }) {
  const { t } = useTranslation('results');
  const { source, value } = reflex;
  const range = formatRange(value?.range);
  return (
    <div className="flex flex-wrap items-center gap-3">
      <span>{t('reflex.parameter', { test: source.testName, parameter: reflex.parameterName })}</span>
      {value === undefined ? (
        <span className="text-muted-foreground">{t('reflex.sensitive')}</span>
      ) : (
        <>
          <span className="font-medium tabular-nums">
            {value.reportedValue} {value.unit === undefined ? null : formatUnit(value.unit)}
          </span>
          {value.flag === undefined ? null : <Badge tone={FLAG_TONES[value.flag]}>{t(`flags.${value.flag}`)}</Badge>}
          {range === undefined ? null : (
            <span className="text-sm text-muted-foreground">{t('reflex.range', { range })}</span>
          )}
        </>
      )}
      <Link
        to="/results/$testResultId"
        params={{ testResultId: source.id }}
        className="text-primary underline-offset-4 hover:underline"
      >
        {t('reflex.open')}
      </Link>
    </div>
  );
}

interface DeclineFormProps {
  reflex: ReflexOrder;
  name: string;
  onDeclined: () => void;
  onCancel: () => void;
}

function DeclineForm({ reflex, name, onDeclined, onCancel }: DeclineFormProps) {
  const { t } = useTranslation('results');
  const id = useId();
  const [note, setNote] = useState('');
  const [missing, setMissing] = useState(false);
  const decline = useDeclineReflexOrder({ mutation: { onSuccess: onDeclined } });
  return (
    <form
      noValidate
      aria-label={t('reflex.declineLabel', { test: name, patient: reflex.source.patientName })}
      className="flex flex-col gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        const reason = note.trim();
        setMissing(reason === '');
        if (reason === '') return;
        decline.mutate({
          reflexOrderId: reflex.id,
          data: { note: reason },
          headers: { 'If-Match': `"${String(reflex.version)}"` },
        });
      }}
    >
      {decline.error === null ? null : <ProblemAlert problem={decline.error} />}
      <Field
        id={`${id}-note`}
        label={t('reflex.reason')}
        error={missing ? t('reflex.reasonRequired') : undefined}
        required
      >
        {(control) => (
          <Input
            {...control}
            value={note}
            maxLength={NOTE_LENGTH}
            autoComplete="off"
            onChange={(event) => {
              setNote(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="flex flex-wrap gap-3">
        <Button type="submit" variant="danger" disabled={decline.isPending}>
          {decline.isPending ? t('reflex.declining') : t('reflex.decline')}
        </Button>
        <Button variant="secondary" disabled={decline.isPending} onClick={onCancel}>
          {t('reflex.cancel')}
        </Button>
      </div>
    </form>
  );
}
