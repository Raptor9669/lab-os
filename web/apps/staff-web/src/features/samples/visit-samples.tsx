import { newIdempotencyKey } from '@labos/api-client';
import {
  getListSpecimensQueryKey,
  type Specimen,
  type SpecimenList,
  useCreateSpecimens,
  useListSpecimens,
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
import { SamplePermissions } from './permissions';
import { SampleStatus } from './sample-status';

/**
 * The visit's samples, one per tube, or the way to make their labels. One idempotency key covers
 * the card, so a retry never makes them twice.
 */
export function VisitSamples({ visitId }: { visitId: string }) {
  const { t } = useTranslation(['specimen', 'common']);
  const titleId = useId();
  const queryClient = useQueryClient();
  const canMake = useCan(SamplePermissions.makeLabels);
  const canCollect = useCan(SamplePermissions.collect);
  const [idempotencyKey] = useState(newIdempotencyKey);
  const [done, setDone] = useState<string>();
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
  const items = samples.data?.items ?? [];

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
        {samples.isError ? (
          <ProblemAlert problem={samples.error} onRetry={() => void samples.refetch()} />
        ) : samples.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : items.length > 0 ? (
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
          />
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
}

function SampleTable({ samples, onCollect, collecting }: SampleTableProps) {
  const { t } = useTranslation('specimen');
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('visitSamples.columns.tube')}</TableHeader>
          <TableHeader>{t('visitSamples.columns.sampleId')}</TableHeader>
          <TableHeader>{t('visitSamples.columns.tests')}</TableHeader>
          <TableHeader>{t('visitSamples.columns.status')}</TableHeader>
          {onCollect === undefined ? null : (
            <TableHeader>
              <span className="sr-only">{t('visitSamples.columns.actions')}</span>
            </TableHeader>
          )}
        </tr>
      </TableHead>
      <TableBody>
        {samples.map((sample) => (
          <TableRow key={sample.id}>
            <TableCell>{t(`tubes.${sample.tube}`)}</TableCell>
            <TableCell className="font-mono tabular-nums">{sample.sampleId}</TableCell>
            <TableCell>{sample.tests.map((test) => test.code).join(', ')}</TableCell>
            <TableCell>
              <SampleStatus status={sample.status} />
            </TableCell>
            {onCollect === undefined ? null : (
              <TableCell className="text-right">
                {sample.status === 'labelled' ? (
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
              </TableCell>
            )}
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}
