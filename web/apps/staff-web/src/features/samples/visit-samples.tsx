import { newIdempotencyKey } from '@labos/api-client';
import { useOutcome } from '@labos/api-client/outcomes';
import {
  getListSpecimensQueryKey,
  type Specimen,
  type SpecimenList,
  useCreateSpecimens,
  useListSpecimens,
  useRecollectSpecimen,
  useRecordCollection,
} from '@labos/api-client/specimen';
import {
  Alert,
  Button,
  Card,
  CardContent,
  CardHeader,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { LabelPrinter, useCanPrintLabels, useLabelPrinting } from './label-printing';
import { BackEnterSamples } from './back-enter-samples';
import { SamplePermissions } from './permissions';
import { SampleNote } from './sample-note';
import { SampleStatus } from './sample-status';
import { useTubeName } from './tube-name';

/**
 * The visit's samples, one per tube, or the way to make their labels, and then to print them at the
 * visit's site. One idempotency key covers making them, so a retry never makes them twice. A
 * rejected sample is recollected here under a new sample ID, whose label then prints like any other.
 * A visit back-entered after an outage takes its tubes' pre-printed downtime labels instead (ADR-092).
 */
export function VisitSamples({
  visitId,
  siteId,
  backEntered,
}: {
  visitId: string;
  siteId: string;
  backEntered: boolean;
}) {
  const { t } = useTranslation(['specimen', 'common']);
  const titleId = useId();
  const queryClient = useQueryClient();
  const canMake = useCan(SamplePermissions.makeLabels);
  const canCollect = useCan(SamplePermissions.collect);
  const canBackEnter = useCan(SamplePermissions.backEnter);
  const canPrint = useCanPrintLabels();
  const [idempotencyKey] = useState(newIdempotencyKey);
  const [done, setDone] = useOutcome();
  const listKey = getListSpecimensQueryKey({ visitId });
  const samples = useListSpecimens({ visitId });
  const make = useCreateSpecimens({
    mutation: {
      onSuccess: (made) => {
        queryClient.setQueryData(listKey, made);
        setDone(t('visitSamples.made', { count: made.items.length }));
      },
    },
  });
  const collect = useRecordCollection({
    mutation: {
      onSuccess: (collected) => {
        queryClient.setQueryData<SpecimenList>(listKey, (list) =>
          list === undefined
            ? list
            : { items: list.items.map((each) => (each.id === collected.id ? collected : each)) },
        );
        setDone(t('visitSamples.collected', { sampleId: collected.sampleId }));
      },
    },
  });
  const recollect = useRecollectSpecimen({
    mutation: {
      onSuccess: (recollected) => {
        void queryClient.invalidateQueries({ queryKey: listKey });
        setDone(
          t('visitSamples.recollected', {
            sampleId: recollected.sampleId,
            rejected: recollected.recollectionOf?.sampleId ?? '',
          }),
        );
      },
    },
  });
  const items = samples.data?.items ?? [];
  const printing = useLabelPrinting(visitId, siteId, canPrint && items.length > 0);
  const reprint = canPrint && printing.chosen !== undefined;

  return (
    <Card aria-labelledby={titleId} className="max-w-4xl print:hidden">
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('visitSamples.title')}
        </h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {collect.error === null ? null : <ProblemAlert problem={collect.error} />}
        {recollect.error === null ? null : <ProblemAlert problem={recollect.error} />}
        {samples.isError ? (
          <ProblemAlert problem={samples.error} onRetry={() => void samples.refetch()} />
        ) : samples.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : items.length > 0 ? (
          <>
            {canPrint ? <LabelPrinter printing={printing} /> : null}
            <SampleTable
              samples={items}
              onCollect={
                canCollect
                  ? (sample) => {
                      setDone(undefined);
                      collect.mutate({ specimenId: sample.id });
                    }
                  : undefined
              }
              collecting={collect.isPending ? collect.variables.specimenId : undefined}
              onRecollect={
                canMake
                  ? (sample) => {
                      setDone(undefined);
                      recollect.mutate({ specimenId: sample.id });
                    }
                  : undefined
              }
              recollecting={recollect.isPending}
              onReprint={
                reprint
                  ? (sample) => {
                      printing.print([sample.id]);
                    }
                  : undefined
              }
              printing={printing.sending}
            />
          </>
        ) : backEntered ? (
          canBackEnter ? (
            <BackEnterSamples
              visitId={visitId}
              onEntered={(entered) => {
                queryClient.setQueryData(listKey, entered);
                setDone(t('backEntry.entered', { count: entered.items.length }));
              }}
            />
          ) : (
            <p className="text-muted-foreground">{t('backEntry.none')}</p>
          )
        ) : (
          <>
            {make.error === null ? null : <ProblemAlert problem={make.error} />}
            {canMake ? (
              <Button
                className="w-fit"
                disabled={make.isPending}
                onClick={() => {
                  make.mutate({ data: { visitId }, headers: { 'Idempotency-Key': idempotencyKey } });
                }}
              >
                {make.isPending ? t('visitSamples.making') : t('visitSamples.make')}
              </Button>
            ) : (
              <p className="text-muted-foreground">{t('visitSamples.none')}</p>
            )}
          </>
        )}
      </CardContent>
    </Card>
  );
}

