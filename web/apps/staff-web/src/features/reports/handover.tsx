import {
  getListDeliveriesQueryKey,
  getListHandoversQueryKey,
  type Handover,
  HandoverCause,
  HandoverRecordHow,
  useRecordHandover,
} from '@labos/api-client/reporting';
import { Alert, Badge, Button, ChoiceGroup, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

const MAX_NOTE = 500;

/** Why the person hasn't got the report, and what is new about it when they may have an earlier one. */
export function HandoverReason({ handover }: { handover: Handover }) {
  const { t } = useTranslation('reporting');
  return (
    <span className="flex flex-col items-start gap-1">
      {handover.cause === HandoverCause.signed ? null : (
        <Badge tone={handover.cause === HandoverCause.final ? 'info' : 'danger'}>
          {t(`handover.causes.${handover.cause}`)}
        </Badge>
      )}
      <span>{t(`handover.waitingFor.${handover.waitingFor}`)}</span>
    </span>
  );
}

/**
 * Records that the person has the report on paper, or was told, such as by phone. A voided report is only
 * ever told: there is nothing to give.
 */
export function RecordHandover({ handover }: { handover: Handover }) {
  const { t } = useTranslation(['reporting', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const voided = handover.cause === HandoverCause.voided;
  const [recording, setRecording] = useState(false);
  const [how, setHow] = useState<HandoverRecordHow | undefined>(voided ? HandoverRecordHow.told : undefined);
  const [note, setNote] = useState('');
  const [missing, setMissing] = useState(false);
  const record = useRecordHandover({
    mutation: {
      onSuccess: () => {
        void queryClient.invalidateQueries({ queryKey: getListHandoversQueryKey() });
        void queryClient.invalidateQueries({ queryKey: getListDeliveriesQueryKey(handover.visitId) });
      },
    },
  });
  if (!recording)
    return (
      <Button
        variant="secondary"
        size="sm"
        onClick={() => {
          setRecording(true);
        }}
      >
        {t(voided ? 'handover.record.openVoided' : 'handover.record.open')}
      </Button>
    );
  return (
    <form
      noValidate
      className="flex max-w-md flex-col gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        const said = note.trim();
        const incomplete = how === HandoverRecordHow.told && said === '';
        setMissing(incomplete);
        if (how === undefined || incomplete) return;
        record.mutate({ handoverId: handover.id, data: { how, ...(said === '' ? {} : { note: said }) } });
      }}
    >
      {voided ? null : (
        <ChoiceGroup
          name={`${id}-how`}
          legend={t('handover.record.how')}
          choices={Object.values(HandoverRecordHow).map((value) => ({ value, label: t(`handover.record.${value}`) }))}
          value={how}
          onChange={setHow}
        />
      )}
      <Field
        id={`${id}-note`}
        label={t(how === HandoverRecordHow.told ? 'handover.record.toldNote' : 'handover.record.note')}
        error={missing ? t('handover.record.noteMissing') : undefined}
        required={how === HandoverRecordHow.told}
      >
        {(control) => (
          <Input
            {...control}
            maxLength={MAX_NOTE}
            value={note}
            onChange={(event) => {
              setNote(event.target.value);
            }}
          />
        )}
      </Field>
      {record.error === null ? null : <ProblemAlert problem={record.error} />}
      <span className="flex flex-wrap gap-2">
        <Button type="submit" size="sm" disabled={record.isPending || how === undefined}>
          {t('handover.record.save')}
        </Button>
        <Button
          type="button"
          variant="ghost"
          size="sm"
          onClick={() => {
            setRecording(false);
          }}
        >
          {t('common:actions.cancel')}
        </Button>
      </span>
    </form>
  );
}

/** Who still has to get a visit's report, above where the desk sends and prints it. */
export function VisitHandovers({ handovers }: { handovers: Handover[] }) {
  const { t } = useTranslation('reporting');
  return handovers.map((each) => (
    <Alert key={each.id} tone={each.waitingFor === 'sending' ? 'info' : 'warning'}>
      <span className="flex flex-col items-start gap-2">
        <span className="font-medium">
          {each.doctorName === undefined
            ? t('handover.visit.patient', { name: each.patientName, number: each.versionNumber })
            : t('handover.visit.doctor', { name: each.doctorName, number: each.versionNumber })}
        </span>
        <HandoverReason handover={each} />
        <RecordHandover handover={each} />
      </span>
    </Alert>
  ));
}
