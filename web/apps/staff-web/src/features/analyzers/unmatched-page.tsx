import { ApiProblem } from '@labos/api-client';
import {
  getListUnmatchedResultsQueryKey,
  type UnmatchedResult,
  type UnmatchedResultList,
  useAssignUnmatchedResult,
  useDismissUnmatchedResult,
  useListUnmatchedResults,
} from '@labos/api-client/instruments';
import { useOutcome } from '@labos/api-client/outcomes';
import { formatDateTime } from '@labos/i18n';
import { Alert, Button, Card, CardContent, CardHeader, Field, Input, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { MoreRows } from '../../app/more-rows';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { ANALYZERS_FEATURE, AnalyzerPermissions } from './permissions';

/** How often the queue asks again, so results analyzers send for unknown samples show. */
const REFRESH_MS = 30_000;
/** The longest sample ID and reason the server takes (contract: ResultAssignment, ResultDismissal). */
const SAMPLE_ID_LENGTH = 40;
const REASON_LENGTH = 500;

export function UnmatchedPage() {
  const { t } = useTranslation('instruments');
  useDocumentTitle(t('unmatched.title'));
  return (
    <ScreenAccess feature={ANALYZERS_FEATURE} permission={AnalyzerPermissions.resolveResults}>
      <UnmatchedQueue />
    </ScreenAccess>
  );
}

/**
 * Results analyzers sent for a sample ID the lab doesn't know (REQ-INST-011): each is assigned to its
 * sample, which matches it again, or dismissed with a reason. None is ever deleted.
 */
function UnmatchedQueue() {
  const { t } = useTranslation(['instruments', 'common']);
  const queryClient = useQueryClient();
  const queue = useListUnmatchedResults({ query: { refetchInterval: REFRESH_MS } });
  const [done, setDone] = useOutcome();
  const resolved = (entry: UnmatchedResult, message: string) => {
    queryClient.setQueryData<UnmatchedResultList>(getListUnmatchedResultsQueryKey(), (list) =>
      list === undefined ? list : { items: list.items.filter((each) => each.result.id !== entry.result.id) },
    );
    setDone(message);
  };

  return (
    <div className="flex flex-col gap-6">
      <header className="flex max-w-3xl flex-col gap-1">
        <h1 className="text-xl font-semibold">{t('unmatched.title')}</h1>
        <p className="text-muted-foreground">{t('unmatched.intro')}</p>
      </header>
      {done === undefined ? null : <Alert tone="success">{done}</Alert>}
      <MoreRows more={queue.data?.more} />
      {queue.isError ? (
        <ProblemAlert problem={queue.error} onRetry={() => void queue.refetch()} />
      ) : queue.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : queue.data.items.length === 0 ? (
        <p className="text-muted-foreground">{t('unmatched.empty')}</p>
      ) : (
        queue.data.items.map((entry) => (
          <UnmatchedCard
            key={entry.result.id}
            entry={entry}
            onResolved={(message) => {
              resolved(entry, message);
            }}
          />
        ))
      )}
    </div>
  );
}

type Action = 'assign' | 'dismiss';

/** One result: what the analyzer sent, and the ways to resolve it. */
function UnmatchedCard({ entry, onResolved }: { entry: UnmatchedResult; onResolved: (message: string) => void }) {
  const { t } = useTranslation(['instruments', 'common']);
  const titleId = useId();
  const clock = useLabClock();
  const [action, setAction] = useState<Action>();
  const { result } = entry;

  return (
    <Card aria-labelledby={titleId} className="max-w-4xl">
      <CardHeader className="flex flex-col gap-1">
        <h2 id={titleId} className="font-semibold">
          {t('unmatched.resultTitle', { code: result.code, sampleId: result.sampleId })}
        </h2>
        <p className="text-sm text-muted-foreground">
          {t('unmatched.sent', { analyzer: entry.analyzerName, at: formatDateTime(entry.receivedAt, clock) })}
        </p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-4">
          <Detail term={t('results.columns.sampleId')} value={result.sampleId} mono />
          <Detail term={t('results.columns.code')} value={result.code} mono />
          <Detail term={t('results.columns.value')} value={`${result.value} ${result.units}`.trim()} />
          <Detail term={t('results.columns.flags')} value={result.flags === '' ? '—' : result.flags} mono />
        </dl>
        {result.takenBackAt === undefined ? null : (
          <Alert tone="warning">{t('unmatched.takenBack', { at: formatDateTime(result.takenBackAt, clock) })}</Alert>
        )}
        {action === 'assign' ? (
          <AssignForm
            entry={entry}
            onCancel={() => {
              setAction(undefined);
            }}
            onAssigned={(sampleId) => {
              onResolved(t('unmatched.assigned', { code: result.code, sampleId }));
            }}
          />
        ) : action === 'dismiss' ? (
          <DismissForm
            entry={entry}
            onCancel={() => {
              setAction(undefined);
            }}
            onDismissed={() => {
              onResolved(t('unmatched.dismissed', { code: result.code, sampleId: result.sampleId }));
            }}
          />
        ) : (
          <div className="flex gap-3">
            <Button
              aria-label={t('unmatched.assignLabel', { code: result.code, sampleId: result.sampleId })}
              onClick={() => {
                setAction('assign');
              }}
            >
              {t('unmatched.assign')}
            </Button>
            <Button
              variant="secondary"
              aria-label={t('unmatched.dismissLabel', { code: result.code, sampleId: result.sampleId })}
              onClick={() => {
                setAction('dismiss');
              }}
            >
              {t('unmatched.dismiss')}
            </Button>
          </div>
        )}
      </CardContent>
    </Card>
  );
}

interface AssignFormProps {
  entry: UnmatchedResult;
  onAssigned: (sampleId: string) => void;
  onCancel: () => void;
}

/** Names the sample the result is of: it is matched again, as if the analyzer had sent that ID. */
function AssignForm({ entry, onAssigned, onCancel }: AssignFormProps) {
  const { t } = useTranslation(['instruments', 'common']);
  const id = useId();
  const input = useRef<HTMLInputElement>(null);
  const [sampleId, setSampleId] = useState('');
  const [missing, setMissing] = useState(false);
  const assign = useAssignUnmatchedResult({
    mutation: {
      onSuccess: () => {
        onAssigned(sampleId.trim());
      },
    },
  });

  useEffect(() => {
    input.current?.focus();
  }, []);

  return (
    <form
      noValidate
      aria-label={t('unmatched.assignTitle')}
      className="flex flex-col gap-3 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const typed = sampleId.trim();
        setMissing(typed === '');
        if (typed === '') return;
        assign.mutate({ resultId: entry.result.id, data: { sampleId: typed } });
      }}
    >
      <Field
        id={`${id}-sample-id`}
        label={t('unmatched.sampleId')}
        hint={t('unmatched.sampleIdHint')}
        error={missing ? t('unmatched.sampleIdRequired') : undefined}
        required
      >
        {(control) => (
          <Input
            {...control}
            ref={input}
            value={sampleId}
            inputMode="numeric"
            autoComplete="off"
            maxLength={SAMPLE_ID_LENGTH}
            className="max-w-48 font-mono tabular-nums"
            onChange={(event) => {
              setSampleId(event.target.value);
            }}
          />
        )}
      </Field>
      {assign.error === null ? null : <ProblemAlert problem={assign.error} />}
      <div className="flex gap-3">
        <Button type="submit" disabled={assign.isPending}>
          {assign.isPending ? t('unmatched.assigning') : t('unmatched.assignConfirm')}
        </Button>
        <Button variant="secondary" disabled={assign.isPending} onClick={onCancel}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}

