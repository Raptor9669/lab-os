import { SampleRemark, type Specimen, useRecordAcceptance } from '@labos/api-client/specimen';
import { Button } from '@labos/ui';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

const REMARKS = Object.values(SampleRemark);

interface AcceptWithRemarksFormProps {
  sample: Specimen;
  onAccepted: (sample: Specimen) => void;
  onCancel: () => void;
}

/** Accepts a poor sample that can still be tested, saying what is wrong with it (ADR-145). */
export function AcceptWithRemarksForm({ sample, onAccepted, onCancel }: AcceptWithRemarksFormProps) {
  const { t } = useTranslation('specimen');
  const id = useId();
  const first = useRef<HTMLInputElement>(null);
  const [remarks, setRemarks] = useState<readonly SampleRemark[]>([]);
  const [missing, setMissing] = useState(false);
  const accept = useRecordAcceptance({ mutation: { onSuccess: onAccepted } });

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        if (remarks.length === 0) {
          setMissing(true);
          first.current?.focus();
          return;
        }
        accept.mutate({ specimenId: sample.id, data: { remarks: [...remarks] } });
      }}
    >
      <h3 id={`${id}-title`} className="font-medium">
        {t('remarks.title', { sampleId: sample.sampleId })}
      </h3>
      <p className="max-w-prose text-muted-foreground">{t('remarks.intro')}</p>
      {accept.error === null ? null : <ProblemAlert problem={accept.error} />}
      <fieldset className="flex flex-col gap-2" aria-describedby={missing ? `${id}-error` : undefined}>
        <legend className="mb-2 text-sm font-medium">{t('remarks.choose')}</legend>
        {REMARKS.map((remark, index) => (
          <label key={remark} className="flex items-center gap-2">
            <input
              ref={index === 0 ? first : undefined}
              type="checkbox"
              className="size-4 accent-primary"
              checked={remarks.includes(remark)}
              onChange={(event) => {
                setMissing(false);
                setRemarks((chosen) =>
                  event.target.checked ? [...chosen, remark] : chosen.filter((each) => each !== remark),
                );
              }}
            />
            {t(`remarks.${remark}`)}
          </label>
        ))}
        {missing ? (
          <p id={`${id}-error`} role="alert" className="text-sm text-danger">
            {t('remarks.required')}
          </p>
        ) : null}
      </fieldset>
      <div className="flex gap-2">
        <Button type="submit" disabled={accept.isPending}>
          {accept.isPending ? t('remarks.submitting') : t('remarks.submit')}
        </Button>
        <Button variant="secondary" disabled={accept.isPending} onClick={onCancel}>
          {t('remarks.cancel')}
        </Button>
      </div>
    </form>
  );
}
