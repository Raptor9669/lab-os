import type { ApiProblem } from '@labos/api-client';
import { listSpecimens, recordReceipt, type Specimen, useRecordAcceptance } from '@labos/api-client/specimen';
import { todayInIst } from '@labos/i18n';
import {
  Alert,
  Button,
  Card,
  CardContent,
  CardHeader,
  Field,
  Input,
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
import { useCan } from '../../app/session';
import { usePatientFormat } from '../patients/format';
import { ageOn } from '../visits/visit-format';
import { SAMPLES_FEATURE, SamplePermissions } from './permissions';
import { AcceptWithRemarksForm } from './accept-with-remarks';
import { PourAliquotForm } from './pour-aliquot';
import { RejectSampleForm } from './reject-sample';
import { SampleNote } from './sample-note';
import { SampleStatus } from './sample-status';
import { readyForNextScan } from './scan-field';
import { useStabilityLines } from './stability';
import { useTubeName } from './tube-name';

/** A sample ID as a scanner or a person types it: 10 digits; the server checks the last one. */
const SAMPLE_ID = /^[0-9]{10}$/;

type Invalid = 'sampleIdFormat' | 'sampleIdCheckDigit';

/** What scanning a sample ID came to. */
type Receipt =
  { kind: 'notFound'; sampleId: string } | { kind: 'notCollected' | 'received' | 'alreadyReceived'; sample: Specimen };

export function SampleReceiptPage() {
  const { t } = useTranslation('specimen');
  useDocumentTitle(t('receipt.title'));
  return (
    <ScreenAccess feature={SAMPLES_FEATURE} permission={SamplePermissions.receive}>
      <SampleReceipt />
    </ScreenAccess>
  );
}

/**
 * The bench's receipt: each sample ID scanned or typed receives a collected sample there and then,
 * and lists it here to accept (ADR-041) or reject (ADR-063). The field keeps the focus, so the next
 * scan follows, and an ID it refused is selected, so the next scan replaces it.
 */
function SampleReceipt() {
  const { t } = useTranslation(['specimen', 'common']);
  const id = useId();
  const input = useRef<HTMLInputElement>(null);
  const [typed, setTyped] = useState('');
  const [invalid, setInvalid] = useState<Invalid>();
  const [outcome, setOutcome] = useState<{ tone: 'success' | 'warning' | 'info'; text: string }>();
  const [scanned, setScanned] = useState<Specimen[]>([]);
  const [rejecting, setRejecting] = useState<Specimen>();
  const [pouring, setPouring] = useState<Specimen>();
  const [remarking, setRemarking] = useState<Specimen>();
  /** Opens at most one form under the list: the one given, if any. */
  const open = (form: { rejecting?: Specimen; pouring?: Specimen; remarking?: Specimen } = {}) => {
    setOutcome(undefined);
    setRejecting(form.rejecting);
    setPouring(form.pouring);
    setRemarking(form.remarking);
  };

  const stabilityLines = useStabilityLines();

  const remember = (sample: Specimen) => {
    setScanned((list) => [sample, ...list.filter((each) => each.id !== sample.id)]);
  };
  const receive = useMutation<Receipt, ApiProblem, string>({
    mutationFn: async (sampleId) => {
      const sample = (await listSpecimens({ sampleId })).items[0];
      if (sample === undefined) return { kind: 'notFound', sampleId };
      if (sample.status === 'collected' || sample.status === 'in-transit')
        return { kind: 'received', sample: await recordReceipt(sample.id) };
      return { kind: sample.status === 'labelled' ? 'notCollected' : 'alreadyReceived', sample };
    },
    onSuccess: (receipt) => {
      setTyped('');
      if (receipt.kind === 'notFound') {
        setOutcome({ tone: 'warning', text: t('receipt.notFound', { sampleId: receipt.sampleId }) });
        return;
      }
      remember(receipt.sample);
      const past = stabilityLines(receipt.sample);
      if (receipt.kind === 'received' && past.length > 0) {
        setOutcome({
          tone: 'warning',
          text: t('receipt.receivedPast', { sampleId: receipt.sample.sampleId, warnings: past.join(' ') }),
        });
        return;
      }
      const tone = receipt.kind === 'received' ? 'success' : receipt.kind === 'notCollected' ? 'warning' : 'info';
      setOutcome({ tone, text: t(`receipt.${receipt.kind}`, { sampleId: receipt.sample.sampleId }) });
    },
    onError: (error) => {
      const placed = error.errors.find((each) => each.field === 'sampleId');
      if (placed !== undefined) setInvalid(placed.code === 'CheckDigit' ? 'sampleIdCheckDigit' : 'sampleIdFormat');
    },
    onSettled: () => {
      readyForNextScan(input.current);
    },
  });
  const accept = useRecordAcceptance({
    mutation: {
      onSuccess: (accepted) => {
        remember(accepted);
        setOutcome({ tone: 'success', text: t('receipt.accepted', { sampleId: accepted.sampleId }) });
      },
    },
  });
  const placed = receive.error?.errors.some((each) => each.field === 'sampleId') ?? false;

  // The screen is for scanning: the field is ready for the first scan as it opens.
  useEffect(() => {
    input.current?.focus();
  }, []);

  return (
    <Card className="max-w-5xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('receipt.title')}</h1>
        <p className="text-muted-foreground">{t('receipt.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <form
          noValidate
          className="flex flex-wrap items-end gap-3"
          onSubmit={(event) => {
            event.preventDefault();
            const sampleId = typed.trim();
            if (!SAMPLE_ID.test(sampleId)) {
              setInvalid('sampleIdFormat');
              readyForNextScan(input.current);
              return;
            }
            setInvalid(undefined);
            setOutcome(undefined);
            receive.mutate(sampleId);
          }}
        >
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
          <Button type="submit" disabled={receive.isPending}>
            {receive.isPending ? t('receipt.submitting') : t('receipt.submit')}
          </Button>
        </form>
        {outcome === undefined ? null : <Alert tone={outcome.tone}>{outcome.text}</Alert>}
        {receive.error === null || placed ? null : <ProblemAlert problem={receive.error} />}
        {accept.error === null ? null : <ProblemAlert problem={accept.error} />}
        <section aria-labelledby={`${id}-scanned`} className="flex flex-col gap-2">
          <h2 id={`${id}-scanned`} className="font-medium">
            {t('receipt.listTitle')}
          </h2>
          {scanned.length === 0 ? (
            <p className="text-muted-foreground">{t('receipt.empty')}</p>
          ) : (
            <ScannedSamples
              samples={scanned}
              accepting={accept.isPending ? accept.variables.specimenId : undefined}
              onAccept={(sample) => {
                open();
                accept.mutate({ specimenId: sample.id });
              }}
              onAcceptWithRemarks={(sample) => {
                open({ remarking: sample });
              }}
              onReject={(sample) => {
                open({ rejecting: sample });
              }}
              onPour={(sample) => {
                open({ pouring: sample });
              }}
            />
          )}
          {remarking === undefined ? null : (
            <AcceptWithRemarksForm
              key={remarking.id}
              sample={remarking}
              onAccepted={(accepted) => {
                remember(accepted);
                setRemarking(undefined);
                setOutcome({ tone: 'success', text: t('receipt.accepted', { sampleId: accepted.sampleId }) });
                input.current?.focus();
              }}
              onCancel={() => {
                setRemarking(undefined);
                input.current?.focus();
              }}
            />
          )}
          {rejecting === undefined ? null : (
            <RejectSampleForm
              key={rejecting.id}
              sample={rejecting}
              onRejected={(rejected) => {
                remember(rejected);
                setRejecting(undefined);
                setOutcome({ tone: 'success', text: t('receipt.rejected', { sampleId: rejected.sampleId }) });
                input.current?.focus();
              }}
              onCancel={() => {
                setRejecting(undefined);
                input.current?.focus();
              }}
            />
          )}
          {pouring === undefined ? null : (
            <PourAliquotForm
              key={pouring.id}
              sample={pouring}
              onPoured={({ poured, sample }) => {
                remember(sample);
                remember(poured.aliquot);
                setPouring(undefined);
                const values = {
                  sampleId: poured.aliquot.sampleId,
                  tests: poured.aliquot.tests.map((test) => test.code).join(', '),
                };
                setOutcome({
                  tone: 'success',
                  text:
                    poured.labelPrint === undefined
                      ? t('aliquot.poured', values)
                      : t('aliquot.printing', { ...values, printer: poured.labelPrint.printer.name }),
                });
                input.current?.focus();
              }}
              onCancel={() => {
                setPouring(undefined);
                input.current?.focus();
              }}
            />
          )}
        </section>
      </CardContent>
    </Card>
  );
}

interface ScannedSamplesProps {
  samples: Specimen[];
  accepting: string | undefined;
  onAccept: (sample: Specimen) => void;
  onAcceptWithRemarks: (sample: Specimen) => void;
  onReject: (sample: Specimen) => void;
  onPour: (sample: Specimen) => void;
}

/** The samples scanned here, the latest first, with the patient to check each label against. */
function ScannedSamples({ samples, accepting, onAccept, onAcceptWithRemarks, onReject, onPour }: ScannedSamplesProps) {
  const { t } = useTranslation('specimen');
  const tubeName = useTubeName();
  const format = usePatientFormat();
  const canAccept = useCan(SamplePermissions.accept);
  const canPour = useCan(SamplePermissions.aliquot);
  const today = todayInIst();
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('receipt.columns.sampleId')}</TableHeader>
          <TableHeader>{t('receipt.columns.patient')}</TableHeader>
          <TableHeader>{t('receipt.columns.tube')}</TableHeader>
          <TableHeader>{t('receipt.columns.tests')}</TableHeader>
          <TableHeader>{t('receipt.columns.status')}</TableHeader>
          <TableHeader>
            <span className="sr-only">{t('receipt.columns.actions')}</span>
          </TableHeader>
        </tr>
      </TableHead>
      <TableBody>
        {samples.map((sample) => (
          <TableRow key={sample.id}>
            <TableCell className="font-mono tabular-nums">{sample.sampleId}</TableCell>
            <TableCell>
              {sample.patient.fullName}{' '}
              <span className="text-sm text-muted-foreground">
                {format.sexAndAge(sample.patient.sex, ageOn(sample.patient.birthDate, today))}
              </span>{' '}
              <span className="font-mono text-sm text-muted-foreground">{sample.patient.number}</span>
            </TableCell>
            <TableCell>{tubeName(sample)}</TableCell>
            <TableCell>{sample.tests.map((test) => test.code).join(', ')}</TableCell>
            <TableCell>
              <SampleStatus status={sample.status} /> <SampleNote sample={sample} />
            </TableCell>
            <TableCell>
              {canAccept && sample.status === 'received' ? (
                <div className="flex justify-end gap-2">
                  <Button
                    size="sm"
                    disabled={accepting !== undefined}
                    aria-label={t('receipt.acceptLabel', { sampleId: sample.sampleId })}
                    onClick={() => {
                      onAccept(sample);
                    }}
                  >
                    {t('receipt.accept')}
                  </Button>
                  <Button
                    size="sm"
                    variant="secondary"
                    disabled={accepting !== undefined}
                    aria-label={t('remarks.actionLabel', { sampleId: sample.sampleId })}
                    onClick={() => {
                      onAcceptWithRemarks(sample);
                    }}
                  >
                    {t('remarks.action')}
                  </Button>
                  <Button
                    size="sm"
                    variant="secondary"
                    disabled={accepting !== undefined}
                    aria-label={t('reject.actionLabel', { sampleId: sample.sampleId })}
                    onClick={() => {
                      onReject(sample);
                    }}
                  >
                    {t('reject.action')}
                  </Button>
                </div>
              ) : (canPour && sample.status === 'accepted') ||
                (canAccept && (sample.status === 'accepted' || sample.status === 'stored')) ? (
                <div className="flex justify-end gap-2">
                  {canPour && sample.status === 'accepted' ? (
                    <Button
                      size="sm"
                      variant="secondary"
                      aria-label={t('aliquot.actionLabel', { sampleId: sample.sampleId })}
                      onClick={() => {
                        onPour(sample);
                      }}
                    >
                      {t('aliquot.action')}
                    </Button>
                  ) : null}
                  {/* A sample found bad at the analyzer is rejected after acceptance too (ADR-102), even once stored (ADR-147). */}
                  {canAccept ? (
                    <Button
                      size="sm"
                      variant="secondary"
                      disabled={accepting !== undefined}
                      aria-label={t('reject.actionLabel', { sampleId: sample.sampleId })}
                      onClick={() => {
                        onReject(sample);
                      }}
                    >
                      {t('reject.action')}
                    </Button>
                  ) : null}
                </div>
              ) : null}
            </TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}
