import { newIdempotencyKey } from '@labos/api-client';
import {
  getListProcessingReviewsQueryKey,
  type ProcessingRecord,
  useGetProcessingRecord,
  useGetProcessingReview,
  useListProcessingReviews,
  useRecordProcessingReview,
} from '@labos/api-client/consent';
import { formatDateTime, formatNumber } from '@labos/i18n';
import {
  Alert,
  Badge,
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
import { type ReactNode, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { ConsentPermissions } from '../privacy-notice/permissions';

const MAX_NOTE = 1000;

export function ProcessingRecordPage() {
  return (
    <ScreenAccess permission={ConsentPermissions.manageProcessing}>
      <Records />
    </ScreenAccess>
  );
}

/**
 * The lab's records of processing (REQ-CONS-010, ADR-034): generated from its published notice,
 * the retention schedule, the rights-request periods and what the deployment says of its
 * processing; and the reviews the lab admin records, each keeping the records as they were.
 */
function Records() {
  const { t } = useTranslation(['consent', 'common']);
  const [shownReview, setShownReview] = useState<number>();
  const current = useGetProcessingRecord({ query: { enabled: shownReview === undefined } });
  const review = useGetProcessingReview(shownReview ?? 0, { query: { enabled: shownReview !== undefined } });
  const shown = shownReview === undefined ? current : review;
  useDocumentTitle(t('processing.title'));

  return (
    <div className="flex flex-col gap-6">
      <h1 className="text-xl font-semibold">{t('processing.title')}</h1>
      {shownReview === undefined ? null : (
        <Alert tone="info" className="flex flex-wrap items-center justify-between gap-3">
          <span>{t('processing.reviews.showing', { number: shownReview })}</span>
          <Button
            variant="secondary"
            size="sm"
            onClick={() => {
              setShownReview(undefined);
            }}
          >
            {t('processing.reviews.backToCurrent')}
          </Button>
        </Alert>
      )}
      {shown.isError ? (
        <ProblemAlert problem={shown.error} onRetry={() => void shown.refetch()} />
      ) : shown.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : (
        <RecordView record={'record' in shown.data ? shown.data.record : shown.data} />
      )}
      {shownReview === undefined ? <ReviewForm /> : null}
      <Reviews onShow={setShownReview} />
    </div>
  );
}

function RecordView({ record }: { record: ProcessingRecord }) {
  const { t } = useTranslation('consent');
  const clock = useLabClock();
  const fiduciary = record.fiduciary;
  return (
    <>
      <p className="flex flex-wrap items-center gap-3 text-sm text-muted-foreground">
        <span>
          {t('processing.generated', {
            date: formatDateTime(record.generatedAt, clock),
            version: record.notice.version,
          })}
        </span>
        {record.confirmed ? null : <Badge tone="warning">{t('processing.unconfirmed')}</Badge>}
      </p>
      <Section title={t('processing.fiduciary')}>
        <p className="font-medium">{fiduciary.name}</p>
        <p>{fiduciary.address}</p>
        <p>{t('processing.contact', { email: fiduciary.contactEmail, phone: fiduciary.contactPhone })}</p>
      </Section>
      <Section title={t('processing.purposes')}>
        <ol className="flex flex-col gap-4">
          {record.purposes.map((purpose) => (
            <li key={purpose.code} className="flex flex-col gap-1">
              <h3 className="font-medium">{purpose.title}</h3>
              {purpose.description.map((paragraph) => (
                <p key={paragraph}>{paragraph}</p>
              ))}
              <p className="text-sm">{t('processing.data', { data: purpose.data.join(', ') })}</p>
              <p className="text-sm text-muted-foreground">{t('processing.basis', { basis: purpose.basis })}</p>
            </li>
          ))}
        </ol>
      </Section>
      <Section title={t('processing.principals')}>
        <List items={record.principals} />
      </Section>
      <Section title={t('processing.processors')}>
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('processing.columns.processor')}</TableHeader>
              <TableHeader>{t('processing.columns.service')}</TableHeader>
              <TableHeader>{t('processing.columns.location')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {record.processors.map((processor) => (
              <TableRow key={processor.name}>
                <TableCell className="font-medium">{processor.name}</TableCell>
                <TableCell>{processor.service}</TableCell>
                <TableCell>{processor.location}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Section>
      <Section title={t('processing.safeguards')}>
        <List items={record.safeguards} />
      </Section>
      <Section title={t('processing.storage')}>
        <p>{record.storage}</p>
      </Section>
      <Section title={t('processing.retention')}>
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('processing.columns.record')}</TableHeader>
              <TableHeader>{t('processing.columns.period')}</TableHeader>
              <TableHeader>{t('processing.columns.basis')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {record.retention.map((line) => (
              <TableRow key={line.key}>
                <TableCell>
                  <span className="flex flex-col gap-1">
                    <span>{line.record}</span>
                    {line.confirmed ? null : (
                      <Badge tone="warning" className="w-fit">
                        {t('processing.unconfirmed')}
                      </Badge>
                    )}
                  </span>
                </TableCell>
                <TableCell>{line.period}</TableCell>
                <TableCell>{line.basis}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Section>
      <Section title={t('processing.rights')}>
        <ul className="flex flex-col gap-1">
          {record.rights.map((right) => (
            <li key={right.type}>
              {t('processing.rightDays', { type: t(`rights.types.${right.type}`), days: formatNumber(right.days) })}
            </li>
          ))}
        </ul>
      </Section>
    </>
  );
}

function Section({ title, children }: { title: string; children: ReactNode }) {
  const titleId = useId();
  return (
    <Card aria-labelledby={titleId}>
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {title}
        </h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-2">{children}</CardContent>
    </Card>
  );
}

function List({ items }: { items: string[] }) {
  return (
    <ul className="list-disc pl-5">
      {items.map((item) => (
        <li key={item}>{item}</li>
      ))}
    </ul>
  );
}

/** Keeping the records as they stand now, as the next review, with what the reviewer checked. */
function ReviewForm() {
  const { t } = useTranslation('consent');
  const titleId = useId();
  const queryClient = useQueryClient();
  const [note, setNote] = useState('');
  const [recorded, setRecorded] = useState<number>();
  const attempt = useRef<{ body: string; key: string }>(undefined);
  const record = useRecordProcessingReview({
    mutation: {
      onSuccess: (review) => {
        setRecorded(review.number);
        setNote('');
        attempt.current = undefined;
        void queryClient.invalidateQueries({ queryKey: getListProcessingReviewsQueryKey() });
      },
    },
  });

  return (
    <Card aria-labelledby={titleId}>
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('processing.review.title')}
        </h2>
        <p className="text-sm text-muted-foreground">{t('processing.review.intro')}</p>
      </CardHeader>
      <CardContent>
        <form
          noValidate
          className="flex max-w-2xl flex-col gap-4"
          onSubmit={(event) => {
            event.preventDefault();
            setRecorded(undefined);
            const data = note.trim() === '' ? {} : { note: note.trim() };
            // The same review sent again, after a lost reply, is kept once.
            const body = JSON.stringify(data);
            if (attempt.current?.body !== body) attempt.current = { body, key: newIdempotencyKey() };
            record.mutate({ data, headers: { 'Idempotency-Key': attempt.current.key } });
          }}
        >
          <Field id="reviewNote" label={t('processing.review.note')} hint={t('processing.review.noteHint')}>
            {(control) => (
              <Textarea
                {...control}
                rows={3}
                maxLength={MAX_NOTE}
                value={note}
                onChange={(event) => {
                  setNote(event.target.value);
                }}
              />
            )}
          </Field>
          {record.error === null ? null : <ProblemAlert problem={record.error} />}
          {recorded === undefined ? null : (
            <Alert tone="success">{t('processing.review.recorded', { number: recorded })}</Alert>
          )}
          <Button type="submit" className="w-fit" disabled={record.isPending}>
            {record.isPending ? t('processing.review.recording') : t('processing.review.record')}
          </Button>
        </form>
      </CardContent>
    </Card>
  );
}

function Reviews({ onShow }: { onShow: (number: number) => void }) {
  const { t } = useTranslation('consent');
  const clock = useLabClock();
  const titleId = useId();
  const reviews = useListProcessingReviews();
  return (
    <Card aria-labelledby={titleId}>
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('processing.reviews.title')}
        </h2>
      </CardHeader>
      <CardContent>
        {reviews.isError ? (
          <ProblemAlert problem={reviews.error} />
        ) : reviews.isPending ? null : reviews.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('processing.reviews.none')}</p>
        ) : (
          <ul className="flex flex-col gap-2">
            {reviews.data.items.map((review) => (
              <li key={review.number} className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
                <Button
                  variant="ghost"
                  size="sm"
                  onClick={() => {
                    onShow(review.number);
                  }}
                >
                  {t('processing.reviews.entry', {
                    number: review.number,
                    date: formatDateTime(review.recordedAt, clock),
                  })}
                </Button>
                {review.note === undefined ? null : <span className="text-sm">{review.note}</span>}
              </li>
            ))}
          </ul>
        )}
      </CardContent>
    </Card>
  );
}
