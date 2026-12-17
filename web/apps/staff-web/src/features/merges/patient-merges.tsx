import {
  getListPatientMergesQueryKey,
  type PatientMerge,
  type PatientMergeList,
  useListPatientMerges,
  useUndoPatientMerge,
} from '@labos/api-client/identity';
import { formatDateTime } from '@labos/i18n';
import { Button, Card, CardContent, CardHeader, Field, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { mergeFieldProblem, type ReasonProblem, reasonProblem } from './merge-reason';
import { MergePermissions } from './permissions';

/**
 * The records merged into this one (ADR-059), current first, and those undone. The lab admin undoes
 * a current one with a reason; nothing else changes, so the record is its own again exactly.
 * Shows nothing for a record nothing was ever merged into.
 */
export function PatientMerges({ patientId }: { patientId: string }) {
  const { t } = useTranslation(['identity', 'common']);
  const titleId = useId();
  const merges = useListPatientMerges(patientId);
  if (merges.isPending || (merges.isSuccess && merges.data.items.length === 0)) return null;
  return (
    <Card aria-labelledby={titleId}>
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('merges.title')}
        </h2>
      </CardHeader>
      <CardContent>
        {merges.isError ? (
          <ProblemAlert problem={merges.error} onRetry={() => void merges.refetch()} />
        ) : (
          <ul className="flex flex-col divide-y">
            {merges.data.items.map((merge) => (
              <MergeItem key={merge.id} merge={merge} keptId={patientId} />
            ))}
          </ul>
        )}
      </CardContent>
    </Card>
  );
}

function MergeItem({ merge, keptId }: { merge: PatientMerge; keptId: string }) {
  const { t } = useTranslation('identity');
  const clock = useLabClock();
  const canMerge = useCan(MergePermissions.merge);
  const [undoing, setUndoing] = useState(false);
  const mergedAt = formatDateTime(merge.mergedAt, clock);
  return (
    <li className="flex flex-col gap-2 py-3 first:pt-0 last:pb-0">
      <p>
        <Link
          to="/patients/$patientId"
          params={{ patientId: merge.merged.patientId }}
          className="font-mono font-medium text-primary underline-offset-4 hover:underline"
        >
          {merge.merged.patientNumber}
        </Link>{' '}
        {merge.merged.fullName}
      </p>
      <p className="text-sm text-muted-foreground">
        {merge.mergedByName === undefined
          ? t('merges.mergedAt', { time: mergedAt })
          : t('merges.mergedBy', { time: mergedAt, name: merge.mergedByName })}
        {' · '}
        {merge.reason}
      </p>
      {merge.undoneAt === undefined ? null : (
        <p className="text-sm text-muted-foreground">
          {t('merges.undone', {
            time: formatDateTime(merge.undoneAt, clock),
            name: merge.undoneByName ?? t('merges.someone'),
            reason: merge.undoReason ?? '',
          })}
        </p>
      )}
      {merge.undoneAt !== undefined || !canMerge ? null : undoing ? (
        <UndoMerge
          merge={merge}
          keptId={keptId}
          onCancel={() => {
            setUndoing(false);
          }}
        />
      ) : (
        <Button
          variant="secondary"
          size="sm"
          className="w-fit"
          onClick={() => {
            setUndoing(true);
          }}
        >
          {t('merges.undo')}
        </Button>
      )}
    </li>
  );
}

function UndoMerge({ merge, keptId, onCancel }: { merge: PatientMerge; keptId: string; onCancel: () => void }) {
  const { t } = useTranslation(['identity', 'common']);
  const queryClient = useQueryClient();
  const undo = useUndoPatientMerge();
  const [reason, setReason] = useState('');
  const [problem, setProblem] = useState<ReasonProblem>();
  const serverProblem = mergeFieldProblem(undo.error, 'reason');
  const shown = problem ?? serverProblem;

  const submit = () => {
    const found = reasonProblem(reason);
    setProblem(found);
    if (found !== undefined) return;
    undo.mutate(
      // An undoing is the same however often it is sent, so it needs no idempotency key.
      { mergeId: merge.id, data: { reason: reason.trim() } },
      {
        onSuccess: (undone) => {
          queryClient.setQueryData<PatientMergeList>(getListPatientMergesQueryKey(keptId), (list) =>
            list === undefined ? list : { items: list.items.map((item) => (item.id === undone.id ? undone : item)) },
          );
          // Both records, and the visits, dues and advances of the person, are no longer as they were.
          void queryClient.invalidateQueries();
        },
      },
    );
  };

  return (
    <form
      noValidate
      aria-label={t('merges.undoTitle', { number: merge.merged.patientNumber })}
      className="flex max-w-xl flex-col gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      {undo.isError && serverProblem === undefined ? <ProblemAlert problem={undo.error} /> : null}
      <Field
        id={`${merge.id}-undo-reason`}
        label={t('merges.undoReason')}
        hint={t('merges.undoHint')}
        error={shown === undefined ? undefined : t(`merges.reasonProblem.${shown === 'Size' ? 'Size' : 'Required'}`)}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            value={reason}
            rows={2}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="flex gap-2">
        <Button type="submit" disabled={undo.isPending}>
          {undo.isPending ? t('merges.undoing') : t('merges.confirmUndo')}
        </Button>
        <Button variant="secondary" onClick={onCancel}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}
