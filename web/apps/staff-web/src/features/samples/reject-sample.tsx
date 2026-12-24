import { RejectionReason, type Specimen, useRejectSpecimen } from '@labos/api-client/specimen';
import { Alert, Button, ChoiceGroup, Field, Textarea } from '@labos/ui';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** The reasons of plan §3.3, in the order the bench meets them. */
const REASONS = Object.values(RejectionReason);
/** The statuses of a sample the lab hasn't received, which can only be lost or broken (ADR-145). */
const BEFORE_RECEIPT: readonly Specimen['status'][] = ['collected', 'in-transit'];
/** As long as the server keeps a note. */
const NOTE_MAX = 500;

interface RejectSampleFormProps {
  sample: Specimen;
  onRejected: (sample: Specimen) => void;
  onCancel: () => void;
}

/**
 * Rejects a received sample for a coded reason, with an optional note of what the bench saw (ADR-063);
 * or an accepted one, whose recorded values are then set aside (ADR-102), which the form says first.
 * A sample the lab never received is recorded as lost or broken, the only reason it can have.
 */
export function RejectSampleForm({ sample, onRejected, onCancel }: RejectSampleFormProps) {
  const { t } = useTranslation('specimen');
  const id = useId();
  const reasonInput = useRef<HTMLInputElement>(null);
  const unreceived = BEFORE_RECEIPT.includes(sample.status);
  const [reason, setReason] = useState<RejectionReason | undefined>(unreceived ? 'lost' : undefined);
  const [note, setNote] = useState('');
  const [missing, setMissing] = useState(false);
  const reject = useRejectSpecimen({ mutation: { onSuccess: onRejected } });

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        if (reason === undefined) {
          setMissing(true);
          reasonInput.current?.focus();
          return;
        }
        const written = note.trim();
        reject.mutate({ specimenId: sample.id, data: { reason, ...(written === '' ? {} : { note: written }) } });
      }}
    >
      <h3 id={`${id}-title`} className="font-medium">
        {t(unreceived ? 'reject.lostTitle' : 'reject.title', { sampleId: sample.sampleId })}
      </h3>
      {sample.status === 'accepted' || sample.status === 'stored' ? (
        <Alert tone="warning">{t('reject.accepted')}</Alert>
      ) : null}
      {unreceived ? <p className="text-muted-foreground">{t('reject.lostIntro')}</p> : null}
      {sample.aliquots.length === 0 ? null : (
        <Alert tone="warning">
          {t('reject.aliquots', { sampleIds: sample.aliquots.map((each) => each.sampleId).join(', ') })}
        </Alert>
      )}
      {reject.error === null ? null : <ProblemAlert problem={reject.error} />}
      {unreceived ? null : (
        <ChoiceGroup<RejectionReason>
          name={`${id}-reason`}
          legend={t('reject.reason')}
          choices={REASONS.map((value) => ({ value, label: t(`reasons.${value}`) }))}
          value={reason}
          onChange={(chosen) => {
            setReason(chosen);
            setMissing(false);
          }}
          error={missing ? t('reject.reasonRequired') : undefined}
          inputRef={reasonInput}
          required
        />
      )}
      <Field id={`${id}-note`} label={t('reject.note')} hint={t('reject.noteHint')}>
        {(control) => (
          <Textarea
            {...control}
            value={note}
            rows={2}
            maxLength={NOTE_MAX}
            className="max-w-xl"
            onChange={(event) => {
              setNote(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="flex gap-2">
        <Button type="submit" variant="danger" disabled={reject.isPending}>
          {reject.isPending ? t('reject.submitting') : t(unreceived ? 'reject.lostSubmit' : 'reject.submit')}
        </Button>
        <Button variant="secondary" disabled={reject.isPending} onClick={onCancel}>
          {t('reject.cancel')}
        </Button>
      </div>
    </form>
  );
}