interface DismissFormProps {
  entry: UnmatchedResult;
  onDismissed: () => void;
  onCancel: () => void;
}

/** Dismisses the result with the reason it belongs to no patient's sample, such as a calibrator run. */
function DismissForm({ entry, onDismissed, onCancel }: DismissFormProps) {
  const { t } = useTranslation(['instruments', 'common']);
  const id = useId();
  const input = useRef<HTMLTextAreaElement>(null);
  const [reason, setReason] = useState('');
  const [missing, setMissing] = useState(false);
  const dismiss = useDismissUnmatchedResult({
    mutation: {
      onSuccess: onDismissed,
      onError: (error) => {
        if (error instanceof ApiProblem && error.errors.some((each) => each.field === 'reason')) setMissing(true);
      },
    },
  });
  const placed = dismiss.error instanceof ApiProblem && dismiss.error.errors.some((each) => each.field === 'reason');

  useEffect(() => {
    input.current?.focus();
  }, []);

  return (
    <form
      noValidate
      aria-label={t('unmatched.dismissTitle')}
      className="flex flex-col gap-3 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const typed = reason.trim();
        setMissing(typed === '');
        if (typed === '') return;
        dismiss.mutate({ resultId: entry.result.id, data: { reason: typed } });
      }}
    >
      <Field
        id={`${id}-reason`}
        label={t('unmatched.reason')}
        hint={t('unmatched.reasonHint')}
        error={missing ? t('unmatched.reasonRequired') : undefined}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            ref={input}
            value={reason}
            rows={2}
            maxLength={REASON_LENGTH}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      {dismiss.error === null || placed ? null : <ProblemAlert problem={dismiss.error} />}
      <div className="flex gap-3">
        <Button type="submit" variant="danger" disabled={dismiss.isPending}>
          {dismiss.isPending ? t('unmatched.dismissing') : t('unmatched.dismissConfirm')}
        </Button>
        <Button variant="secondary" disabled={dismiss.isPending} onClick={onCancel}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}

function Detail({ term, value, mono = false }: { term: string; value: string; mono?: boolean }) {
  return (
    <div className="flex flex-col gap-1">
      <dt className="text-sm text-muted-foreground">{term}</dt>
      <dd className={mono ? 'font-mono' : undefined}>{value}</dd>
    </div>
  );
}