interface SampleTableProps {
  samples: Specimen[];
  /** Records a labelled sample's collection; absent for staff who don't collect. */
  onCollect: ((sample: Specimen) => void) | undefined;
  /** The sample whose collection is being recorded. */
  collecting: string | undefined;
  /** Labels a new sample for a rejected one; absent for staff who don't make labels. */
  onRecollect: ((sample: Specimen) => void) | undefined;
  /** Whether a recollection is being made. */
  recollecting: boolean;
  /** Prints a sample's label again, such as when it jammed; absent for staff who can't print here. */
  onReprint: ((sample: Specimen) => void) | undefined;
  /** Whether a print is being sent. */
  printing: boolean;
}

function SampleTable({
  samples,
  onCollect,
  collecting,
  onRecollect,
  recollecting,
  onReprint,
  printing,
}: SampleTableProps) {
  const { t } = useTranslation('specimen');
  const tubeName = useTubeName();
  const actions = onCollect !== undefined || onReprint !== undefined || onRecollect !== undefined;
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('visitSamples.columns.tube')}</TableHeader>
          <TableHeader>{t('visitSamples.columns.sampleId')}</TableHeader>
          <TableHeader>{t('visitSamples.columns.tests')}</TableHeader>
          <TableHeader>{t('visitSamples.columns.status')}</TableHeader>
          {!actions ? null : (
            <TableHeader>
              <span className="sr-only">{t('visitSamples.columns.actions')}</span>
            </TableHeader>
          )}
        </tr>
      </TableHead>
      <TableBody>
        {samples.map((sample) => (
          <TableRow key={sample.id}>
            <TableCell>{tubeName(sample)}</TableCell>
            <TableCell className="font-mono tabular-nums">{sample.sampleId}</TableCell>
            <TableCell>{sample.tests.map((test) => test.code).join(', ')}</TableCell>
            <TableCell>
              <SampleStatus status={sample.status} /> <SampleNote sample={sample} />
            </TableCell>
            {!actions ? null : (
              <TableCell>
                <div className="flex justify-end gap-2">
                  {onRecollect !== undefined && sample.rejection?.recollection.status === 'open' ? (
                    <Button
                      variant="secondary"
                      size="sm"
                      disabled={recollecting}
                      aria-label={t('visitSamples.recollectLabel', { sampleId: sample.sampleId })}
                      onClick={() => {
                        onRecollect(sample);
                      }}
                    >
                      {t('visitSamples.recollect')}
                    </Button>
                  ) : null}
                  {onReprint === undefined || sample.status === 'rejected' ? null : (
                    <Button
                      variant="ghost"
                      size="sm"
                      disabled={printing}
                      aria-label={t('visitSamples.print.reprintLabel', { sampleId: sample.sampleId })}
                      onClick={() => {
                        onReprint(sample);
                      }}
                    >
                      {t('visitSamples.print.reprint')}
                    </Button>
                  )}
                  {onCollect !== undefined && sample.status === 'labelled' ? (
                    <Button
                      variant="secondary"
                      size="sm"
                      disabled={collecting !== undefined}
                      aria-label={t('visitSamples.collectLabel', { sampleId: sample.sampleId })}
                      onClick={() => {
                        onCollect(sample);
                      }}
                    >
                      {t('visitSamples.collect')}
                    </Button>
                  ) : null}
                </div>
              </TableCell>
            )}
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}
