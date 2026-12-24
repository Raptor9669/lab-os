import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import { getGetVisitQueryKey, type PregnancyAnswer, useCorrectPregnancy, type Visit } from '@labos/api-client/orders';
import { formatDateTime } from '@labos/i18n';
import { Button, Field, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { VisitPermissions } from './permissions';
import { checkPregnancy, PregnancyFields, type PregnancyValues } from './pregnancy-fields';

/** The longest reason the server takes (contract: PregnancyCorrectionRequest). */
const REASON_LENGTH = 500;

/** What a visit says of a pregnancy, such as "Yes, 20 weeks". */
export function PregnancyAnswerText({ answer }: { answer: PregnancyAnswer }) {
  const { t } = useTranslation('orders');
  if (answer.pregnant === undefined) return t('pregnancy.notAsked');
  if (!answer.pregnant) return t('visit.pregnantAnswer.no');
  return answer.gestationWeeks === undefined
    ? t('pregnancy.weeksUnknown')
    : t('pregnancy.weeks', { count: answer.gestationWeeks });
}

/**
 * What the visit says of a pregnancy, as corrected (ADR-110): each correction with why, and, for the
 * desk and the lab admin, correcting it, such as with weeks nobody asked for. The visit's results
 * are read again by trimester. Nobody is asked it of a man.
 */
export function PregnancyCorrections({ visit }: { visit: Visit }) {
  const { t } = useTranslation('orders');
  const headingId = useId();
  const clock = useLabClock();
  const mayCorrect = useCan(VisitPermissions.correct);
  const canCorrect = mayCorrect && visit.patient.sex !== 'male';
  const [open, setOpen] = useState(false);
  const corrections = visit.pregnancyCorrections ?? [];
  if (!canCorrect && corrections.length === 0) return null;
  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-3">
      <h2 id={headingId} className="font-medium">
        {t('pregnancy.title')}
      </h2>
      {corrections.length === 0 ? null : (
        <ul className="flex flex-col gap-2">
          {corrections.map((correction) => (
            <li key={correction.id} className="flex flex-col gap-0.5">
              <span>
                <PregnancyAnswerText answer={correction.previous} /> →{' '}
                <PregnancyAnswerText answer={correction.corrected} />
              </span>
              <span className="text-sm text-muted-foreground">
                {t('pregnancy.because', {
                  reason: correction.reason,
                  at: formatDateTime(correction.correctedAt, clock),
                  by: correction.correctedBy ?? t('pregnancy.someone'),
                })}
              </span>
            </li>
          ))}
        </ul>
      )}
      {!canCorrect ? null : open ? (
        <CorrectionForm
          visit={visit}
          onDone={() => {
            setOpen(false);
          }}
        />
      ) : (
        <Button
          variant="secondary"
          className="w-fit"
          onClick={() => {
            setOpen(true);
          }}
        >
          {t('pregnancy.correct')}
        </Button>
      )}
    </section>
  );
}

/** The visit's answer, as the form starts from it. */
function valuesOf({ pregnant, gestationWeeks }: PregnancyAnswer): PregnancyValues {
  return {
    answer: pregnant === undefined ? 'unknown' : pregnant ? 'yes' : 'no',
    weeks: gestationWeeks === undefined ? '' : String(gestationWeeks),
  };
}

function CorrectionForm({ visit, onDone }: { visit: Visit; onDone: () => void }) {
  const { t } = useTranslation(['orders', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [idempotencyKey] = useState(newIdempotencyKey);
  const [pregnancy, setPregnancy] = useState(() => valuesOf(visit.patient));
  const [reason, setReason] = useState('');
  const [weeksProblem, setWeeksProblem] = useState(false);
  const [missing, setMissing] = useState(false);
  const correct = useCorrectPregnancy({
    mutation: {
      onSuccess: (corrected) => {
        queryClient.setQueryData(getGetVisitQueryKey(visit.id), corrected);
        onDone();
      },
    },
  });
  const unchanged = correct.error instanceof ApiProblem && correct.error.errorFor('pregnant') === 'Unchanged';

  return (
    <form
      noValidate
      aria-label={t('pregnancy.correct')}
      className="flex flex-col gap-4 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const typed = reason.trim();
        const answer = checkPregnancy(pregnancy);
        setWeeksProblem(answer === undefined);
        setMissing(typed === '');
        if (answer === undefined || typed === '') return;
        correct.mutate({
          visitId: visit.id,
          data: { ...answer, reason: typed },
          headers: { 'Idempotency-Key': idempotencyKey },
        });
      }}
    >
      <p className="max-w-prose text-sm text-muted-foreground">{t('pregnancy.intro')}</p>
      <PregnancyFields value={pregnancy} weeksProblem={weeksProblem} onChange={setPregnancy} />
      <Field
        id={`${id}-reason`}
        label={t('pregnancy.reason')}
        error={missing ? t('pregnancy.reasonRequired') : undefined}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            value={reason}
            rows={2}
            maxLength={REASON_LENGTH}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      {unchanged ? <p className="text-sm font-medium text-danger">{t('pregnancy.unchanged')}</p> : null}
      {correct.error === null || unchanged ? null : <ProblemAlert problem={correct.error} />}
      <div className="flex gap-3">
        <Button type="submit" disabled={correct.isPending}>
          {correct.isPending ? t('pregnancy.saving') : t('pregnancy.save')}
        </Button>
        <Button variant="secondary" disabled={correct.isPending} onClick={onDone}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}
