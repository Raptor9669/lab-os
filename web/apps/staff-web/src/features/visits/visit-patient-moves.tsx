import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import type { PatientSummary } from '@labos/api-client/identity';
import { getGetVisitQueryKey, useMoveVisit, type Visit } from '@labos/api-client/orders';
import { formatDateTime } from '@labos/i18n';
import { Alert, Button, Field, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { PatientFinder } from '../patients/patient-finder';
import { PatientPermissions } from '../patients/permissions';
import { VisitPermissions } from './permissions';

/** The longest reason the server takes (contract: VisitMoveRequest). */
const REASON_LENGTH = 500;

/**
 * A visit made on the wrong patient (ADR-141): the moves it has made, each with why, and, for the lab
 * admin and signatories, moving it to the right one. A bill or a signed report in the wrong name is
 * settled first, and the server says which.
 */
export function VisitPatientMoves({ visit }: { visit: Visit }) {
  const { t } = useTranslation(['orders', 'common']);
  const headingId = useId();
  const mayMove = useCan(VisitPermissions.move);
  const mayFindPatients = useCan(PatientPermissions.view);
  const canMove = mayMove && mayFindPatients;
  const [open, setOpen] = useState(false);
  const moves = visit.patientMoves ?? [];
  if (!canMove && moves.length === 0) return null;
  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-3">
      <h2 id={headingId} className="font-medium">
        {t('move.title')}
      </h2>
      <MoveList visit={visit} />
      {!canMove ? null : open ? (
        <Move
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
          {t('move.start')}
        </Button>
      )}
    </section>
  );
}

function MoveList({ visit }: { visit: Visit }) {
  const { t } = useTranslation('orders');
  const clock = useLabClock();
  const moves = visit.patientMoves ?? [];
  if (moves.length === 0) return null;
  return (
    <ul className="flex flex-col gap-2">
      {moves.map((move) => (
        <li key={move.movedAt} className="flex flex-col gap-0.5">
          <span>{t('move.moved', { number: move.fromPatientNumber })}</span>
          <span className="text-sm text-muted-foreground">
            {t('move.because', {
              reason: move.reason,
              at: formatDateTime(move.movedAt, clock),
              by: move.movedBy ?? t('move.someone'),
            })}
          </span>
        </li>
      ))}
    </ul>
  );
}

function Move({ visit, onDone }: { visit: Visit; onDone: () => void }) {
  const { t } = useTranslation(['orders', 'common']);
  const [patient, setPatient] = useState<PatientSummary | undefined>(undefined);
  return (
    <div className="flex flex-col gap-4 rounded-md border border-border p-4">
      <p className="max-w-prose text-sm text-muted-foreground">{t('move.intro')}</p>
      <PatientFinder
        label={t('move.find')}
        noneFound={t('move.noneFound')}
        exclude={visit.patient.id}
        chosen={patient?.id}
        onChoose={setPatient}
      />
      {patient === undefined ? (
        <Button variant="secondary" className="w-fit" onClick={onDone}>
          {t('common:actions.cancel')}
        </Button>
      ) : (
        <MoveForm key={patient.id} visit={visit} patient={patient} onDone={onDone} />
      )}
    </div>
  );
}

function MoveForm({ visit, patient, onDone }: { visit: Visit; patient: PatientSummary; onDone: () => void }) {
  const { t } = useTranslation(['orders', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [reason, setReason] = useState('');
  const [missing, setMissing] = useState(false);
  const [idempotencyKey] = useState(newIdempotencyKey);
  const move = useMoveVisit({
    mutation: {
      onSuccess: (moved) => {
        queryClient.setQueryData(getGetVisitQueryKey(visit.id), moved);
        // The visit's samples, results, report and money, and both patients' lists, read differently now.
        void queryClient.invalidateQueries();
        onDone();
      },
      onError: (error) => {
        if (error instanceof ApiProblem && error.errors.some((each) => each.field === 'reason')) setMissing(true);
      },
    },
  });
  const placed = move.error instanceof ApiProblem && move.error.errors.some((each) => each.field === 'reason');

  return (
    <form
      noValidate
      aria-label={t('move.start')}
      className="flex flex-col gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        const typed = reason.trim();
        setMissing(typed === '');
        if (typed === '') return;
        move.mutate({
          visitId: visit.id,
          data: { patientId: patient.id, reason: typed },
          headers: { 'Idempotency-Key': idempotencyKey },
        });
      }}
    >
      <Alert tone="warning">
        {t('move.warning', {
          visit: visit.number,
          from: `${visit.patient.fullName} (${visit.patient.number})`,
          to: `${patient.fullName} (${patient.patientNumber})`,
        })}
      </Alert>
      <Field
        id={`${id}-reason`}
        label={t('move.reason')}
        error={missing ? t('move.reasonRequired') : undefined}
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
      {move.error === null || placed ? null : <ProblemAlert problem={move.error} />}
      <div className="flex gap-3">
        <Button type="submit" variant="danger" disabled={move.isPending}>
          {move.isPending ? t('move.submitting') : t('move.submit')}
        </Button>
        <Button variant="secondary" disabled={move.isPending} onClick={onDone}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}
