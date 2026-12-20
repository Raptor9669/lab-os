import { RejectionReason, type Specimen, useRejectSpecimen } from '@labos/api-client/specimen';
import { Alert, Button, ChoiceGroup, Field, Textarea } from '@labos/ui';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** The reasons of plan §3.3, in the order the bench meets them. */
const REASONS = Object.values(RejectionReason);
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
 */
export function RejectSampleForm({ sample, onRejected, onCancel }: RejectSampleFormProps) {
  const { t } = useTranslation('specimen');
  const id = useId();
  const reasonInput = useRef<HTMLInputElement>(null);
  const [reason, setReason] = useState<RejectionReason>();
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
        {t('reject.title', { sampleId: sample.sampleId })}
      </h3>
      {sample.status === 'accepted' ? <Alert tone="warning">{t('reject.accepted')}</Alert> : null}
      {reject.error === null ? null : <ProblemAlert problem={reject.error} />}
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
          {reject.isPending ? t('reject.submitting') : t('reject.submit')}
        </Button>
        <Button variant="secondary" disabled={reject.isPending} onClick={onCancel}>
          {t('reject.cancel')}
        </Button>
      </div>
    </form>
  );
}
