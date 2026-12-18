import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import type { Practitioner } from '@labos/api-client/identity';
import {
  getGetVisitQueryKey,
  type ReferringDoctor,
  useCorrectReferringDoctor,
  type Visit,
} from '@labos/api-client/orders';
import { formatDateTime } from '@labos/i18n';
import { Button, Field, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { PractitionerPermissions } from '../practitioners/permissions';
import { doctorName } from '../practitioners/practitioner-form';
import { ReferringDoctorPicker } from '../practitioners/referring-doctor-picker';
import { VisitPermissions } from './permissions';

/** The longest reason the server takes (contract: ReferrerCorrectionRequest). */
const REASON_LENGTH = 500;

/**
 * Who referred the patient, as corrected (ADR-074): each correction, with who was named before and
 * why, and, for the desk and the lab admin, correcting it again. A signed report shows a correction
 * only once a signatory amends it.
 */
export function ReferrerCorrections({ visit }: { visit: Visit }) {
  const { t } = useTranslation('orders');
  const headingId = useId();
  const mayCorrect = useCan(VisitPermissions.correct);
  const mayFindDoctors = useCan(PractitionerPermissions.view);
  const canCorrect = mayCorrect && mayFindDoctors;
  const [open, setOpen] = useState(false);
  const corrections = visit.referrerCorrections ?? [];
  if (!canCorrect && corrections.length === 0) return null;
  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-3">
      <h2 id={headingId} className="font-medium">
        {t('referrer.title')}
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
          {t('referrer.correct')}
        </Button>
      )}
    </section>
  );
}

function CorrectionList({ visit }: { visit: Visit }) {
  const { t } = useTranslation('orders');
  const clock = useLabClock();
  const corrections = visit.referrerCorrections ?? [];
  if (corrections.length === 0) return null;
  const named = (doctor: ReferringDoctor | undefined) =>
    doctor === undefined ? t('referrer.nobody') : doctorName(doctor);
  return (
    <ul className="flex flex-col gap-2">
      {corrections.map((correction) => (
        <li key={correction.id} className="flex flex-col gap-0.5">
          <span>{t('referrer.changed', { from: named(correction.previous), to: named(correction.corrected) })}</span>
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

function CorrectionForm({ visit, onDone }: { visit: Visit; onDone: () => void }) {
  const { t } = useTranslation(['orders', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [doctor, setDoctor] = useState<Practitioner | undefined>(undefined);
  const [reason, setReason] = useState('');
  const [missing, setMissing] = useState(false);
  const correct = useCorrectReferringDoctor({
    mutation: {
      onSuccess: (corrected) => {
        queryClient.setQueryData(getGetVisitQueryKey(visit.id), corrected);
        onDone();
      },
      onError: (error) => {
        if (error instanceof ApiProblem && error.errors.some((each) => each.field === 'reason')) setMissing(true);
      },
    },
  });
  const placed = correct.error instanceof ApiProblem && correct.error.errors.some((each) => each.field === 'reason');

  return (
    <form
      noValidate
      aria-label={t('referrer.correct')}
      className="flex flex-col gap-4 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const typed = reason.trim();
        setMissing(typed === '');
        if (typed === '') return;
        correct.mutate({
          visitId: visit.id,
          data: { referringPractitionerId: doctor?.id, reason: typed },
          headers: { 'Idempotency-Key': newIdempotencyKey() },
        });
      }}
    >
      <p className="max-w-prose text-sm text-muted-foreground">{t('referrer.intro')}</p>
      <ReferringDoctorPicker value={doctor} onChange={setDoctor} />
      <Field
        id={`${id}-reason`}
        label={t('referrer.reason')}
        error={missing ? t('referrer.reasonRequired') : undefined}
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
      {correct.error === null || placed ? null : <ProblemAlert problem={correct.error} />}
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
