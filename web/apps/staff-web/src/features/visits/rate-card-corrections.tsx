import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import { getGetVisitQueryKey, useCorrectRateCard, type Visit } from '@labos/api-client/orders';
import { useListRateCards } from '@labos/api-client/pricing';
import { formatDateTime, formatRupees } from '@labos/i18n';
import { Alert, Button, Field, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { RatePermissions } from '../rates/permissions';
import { VisitPermissions } from './permissions';
import { RateCardFields, type ReferenceProblem } from './rate-card-fields';

/** The longest reason the server takes (contract: RateCardCorrectionRequest). */
const REASON_LENGTH = 500;

/**
 * The rate card the visit was priced on, as corrected (ADR-153): each correction, with what the visit
 * came to before and after, and, for the desk and the lab admin, correcting it. The server refuses while the visit has a bill.
 */
export function RateCardCorrections({ visit }: { visit: Visit }) {
  const { t } = useTranslation('orders');
  const headingId = useId();
  const mayCorrect = useCan(VisitPermissions.correct);
  const maySeeCards = useCan(RatePermissions.view);
  const canCorrect = mayCorrect && maySeeCards && visit.items.some((item) => item.status !== 'cancelled');
  const [open, setOpen] = useState(false);
  if (!canCorrect && (visit.rateCardCorrections ?? []).length === 0) return null;
  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-3">
      <h2 id={headingId} className="font-medium">
        {t('rateCardCorrection.title')}
      </h2>
      <CorrectionList visit={visit} />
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
          {t('rateCardCorrection.correct')}
        </Button>
      )}
    </section>
  );
}

function CorrectionList({ visit }: { visit: Visit }) {
  const { t } = useTranslation('orders');
  const clock = useLabClock();
  const corrections = visit.rateCardCorrections ?? [];
  if (corrections.length === 0) return null;
  const named = (card: string | undefined, paise: number) =>
    t('rateCardCorrection.at', {
      card: card ?? t('newVisit.walkIn'),
      total: formatRupees(paise),
    });
  return (
    <ul className="flex flex-col gap-2">
      {corrections.map((correction) => (
        <li key={correction.id} className="flex flex-col gap-0.5">
          <span>
            {t('referrer.changed', {
              from: named(correction.previousCard, correction.previousTotalPaise),
              to: named(correction.card, correction.totalPaise),
            })}
          </span>
          <span className="text-sm text-muted-foreground">
            {t('referrer.because', {
              reason: correction.reason,
              at: formatDateTime(correction.correctedAt, clock),
              by: correction.correctedBy ?? t('referrer.someone'),
            })}
          </span>
        </li>
      ))}
    </ul>
  );
}

/** The names of what the card can't price, from the places the server gives them. */
function unpriced(error: ApiProblem, visit: Visit): string[] {
  return error.errors.flatMap(({ field }) => {
    const place = /^(tests|packages)\[(\d+)\]$/.exec(field);
    if (place === null) return [];
    const line = Number(place[2]);
    const name =
      place[1] === 'tests'
        ? visit.items.find((item) => item.line === line)?.testName
        : visit.packages.find((each) => each.line === line)?.name;
    return name === undefined ? [] : [name];
  });
}

function referenceProblemOf(error: ApiProblem): ReferenceProblem | undefined {
  const code = error.errors.find((each) => each.field === 'rateCardReference')?.code;
  return code === undefined ? undefined : code === 'Required' ? 'required' : 'format';
}

function CorrectionForm({ visit, onDone }: { visit: Visit; onDone: () => void }) {
  const { t } = useTranslation(['orders', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const cards = useListRateCards({ status: 'active' });
  const [cardId, setCardId] = useState(visit.rateCard?.id ?? '');
  const [reference, setReference] = useState(visit.rateCard?.reference ?? '');
  const [referenceProblem, setReferenceProblem] = useState<ReferenceProblem | undefined>(undefined);
  const [reason, setReason] = useState('');
  const [missing, setMissing] = useState(false);
  const correct = useCorrectRateCard({
    mutation: {
      onSuccess: (corrected) => {
        queryClient.setQueryData(getGetVisitQueryKey(visit.id), corrected);
        onDone();
      },
      onError: (error) => {
        if (error instanceof ApiProblem) setReferenceProblem(referenceProblemOf(error));
      },
    },
  });
  if (cards.error !== null) return <ProblemAlert problem={cards.error} />;
  if (cards.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  const names = correct.error instanceof ApiProblem ? unpriced(correct.error, visit) : [];
  // A retired card can't be chosen again, so the form starts at the walk-in rate instead.
  const chosen = cards.data.items.some((card) => card.id === cardId) ? cardId : '';

  return (
    <form
      noValidate
      aria-label={t('rateCardCorrection.correct')}
      className="flex flex-col gap-4 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const typed = reason.trim();
        const asks = cards.data.items.find((card) => card.id === chosen)?.referenceLabel !== undefined;
        const unreferenced = asks && reference.trim() === '';
        setMissing(typed === '');
        setReferenceProblem(unreferenced ? 'required' : undefined);
        if (typed === '' || unreferenced) return;
        correct.mutate({
          visitId: visit.id,
          data: {
            reason: typed,
            ...(chosen === '' ? {} : { rateCardId: chosen }),
            ...(asks ? { rateCardReference: reference.trim() } : {}),
          },
          headers: { 'Idempotency-Key': newIdempotencyKey() },
        });
      }}
    >
      <p className="max-w-prose text-sm text-muted-foreground">{t('rateCardCorrection.intro')}</p>
      <RateCardFields
        cards={cards.data.items}
        cardId={chosen}
        reference={reference}
        problem={referenceProblem}
        onChange={(card, typedReference) => {
          setCardId(card);
          setReference(typedReference);
        }}
      />
      <Field
        id={`${id}-reason`}
        label={t('referrer.reason')}
        error={missing ? t('rateCardCorrection.reasonRequired') : undefined}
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
      {names.length > 0 ? (
        <Alert tone="danger">{t('rateCardCorrection.unpriced', { names: names.join(', ') })}</Alert>
      ) : correct.error === null || referenceProblem !== undefined ? null : (
        <ProblemAlert problem={correct.error} />
      )}
      <div className="flex gap-3">
        <Button type="submit" disabled={correct.isPending}>
          {correct.isPending ? t('referrer.saving') : t('referrer.save')}
        </Button>
        <Button variant="secondary" disabled={correct.isPending} onClick={onDone}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}
