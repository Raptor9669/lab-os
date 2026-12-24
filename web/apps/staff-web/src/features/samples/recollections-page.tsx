import {
  getListRecollectionsQueryKey,
  type RejectionSummary,
  type Specimen,
  useCloseRecollection,
  useGetRejectionSummary,
  useListRecollections,
  useRecollectSpecimen,
  useSendRecollectionMessage,
} from '@labos/api-client/specimen';
import { formatDateTime, formatNumber, formatShare, todayInIst } from '@labos/i18n';
import {
  Alert,
  Button,
  Card,
  CardContent,
  CardHeader,
  Field,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
  Textarea,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { type ReactNode, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { lastDays, type Period, PeriodForm } from '../../app/period-form';
import { MoreRows } from '../../app/more-rows';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useRememberedState } from '../../app/screen-memory';
import { useCan } from '../../app/session';
import { usePatientFormat } from '../patients/format';
import { ageOn } from '../visits/visit-format';
import { SAMPLES_FEATURE, SamplePermissions } from './permissions';
import { useTubeName } from './tube-name';

/** The rejection rate shown first: the last 30 days, today included. */
const DEFAULT_DAYS = 30;
/** As long as the server keeps a note. */
const NOTE_MAX = 500;

export function RecollectionsPage() {
  const { t } = useTranslation('specimen');
  useDocumentTitle(t('recollections.title'));
  return (
    <ScreenAccess feature={SAMPLES_FEATURE} permission={SamplePermissions.view}>
      <div className="flex flex-col gap-6">
        <Recollections />
        <RejectionRate />
      </div>
    </ScreenAccess>
  );
}

/**
 * The rejected samples still to recollect at the staff member's sites, the oldest first (ADR-063):
 * the desk calls each patient back, then recollects the sample, or closes its task with a note.
 */
function Recollections() {
  const { t } = useTranslation(['specimen', 'common']);
  const queryClient = useQueryClient();
  const canMake = useCan(SamplePermissions.makeLabels);
  const [done, setDone] = useState<ReactNode>();
  const [closing, setClosing] = useState<Specimen>();
  const listKey = getListRecollectionsQueryKey();
  const list = useListRecollections();
  const refresh = () => queryClient.invalidateQueries({ queryKey: listKey });
  const message = useSendRecollectionMessage({
    mutation: {
      onSuccess: (sent) => {
        void refresh();
        setDone(t('recollections.messaged', { sampleId: sent.sampleId }));
      },
    },
  });
  const recollect = useRecollectSpecimen({
    mutation: {
      onSuccess: (made) => {
        void refresh();
        setDone(
          <>
            {t('recollections.made', { sampleId: made.sampleId, visit: made.visit.number })}{' '}
            <Link
              to="/visits/$visitId"
              params={{ visitId: made.visit.id }}
              className="text-primary underline-offset-4 hover:underline"
            >
              {t('recollections.openVisit', { visit: made.visit.number })}
            </Link>
          </>,
        );
      },
    },
  });

  return (
    <Card className="max-w-6xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('recollections.title')}</h1>
        <p className="max-w-prose text-muted-foreground">{t('recollections.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {recollect.error === null ? null : <ProblemAlert problem={recollect.error} />}
        {message.error === null ? null : <ProblemAlert problem={message.error} />}
        <MoreRows more={list.data?.more} />
        {list.isError ? (
          <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : list.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('recollections.empty')}</p>
        ) : (
          <ToRecollect
            samples={list.data.items}
            busy={recollect.isPending || message.isPending}
            onRecollect={
              canMake
                ? (sample) => {
                    setDone(undefined);
                    setClosing(undefined);
                    recollect.mutate({ specimenId: sample.id });
                  }
                : undefined
            }
            onMessage={
              canMake
                ? (sample) => {
                    setDone(undefined);
                    setClosing(undefined);
                    recollect.reset();
                    message.mutate({ specimenId: sample.id });
                  }
                : undefined
            }
            onClose={
              canMake
                ? (sample) => {
                    setDone(undefined);
                    setClosing(sample);
                  }
                : undefined
            }
          />
        )}
        {closing === undefined ? null : (
          <CloseTaskForm
            key={closing.id}
            sample={closing}
            onClosed={(closed) => {
              void refresh();
              setClosing(undefined);
              setDone(t('recollections.closed', { sampleId: closed.sampleId }));
            }}
            onCancel={() => {
              setClosing(undefined);
            }}
          />
        )}
      </CardContent>
    </Card>
  );
}

interface ToRecollectProps {
  samples: Specimen[];
  busy: boolean;
  /** Recollects a sample; absent for staff who don't make labels. */
  onRecollect: ((sample: Specimen) => void) | undefined;
  /** Starts closing a sample's task; absent for staff who don't make labels. */
  onClose: ((sample: Specimen) => void) | undefined;
  /** Sends the patient the message asking them back (ADR-087); absent for staff who don't make labels. */
  onMessage: ((sample: Specimen) => void) | undefined;
}

function ToRecollect({ samples, busy, onRecollect, onClose, onMessage }: ToRecollectProps) {
  const { t } = useTranslation('specimen');
  const tubeName = useTubeName();
  const clock = useLabClock();
  const format = usePatientFormat();
  const today = todayInIst();
  const actions = onRecollect !== undefined || onClose !== undefined;
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('recollections.columns.rejectedAt')}</TableHeader>
          <TableHeader>{t('recollections.columns.sampleId')}</TableHeader>
          <TableHeader>{t('recollections.columns.patient')}</TableHeader>
          <TableHeader>{t('recollections.columns.visit')}</TableHeader>
          <TableHeader>{t('recollections.columns.tube')}</TableHeader>
          <TableHeader>{t('recollections.columns.tests')}</TableHeader>
          <TableHeader>{t('recollections.columns.reason')}</TableHeader>
          <TableHeader>{t('recollections.columns.message')}</TableHeader>
          {!actions ? null : (
            <TableHeader>
              <span className="sr-only">{t('recollections.columns.actions')}</span>
            </TableHeader>
          )}
        </tr>
      </TableHead>
      <TableBody>
        {samples.map((sample) => (
          <TableRow key={sample.id}>
            <TableCell>{sample.rejection === undefined ? null : formatDateTime(sample.rejection.at, clock)}</TableCell>
            <TableCell className="font-mono tabular-nums">{sample.sampleId}</TableCell>
            <TableCell>
              {sample.patient.fullName}{' '}
              <span className="text-sm text-muted-foreground">
                {format.sexAndAge(sample.patient.sex, ageOn(sample.patient.birthDate, today))}
              </span>
            </TableCell>
            <TableCell>
              <Link
                to="/visits/$visitId"
                params={{ visitId: sample.visit.id }}
                className="font-mono text-primary underline-offset-4 hover:underline"
              >
                {sample.visit.number}
              </Link>
            </TableCell>
            <TableCell>{tubeName(sample)}</TableCell>
            <TableCell>{sample.tests.map((test) => test.code).join(', ')}</TableCell>
            <TableCell>
              {sample.rejection === undefined ? null : t(`reasons.${sample.rejection.reason}`)}{' '}
              {sample.rejection?.note === undefined ? null : (
                <span className="block text-sm text-muted-foreground">{sample.rejection.note}</span>
              )}
            </TableCell>
            <TableCell>
              <MessageCell sample={sample} busy={busy} onMessage={onMessage} />
            </TableCell>
            {!actions ? null : (
              <TableCell>
                <div className="flex justify-end gap-2">
                  {onRecollect === undefined ? null : (
                    <Button
                      size="sm"
                      disabled={busy}
                      aria-label={t('visitSamples.recollectLabel', { sampleId: sample.sampleId })}
                      onClick={() => {
                        onRecollect(sample);
                      }}
                    >
                      {t('visitSamples.recollect')}
                    </Button>
                  )}
                  {onClose === undefined ? null : (
                    <Button
                      size="sm"
                      variant="secondary"
                      disabled={busy}
                      aria-label={t('recollections.closeLabel', { sampleId: sample.sampleId })}
                      onClick={() => {
                        onClose(sample);
                      }}
                    >
                      {t('recollections.close')}
                    </Button>
                  )}
                </div>
              </TableCell>
            )}
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}

interface MessageCellProps {
  sample: Specimen;
  busy: boolean;
  onMessage: ((sample: Specimen) => void) | undefined;
}

/** When and how the patient was asked back, or the button that asks them. */
function MessageCell({ sample, busy, onMessage }: MessageCellProps) {
  const { t } = useTranslation('specimen');
  const clock = useLabClock();
  const sent = sample.rejection?.recollection.message;
  if (sent !== undefined) {
    return (
      <span className="text-sm">
        {t('recollections.sent', {
          channel: t(`recollections.channels.${sent.channel}`),
          at: formatDateTime(sent.at, clock),
        })}
      </span>
    );
  }
  if (onMessage === undefined)
    return <span className="text-sm text-muted-foreground">{t('recollections.notSent')}</span>;
  return (
    <Button
      size="sm"
      variant="secondary"
      disabled={busy}
      aria-label={t('recollections.messageLabel', { sampleId: sample.sampleId })}
      onClick={() => {
        onMessage(sample);
      }}
    >
      {t('recollections.message')}
    </Button>
  );
}

interface CloseTaskFormProps {
  sample: Specimen;
  onClosed: (sample: Specimen) => void;
  onCancel: () => void;
}

/** Closes a rejected sample's task without recollecting it, saying why, such as when the patient won't come back. */
function CloseTaskForm({ sample, onClosed, onCancel }: CloseTaskFormProps) {
  const { t } = useTranslation('specimen');
  const id = useId();
  const noteInput = useRef<HTMLTextAreaElement>(null);
  const [note, setNote] = useState('');
  const [missing, setMissing] = useState(false);
  const close = useCloseRecollection({ mutation: { onSuccess: onClosed } });

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const written = note.trim();
        if (written === '') {
          setMissing(true);
          noteInput.current?.focus();
          return;
        }
        close.mutate({ specimenId: sample.id, data: { note: written } });
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {t('recollections.closeTitle', { sampleId: sample.sampleId })}
      </h2>
      {close.error === null ? null : <ProblemAlert problem={close.error} />}
      <Field
        id={`${id}-note`}
        label={t('recollections.closeNote')}
        error={missing ? t('recollections.closeNoteRequired') : undefined}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            ref={noteInput}
            value={note}
            rows={2}
            maxLength={NOTE_MAX}
            className="max-w-xl"
            onChange={(event) => {
              setNote(event.target.value);
              setMissing(false);
            }}
          />
        )}
      </Field>
      <div className="flex gap-2">
        <Button type="submit" disabled={close.isPending}>
          {close.isPending ? t('recollections.closing') : t('recollections.closeSubmit')}
        </Button>
        <Button variant="secondary" disabled={close.isPending} onClick={onCancel}>
          {t('recollections.cancel')}
        </Button>
      </div>
    </form>
  );
}

/** The samples received in a period and the rejections among them by reason: a quality indicator (REQ-SPEC-008). */
function RejectionRate() {
  const { t } = useTranslation(['specimen', 'common']);
  const titleId = useId();
  const [period, setPeriod] = useRememberedState<Period>('specimen.rejections.period', lastDays(DEFAULT_DAYS));
  const summary = useGetRejectionSummary(period);
  return (
    <Card aria-labelledby={titleId} className="max-w-3xl">
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('rate.title')}
        </h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <PeriodForm period={period} onChange={setPeriod} />
        <section aria-live="polite" aria-busy={summary.isFetching} className="flex flex-col gap-3">
          {summary.isError ? (
            <ProblemAlert problem={summary.error} onRetry={() => void summary.refetch()} />
          ) : summary.isPending ? (
            <p className="text-muted-foreground">{t('common:status.loading')}</p>
          ) : (
            <RateTable summary={summary.data} />
          )}
        </section>
      </CardContent>
    </Card>
  );
}

function RateTable({ summary }: { summary: RejectionSummary }) {
  const { t } = useTranslation('specimen');
  const percent = formatShare(summary.rejected, summary.received);
  if (percent === undefined) return <p className="text-muted-foreground">{t('rate.none')}</p>;
  return (
    <>
      <p>
        {t('rate.summary', {
          rejected: formatNumber(summary.rejected),
          received: formatNumber(summary.received),
          percent,
        })}
      </p>
      {summary.reasons.length === 0 ? null : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('rate.columns.reason')}</TableHeader>
              <TableHeader className="text-right">{t('rate.columns.count')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {summary.reasons.map((each) => (
              <TableRow key={each.reason}>
                <TableCell>{t(`reasons.${each.reason}`)}</TableCell>
                <TableCell className="text-right tabular-nums">{formatNumber(each.count)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </>
  );
}
