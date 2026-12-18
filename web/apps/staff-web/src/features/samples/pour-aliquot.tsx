import { type ApiProblem, newIdempotencyKey } from '@labos/api-client';
import { PrinterKind, useListPrinters } from '@labos/api-client/connect';
import { createAliquot, getSpecimen, type PouredAliquot, type Specimen } from '@labos/api-client/specimen';
import { Alert, Button, Field, Select } from '@labos/ui';
import { useMutation } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useRememberedState } from '../../app/screen-memory';
import { useCan, useIncludes } from '../../app/session';
import { ConnectPermissions, DEVICES_FEATURE } from '../lab-connect/permissions';

/** An aliquot as poured, and its first sample as it now is, without the tests it gave. */
export interface Poured {
  poured: PouredAliquot;
  sample: Specimen;
}

interface PourAliquotFormProps {
  sample: Specimen;
  onPoured: (poured: Poured) => void;
  onCancel: () => void;
}

/**
 * Pours an aliquot from an accepted sample for the tests chosen, which move to it (ADR-065), and
 * prints its label on a printer at the sample's site, where the plan has Lab Connect.
 */
export function PourAliquotForm({ sample, onPoured, onCancel }: PourAliquotFormProps) {
  const { t } = useTranslation(['specimen', 'common']);
  const id = useId();
  const devicesIncluded = useIncludes(DEVICES_FEATURE);
  const seesPrinters = useCan(ConnectPermissions.viewPrinters);
  const canPrint = devicesIncluded && seesPrinters;
  const printers = useListPrinters(
    { siteId: sample.siteId, kind: PrinterKind.label },
    { query: { enabled: canPrint } },
  );
  // The printer remembered for the site's labels, which the visit's label printing shares.
  const [preferred, prefer] = useRememberedState<string | undefined>(
    `specimen.labelPrinter.${sample.siteId}`,
    undefined,
  );
  const available = printers.data?.items ?? [];
  const printer =
    available.find((each) => each.id === preferred) ?? available.find((each) => each.online) ?? available[0];
  const [chosen, setChosen] = useState<string[]>([]);
  const [missing, setMissing] = useState(false);
  // One key for this aliquot, so a retry never pours a second.
  const [key] = useState(newIdempotencyKey);
  const pour = useMutation<Poured, ApiProblem, string[]>({
    mutationFn: async (orderItemIds) => {
      const poured = await createAliquot(
        sample.id,
        { orderItemIds, ...(printer === undefined ? {} : { printerId: printer.id }) },
        { 'Idempotency-Key': key },
      );
      return { poured, sample: await getSpecimen(sample.id) };
    },
    onSuccess: onPoured,
  });

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        if (chosen.length === 0) {
          setMissing(true);
          return;
        }
        pour.mutate(chosen);
      }}
    >
      <h3 id={`${id}-title`} className="font-medium">
        {t('aliquot.title', { sampleId: sample.sampleId })}
      </h3>
      <p className="max-w-prose text-sm text-muted-foreground">{t('aliquot.intro')}</p>
      {pour.error === null ? null : <ProblemAlert problem={pour.error} />}
      <fieldset className="flex flex-col gap-2" aria-describedby={missing ? `${id}-missing` : undefined}>
        <legend className="mb-1 font-medium">{t('aliquot.tests')}</legend>
        {sample.tests.map((test) => (
          <label key={test.orderItemId} className="flex items-center gap-2">
            <input
              type="checkbox"
              className="size-5 shrink-0 accent-primary"
              checked={chosen.includes(test.orderItemId)}
              onChange={(event) => {
                setMissing(false);
                const ticked = event.target.checked;
                setChosen((list) =>
                  ticked ? [...list, test.orderItemId] : list.filter((each) => each !== test.orderItemId),
                );
              }}
            />
            {test.name}
          </label>
        ))}
        {missing ? (
          <p id={`${id}-missing`} className="text-sm text-danger">
            {t('aliquot.testsRequired')}
          </p>
        ) : null}
      </fieldset>
      {!canPrint ? null : printers.isError ? (
        <ProblemAlert problem={printers.error} onRetry={() => void printers.refetch()} />
      ) : printers.isPending ? (
        <p className="text-muted-foreground">{t('common:status.loading')}</p>
      ) : printer === undefined ? (
        <Alert tone="info">{t('aliquot.noPrinter')}</Alert>
      ) : (
        <Field id={`${id}-printer`} label={t('aliquot.printer')} className="w-72">
          {(control) => (
            <Select
              {...control}
              value={printer.id}
              onChange={(event) => {
                prefer(event.target.value);
              }}
            >
              {available.map((each) => (
                <option key={each.id} value={each.id}>
                  {each.online ? each.name : t('visitSamples.print.offline', { name: each.name })}
                </option>
              ))}
            </Select>
          )}
        </Field>
      )}
      <div className="flex gap-2">
        <Button type="submit" disabled={pour.isPending}>
          {pour.isPending ? t('aliquot.submitting') : t('aliquot.submit')}
        </Button>
        <Button variant="secondary" disabled={pour.isPending} onClick={onCancel}>
          {t('aliquot.cancel')}
        </Button>
      </div>
    </form>
  );
}
