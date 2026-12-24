import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import { useHandOverWaste, type WasteBag } from '@labos/api-client/statutory';
import { Button, Field, Input } from '@labos/ui';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useRememberedState } from '../../app/screen-memory';
import { kilogramsOf } from './weight';

/** What must be filled in (contract: NewWasteHandover), each as long as it may be. */
const REQUIRED = { facility: 200, vehicle: 20, collector: 100 } as const;
type RequiredField = keyof typeof REQUIRED;
const MAX_RECEIPT = 60;

interface HandoverFormProps {
  siteId: string;
  /** The bags chosen to leave. */
  bags: WasteBag[];
  onDone: (facility: string) => void;
  /** A chosen bag is no longer waiting, so the list should be read again. */
  onStale: () => void;
}

/** The bags chosen, handed to the treatment facility's vehicle together (REQ-STAT-002). */
export function HandoverForm({ siteId, bags, onDone, onStale }: HandoverFormProps) {
  const { t } = useTranslation('statutory');
  const id = useId();
  // The same facility comes every day or two.
  const [facility, setFacility] = useRememberedState('statutory.waste.facility', '');
  const [rest, setRest] = useState({ vehicle: '', collector: '', receipt: '' });
  const [key, setKey] = useState(newIdempotencyKey);
  const [checked, setChecked] = useState(false);
  const values = { facility: facility.trim(), vehicle: rest.vehicle.trim(), collector: rest.collector.trim() };
  const handOver = useHandOverWaste({
    mutation: {
      onSuccess: () => {
        setRest({ vehicle: '', collector: '', receipt: '' });
        setChecked(false);
        setKey(newIdempotencyKey());
        onDone(values.facility);
      },
      onError: (error) => {
        if (error instanceof ApiProblem && error.code === 'STATUTORY_WASTE_BAG_NOT_WAITING') onStale();
      },
    },
  });
  const field = (name: RequiredField, value: string, change: (value: string) => void, hint?: string) => (
    <Field
      id={`${id}-${name}`}
      label={t(`handover.${name}`)}
      hint={hint}
      error={checked && values[name] === '' ? t('handover.required') : undefined}
      required
    >
      {(control) => (
        <Input
          {...control}
          value={value}
          maxLength={REQUIRED[name]}
          onChange={(event) => {
            change(event.target.value);
          }}
        />
      )}
    </Field>
  );

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4 border-t border-border pt-4"
      onSubmit={(event) => {
        event.preventDefault();
        setChecked(true);
        if (bags.length === 0 || Object.values(values).includes('')) return;
        const receipt = rest.receipt.trim();
        handOver.mutate({
          data: {
            siteId,
            bagIds: bags.map((bag) => bag.id),
            facility: values.facility,
            vehicleNumber: values.vehicle,
            collectorName: values.collector,
            ...(receipt === '' ? {} : { receiptNumber: receipt }),
          },
          headers: { 'Idempotency-Key': key },
        });
      }}
    >
      <h3 id={`${id}-title`} className="font-medium">
        {t('handover.title')}
      </h3>
      {handOver.error === null ? null : <ProblemAlert problem={handOver.error} />}
      <p role="status" className={checked && bags.length === 0 ? 'text-destructive' : 'text-muted-foreground'}>
        {bags.length === 0
          ? t('handover.noneChosen')
          : t('bags.chosen', {
              count: bags.length,
              kg: kilogramsOf(bags.reduce((sum, bag) => sum + bag.weightGrams, 0)),
            })}
      </p>
      <div className="grid gap-4 sm:grid-cols-2">
        {field('facility', facility, setFacility)}
        {field('vehicle', rest.vehicle, (vehicle) => {
          setRest({ ...rest, vehicle });
        })}
        {field(
          'collector',
          rest.collector,
          (collector) => {
            setRest({ ...rest, collector });
          },
          t('handover.collectorHint'),
        )}
        <Field id={`${id}-receipt`} label={t('handover.receipt')}>
          {(control) => (
            <Input
              {...control}
              value={rest.receipt}
              maxLength={MAX_RECEIPT}
              onChange={(event) => {
                setRest({ ...rest, receipt: event.target.value });
              }}
            />
          )}
        </Field>
      </div>
      <Button type="submit" className="w-fit" disabled={handOver.isPending}>
        {handOver.isPending ? t('handover.saving') : t('handover.submit')}
      </Button>
    </form>
  );
}
