import type { ApiProblem } from '@labos/api-client';
import { listSpecimens, recordSending, SampleTemperature, type Specimen } from '@labos/api-client/specimen';
import {
  Alert,
  Button,
  Card,
  CardContent,
  CardHeader,
  Field,
  Input,
  Select,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useMutation } from '@tanstack/react-query';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { SAMPLES_FEATURE, SamplePermissions } from './permissions';
import { SampleNote } from './sample-note';
import { SampleStatus } from './sample-status';
import { readyForNextScan } from './scan-field';
import { useTubeName } from './tube-name';

/** A sample ID as a scanner or a person types it: 10 digits; the server checks the last one. */
const SAMPLE_ID = /^[0-9]{10}$/;

type Invalid = 'sampleIdFormat' | 'sampleIdCheckDigit';

/** What scanning a sample ID came to. */
type Sending =
  { kind: 'notFound'; sampleId: string } | { kind: 'notCollected' | 'sent' | 'alreadySent'; sample: Specimen };

export function SendSamplesPage() {
  const { t } = useTranslation('specimen');
  useDocumentTitle(t('sending.title'));
  return (
    <ScreenAccess feature={SAMPLES_FEATURE} permission={SamplePermissions.send}>
      <SendSamples />
    </ScreenAccess>
  );
}

/**
 * Sending samples to the lab (ADR-111): with what they are kept at on the way chosen, each sample ID
 * scanned is recorded as sent there and then. The field keeps the focus, so the next scan follows.
 */
function SendSamples() {
  const { t } = useTranslation('specimen');
  const tubeName = useTubeName();
  const id = useId();
  const input = useRef<HTMLInputElement>(null);
  const [temperature, setTemperature] = useState<SampleTemperature | ''>('');
  const [typed, setTyped] = useState('');
  const [invalid, setInvalid] = useState<Invalid>();
  const [unchosen, setUnchosen] = useState(false);
  const [outcome, setOutcome] = useState<{ tone: 'success' | 'warning' | 'info'; text: string }>();
  const [scanned, setScanned] = useState<Specimen[]>([]);

  const send = useMutation<Sending, ApiProblem, { sampleId: string; temperature: SampleTemperature }>({
    mutationFn: async ({ sampleId, temperature: kept }) => {
      const sample = (await listSpecimens({ sampleId })).items[0];
      if (sample === undefined) return { kind: 'notFound', sampleId };
      if (sample.status === 'collected') {
        return { kind: 'sent', sample: await recordSending(sample.id, { temperature: kept }) };
      }
      return { kind: sample.status === 'labelled' ? 'notCollected' : 'alreadySent', sample };
    },
    onSuccess: (sending) => {
      setTyped('');
      if (sending.kind === 'notFound') {
        setOutcome({ tone: 'warning', text: t('receipt.notFound', { sampleId: sending.sampleId }) });
        return;
      }
      const { sample } = sending;
      setScanned((list) => [sample, ...list.filter((each) => each.id !== sample.id)]);
      const tone = sending.kind === 'sent' ? 'success' : sending.kind === 'notCollected' ? 'warning' : 'info';
      setOutcome({
        tone,
        text:
          sending.kind === 'notCollected'
            ? t('receipt.notCollected', { sampleId: sample.sampleId })
            : t(`sending.${sending.kind}`, { sampleId: sample.sampleId }),
      });
    },
    onError: (error) => {
      const placed = error.errors.find((each) => each.field === 'sampleId');
      if (placed !== undefined) setInvalid(placed.code === 'CheckDigit' ? 'sampleIdCheckDigit' : 'sampleIdFormat');
    },
    onSettled: () => {
      readyForNextScan(input.current);
    },
  });
  const placed = send.error?.errors.some((each) => each.field === 'sampleId') ?? false;

  // The screen is for scanning: the field is ready for the first scan as it opens.
  useEffect(() => {
    input.current?.focus();
  }, []);

  return (
    <Card className="max-w-5xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('sending.title')}</h1>
        <p className="max-w-prose text-muted-foreground">{t('sending.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <form
          noValidate
          className="flex flex-wrap items-end gap-3"
          onSubmit={(event) => {
            event.preventDefault();
            const sampleId = typed.trim();
            setOutcome(undefined);
            setUnchosen(temperature === '');
            const wellFormed = SAMPLE_ID.test(sampleId);
            setInvalid(wellFormed ? undefined : 'sampleIdFormat');
            if (temperature === '' || !wellFormed) {
              readyForNextScan(input.current);
              return;
            }
            send.mutate({ sampleId, temperature });
          }}
        >
          <Field
            id={`${id}-temperature`}
            label={t('sending.temperature')}
            error={unchosen ? t('sending.temperatureRequired') : undefined}
            className="w-64"
            required
          >
            {(control) => (
              <Select
                {...control}
                value={temperature}
                onChange={(event) => {
                  setTemperature(Object.values(SampleTemperature).find((each) => each === event.target.value) ?? '');
                  setUnchosen(false);
                }}
              >
                <option value="">{t('sending.chooseTemperature')}</option>
                {Object.values(SampleTemperature).map((each) => (
                  <option key={each} value={each}>
                    {t(`temperatures.${each}`)}
                  </option>
                ))}
              </Select>
            )}
          </Field>
          <Field
            id={`${id}-sample-id`}
            label={t('receipt.sampleId')}
            hint={t('receipt.sampleIdHint')}
            error={invalid === undefined ? undefined : t(`validation.${invalid}`)}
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
          <Button type="submit" disabled={send.isPending}>
            {send.isPending ? t('sending.submitting') : t('sending.submit')}
          </Button>
        </form>
        {outcome === undefined ? null : <Alert tone={outcome.tone}>{outcome.text}</Alert>}
        {send.error === null || placed ? null : <ProblemAlert problem={send.error} />}
        <section aria-labelledby={`${id}-scanned`} className="flex flex-col gap-2">
          <h2 id={`${id}-scanned`} className="font-medium">
            {t('receipt.listTitle')}
          </h2>
          {scanned.length === 0 ? (
            <p className="text-muted-foreground">{t('receipt.empty')}</p>
          ) : (
            <Table>
              <TableHead>
                <tr>
                  <TableHeader>{t('receipt.columns.sampleId')}</TableHeader>
                  <TableHeader>{t('receipt.columns.patient')}</TableHeader>
                  <TableHeader>{t('receipt.columns.tube')}</TableHeader>
                  <TableHeader>{t('receipt.columns.tests')}</TableHeader>
                  <TableHeader>{t('receipt.columns.status')}</TableHeader>
                </tr>
              </TableHead>
              <TableBody>
                {scanned.map((sample) => (
                  <TableRow key={sample.id}>
                    <TableCell className="font-mono tabular-nums">{sample.sampleId}</TableCell>
                    <TableCell>
                      {sample.patient.fullName}{' '}
                      <span className="font-mono text-sm text-muted-foreground">{sample.patient.number}</span>
                    </TableCell>
                    <TableCell>{tubeName(sample)}</TableCell>
                    <TableCell>{sample.tests.map((test) => test.code).join(', ')}</TableCell>
                    <TableCell>
                      <SampleStatus status={sample.status} /> <SampleNote sample={sample} />
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          )}
        </section>
      </CardContent>
    </Card>
  );
}
