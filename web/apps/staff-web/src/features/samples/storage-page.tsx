import type { ApiProblem } from '@labos/api-client';
import {
  getGetRackQueryKey,
  getListRacksQueryKey,
  listSpecimens,
  type Specimen,
  storeSpecimen,
  useListRacks,
} from '@labos/api-client/specimen';
import { Alert, Button, Card, CardContent, CardHeader, Field, Input, Select } from '@labos/ui';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { SAMPLES_FEATURE, SamplePermissions } from './permissions';
import { RackGrid } from './rack-grid';
import { readyForNextScan } from './scan-field';

/** A sample ID as a scanner or a person types it: 10 digits; the server checks the last one. */
const SAMPLE_ID = /^[0-9]{10}$/;

export function StoragePage() {
  const { t } = useTranslation('specimen');
  useDocumentTitle(t('storage.title'));
  return (
    <ScreenAccess feature={SAMPLES_FEATURE} permission={SamplePermissions.store}>
      <Storage />
    </ScreenAccess>
  );
}

interface Stored {
  kind: 'stored';
  sample: Specimen;
}

/**
 * The bench's storage (ADR-064): with a rack chosen, each sample ID scanned is stored at the
 * position typed, or the rack's next free one. The field keeps the focus, so the next scan follows.
 */
function Storage() {
  const { t } = useTranslation(['specimen', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const input = useRef<HTMLInputElement>(null);
  const racks = useListRacks();
  const [chosen, setChosen] = useState('');
  const [typed, setTyped] = useState('');
  const [position, setPosition] = useState('');
  const [invalid, setInvalid] = useState(false);
  const [outcome, setOutcome] = useState<{ tone: 'success' | 'warning'; text: string }>();
  const inUse = racks.data?.items ?? [];
  const rackId = chosen === '' ? (inUse[0]?.id ?? '') : chosen;

  const store = useMutation<Stored | { kind: 'notFound'; sampleId: string }, ApiProblem, string>({
    mutationFn: async (sampleId) => {
      const sample = (await listSpecimens({ sampleId })).items[0];
      if (sample === undefined) return { kind: 'notFound', sampleId };
      const wanted = position.trim();
      return {
        kind: 'stored',
        sample: await storeSpecimen(sample.id, { rackId, ...(wanted === '' ? {} : { position: wanted }) }),
      };
    },
    onSuccess: (result) => {
      setTyped('');
      if (result.kind === 'notFound') {
        setOutcome({ tone: 'warning', text: t('storage.notFound', { sampleId: result.sampleId }) });
        return;
      }
      setPosition('');
      const { storage, sampleId } = result.sample;
      setOutcome({
        tone: 'success',
        text: t('storage.stored', { sampleId, rack: storage?.rack.name ?? '', position: storage?.position ?? '' }),
      });
      void queryClient.invalidateQueries({ queryKey: getGetRackQueryKey(rackId) });
      void queryClient.invalidateQueries({ queryKey: getListRacksQueryKey() });
    },
    onSettled: () => {
      readyForNextScan(input.current);
    },
  });

  // The screen is for scanning: the field is ready for the first scan as it opens.
  useEffect(() => {
    input.current?.focus();
  }, []);

  return (
    <div className="flex max-w-5xl flex-col gap-6">
      <Card>
        <CardHeader className="flex flex-col gap-2">
          <h1 className="text-xl font-semibold">{t('storage.title')}</h1>
          <p className="max-w-prose text-muted-foreground">{t('storage.intro')}</p>
        </CardHeader>
        <CardContent className="flex flex-col gap-4">
          {racks.isError ? <ProblemAlert problem={racks.error} onRetry={() => void racks.refetch()} /> : null}
          {racks.isSuccess && inUse.length === 0 ? <Alert tone="info">{t('storage.noRacks')}</Alert> : null}
          <form
            noValidate
            className="flex flex-wrap items-end gap-3"
            onSubmit={(event) => {
              event.preventDefault();
              const sampleId = typed.trim();
              if (!SAMPLE_ID.test(sampleId)) {
                setInvalid(true);
                readyForNextScan(input.current);
                return;
              }
              setInvalid(false);
              setOutcome(undefined);
              store.mutate(sampleId);
            }}
          >
            <Field id={`${id}-rack`} label={t('storage.rack')} className="w-80">
              {(control) => (
                <Select
                  {...control}
                  value={rackId}
                  disabled={inUse.length === 0}
                  onChange={(event) => {
                    setChosen(event.target.value);
                  }}
                >
                  {inUse.map((rack) => (
                    <option key={rack.id} value={rack.id}>
                      {t('storage.rackChoice', {
                        name: rack.name,
                        site: rack.siteName,
                        occupied: rack.occupied,
                        size: rack.rows * rack.columns,
                      })}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
            <Field
              id={`${id}-sample-id`}
              label={t('storage.sampleId')}
              hint={t('storage.sampleIdHint')}
              error={invalid ? t('validation.sampleIdFormat') : undefined}
              required
            >
              {(control) => (
                <Input
                  {...control}
                  ref={input}
                  value={typed}
                  inputMode="numeric"
                  autoComplete="off"
                  maxLength={12}
                  className="max-w-48 font-mono tabular-nums"
                  onChange={(event) => {
                    setTyped(event.target.value);
                  }}
                />
              )}
            </Field>
            <Field id={`${id}-position`} label={t('storage.position')} hint={t('storage.positionHint')}>
              {(control) => (
                <Input
                  {...control}
                  value={position}
                  autoComplete="off"
                  maxLength={3}
                  className="max-w-24 font-mono uppercase"
                  onChange={(event) => {
                    setPosition(event.target.value);
                  }}
                />
              )}
            </Field>
            <Button type="submit" disabled={store.isPending || rackId === ''}>
              {store.isPending ? t('storage.submitting') : t('storage.submit')}
            </Button>
          </form>
          {outcome === undefined ? null : <Alert tone={outcome.tone}>{outcome.text}</Alert>}
          {store.error === null ? null : <ProblemAlert problem={store.error} />}
        </CardContent>
      </Card>
      {rackId === '' ? null : (
        <Card>
          <CardContent className="pt-6">
            <RackGrid rackId={rackId} />
          </CardContent>
        </Card>
      )}
    </div>
  );
}
