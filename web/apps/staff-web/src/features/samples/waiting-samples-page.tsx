import { useOutcome } from '@labos/api-client/outcomes';
import {
  getListWaitingSpecimensQueryKey,
  type Specimen,
  useListWaitingSpecimens,
  WaitingStep,
} from '@labos/api-client/specimen';
import { formatDateTime } from '@labos/i18n';
import {
  Alert,
  Button,
  Card,
  CardContent,
  CardHeader,
  ChoiceGroup,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { MoreRows } from '../../app/more-rows';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useRememberedState } from '../../app/screen-memory';
import { useCan } from '../../app/session';
import { SiteSelect } from '../analytics/site-select';
import { SAMPLES_FEATURE, SamplePermissions } from './permissions';
import { RejectSampleForm } from './reject-sample';
import { SampleStatus } from './sample-status';
import { useTubeName } from './tube-name';

/** How often the list asks again, as the lab moves its samples on. */
const REFRESH_MS = 60_000;

/** The samples of a site that wait to be collected, received or accepted, for the daily review (plan §3.7). */
export function WaitingSamplesPage() {
  const { t } = useTranslation('specimen');
  const id = useId();
  useDocumentTitle(t('waiting.title'));
  const [siteId, setSiteId] = useRememberedState('specimen.waiting.site', '');
  const [step, setStep] = useRememberedState<WaitingStep>('specimen.waiting.step', WaitingStep.receipt);
  return (
    <ScreenAccess feature={SAMPLES_FEATURE} permission={SamplePermissions.view}>
      <Card aria-labelledby={id} className="max-w-6xl">
        <CardHeader className="flex flex-col gap-3">
          <h1 id={id} className="text-xl font-semibold">
            {t('waiting.title')}
          </h1>
          <p className="max-w-prose text-muted-foreground">{t('waiting.intro')}</p>
          <div className="flex flex-wrap items-end gap-6">
            <SiteSelect siteId={siteId} onChange={setSiteId} />
            <ChoiceGroup
              name={`${id}-step`}
              legend={t('waiting.step')}
              choices={Object.values(WaitingStep).map((value) => ({ value, label: t(`waiting.steps.${value}`) }))}
              value={step}
              onChange={setStep}
            />
          </div>
        </CardHeader>
        <CardContent>
          {siteId === '' ? null : <Waiting key={`${siteId} ${step}`} siteId={siteId} step={step} />}
        </CardContent>
      </Card>
    </ScreenAccess>
  );
}

function Waiting({ siteId, step }: { siteId: string; step: WaitingStep }) {
  const { t } = useTranslation(['specimen', 'common']);
  const clock = useLabClock();
  const tubeName = useTubeName();
  const queryClient = useQueryClient();
  // A sample that never reaches the lab is recorded as lost or broken from here (ADR-145).
  const canRecordLost = useCan(SamplePermissions.accept) && step === WaitingStep.receipt;
  const [lost, setLost] = useState<Specimen>();
  const [done, setDone] = useOutcome();
  const samples = useListWaitingSpecimens({ siteId, step }, { query: { refetchInterval: REFRESH_MS } });
  if (samples.isError) return <ProblemAlert problem={samples.error} onRetry={() => void samples.refetch()} />;
  if (samples.isPending) return <p className="text-muted-foreground">{t('common:status.loading')}</p>;
  const outcome = done === undefined ? null : <Alert tone="success">{done}</Alert>;
  if (samples.data.items.length === 0)
    return (
      <div className="flex flex-col gap-4">
        {outcome}
        <p className="text-muted-foreground">{t('waiting.none')}</p>
      </div>
    );
  return (
    <div className="flex flex-col gap-4">
      {outcome}
      {lost === undefined ? null : (
        <RejectSampleForm
          key={lost.id}
          sample={lost}
          onRejected={(rejected) => {
            setLost(undefined);
            setDone(t('waiting.rejected', { sampleId: rejected.sampleId }));
            void queryClient.invalidateQueries({ queryKey: getListWaitingSpecimensQueryKey() });
          }}
          onCancel={() => {
            setLost(undefined);
          }}
        />
      )}
      <MoreRows more={samples.data.more} />
      <Table>
        <TableHead>
          <tr>
            <TableHeader>{t('waiting.columns.since')}</TableHeader>
            <TableHeader>{t('waiting.columns.sample')}</TableHeader>
            <TableHeader>{t('waiting.columns.patient')}</TableHeader>
            <TableHeader>{t('waiting.columns.visit')}</TableHeader>
            <TableHeader>{t('waiting.columns.tests')}</TableHeader>
            {canRecordLost ? (
              <TableHeader>
                <span className="sr-only">{t('waiting.columns.actions')}</span>
              </TableHeader>
            ) : null}
          </tr>
        </TableHead>
        <TableBody>
          {samples.data.items.map((sample) => (
            <TableRow key={sample.id}>
              <TableCell className="tabular-nums">
                {formatDateTime(waitingSince(sample), clock)}
                <span className="block">
                  <SampleStatus status={sample.status} />
                </span>
              </TableCell>
              <TableCell>
                <span className="font-mono">{sample.sampleId}</span>
                <span className="block text-sm text-muted-foreground">{tubeName(sample)}</span>
              </TableCell>
              <TableCell>{sample.patient.fullName}</TableCell>
              <TableCell>
                <Link
                  to="/visits/$visitId"
                  params={{ visitId: sample.visit.id }}
                  className="font-mono text-primary underline-offset-4 hover:underline"
                >
                  {sample.visit.number}
                </Link>
              </TableCell>
              <TableCell>{sample.tests.map((test) => test.name).join(', ')}</TableCell>
              {canRecordLost ? (
                <TableCell>
                  <Button
                    size="sm"
                    variant="secondary"
                    aria-label={t('reject.lostLabel', { sampleId: sample.sampleId })}
                    onClick={() => {
                      setDone(undefined);
                      setLost(sample);
                    }}
                  >
                    {t('reject.lostAction')}
                  </Button>
                </TableCell>
              ) : null}
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </div>
  );
}

/** When the sample's last step was recorded, so how long it has waited for the next. */
function waitingSince(sample: Specimen): string {
  return (sample.received ?? sample.collected ?? sample.labelled).at;
}
