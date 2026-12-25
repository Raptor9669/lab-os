import {
  getGetVisitQueryKey,
  getListBackEntriesToReviewQueryKey,
  useListBackEntriesToReview,
  useReviewBackEntry,
  type Visit,
} from '@labos/api-client/orders';
import { useOutcome } from '@labos/api-client/outcomes';
import { formatDateTime } from '@labos/i18n';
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
import { useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { MoreRows } from '../../app/more-rows';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { VISITS_FEATURE, VisitPermissions } from './permissions';

/** The longest review note (server: BackEntryRules). */
const MAX_NOTE = 500;

/**
 * The visits back-entered after an outage that the lab admin hasn't reviewed (ADR-092): each is
 * checked against its paper form and marked reviewed, once, with a note if they have one.
 */
export function BackEntryReviewPage() {
  const { t } = useTranslation('orders');
  useDocumentTitle(t('backEntryReview.title'));
  return (
    <ScreenAccess feature={VISITS_FEATURE} permission={VisitPermissions.reviewBackEntries}>
      <BackEntryReview />
    </ScreenAccess>
  );
}

function BackEntryReview() {
  const { t } = useTranslation(['orders', 'common']);
  const queryClient = useQueryClient();
  const awaiting = useListBackEntriesToReview();
  const [done, setDone] = useOutcome();
  const review = useReviewBackEntry({
    mutation: {
      onSuccess: (visit) => {
        queryClient.setQueryData(getGetVisitQueryKey(visit.id), visit);
        void queryClient.invalidateQueries({ queryKey: getListBackEntriesToReviewQueryKey() });
        setDone(t('backEntryReview.reviewed', { number: visit.number }));
      },
    },
  });
  return (
    <Card className="max-w-5xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('backEntryReview.title')}</h1>
        <p className="max-w-prose text-muted-foreground">{t('backEntryReview.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {review.error === null || review.error.errors.length > 0 ? null : <ProblemAlert problem={review.error} />}
        <MoreRows more={awaiting.data?.more} />
        {awaiting.isError ? (
          <ProblemAlert problem={awaiting.error} onRetry={() => void awaiting.refetch()} />
        ) : awaiting.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : awaiting.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('backEntryReview.empty')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('backEntryReview.columns.visit')}</TableHeader>
                <TableHeader>{t('backEntryReview.columns.occurredAt')}</TableHeader>
                <TableHeader>{t('backEntryReview.columns.paperReference')}</TableHeader>
                <TableHeader>{t('backEntryReview.columns.entered')}</TableHeader>
                <TableHeader>{t('backEntryReview.columns.review')}</TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {awaiting.data.items.map((visit) => (
                <ReviewRow
                  key={visit.id}
                  visit={visit}
                  busy={review.isPending}
                  noteRefused={
                    review.isError && review.variables.visitId === visit.id && review.error.errors.length > 0
                  }
                  onReview={(note) => {
                    setDone(undefined);
                    review.mutate({ visitId: visit.id, data: note === '' ? {} : { note } });
                  }}
                />
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  );
}

interface ReviewRowProps {
  visit: Visit;
  busy: boolean;
  /** Whether the server refused this row's note. */
  noteRefused: boolean;
  onReview: (note: string) => void;
}

function ReviewRow({ visit, busy, noteRefused, onReview }: ReviewRowProps) {
  const { t } = useTranslation('orders');
  const id = useId();
  const clock = useLabClock();
  const [note, setNote] = useState('');
  const [tooLong, setTooLong] = useState(false);
  const entry = visit.backEntry;
  if (entry === undefined) return null;
  return (
    <TableRow>
      <TableCell>
        <Link
          to="/visits/$visitId"
          params={{ visitId: visit.id }}
          className="font-mono text-primary underline-offset-4 hover:underline"
        >
          {visit.number}
        </Link>
        <span className="block text-sm text-muted-foreground">{visit.patient.fullName}</span>
      </TableCell>
      <TableCell>{formatDateTime(entry.occurredAt, clock)}</TableCell>
      <TableCell className="font-mono">{entry.paperReference ?? '—'}</TableCell>
      <TableCell>
        {entry.recordedBy === undefined
          ? formatDateTime(entry.recordedAt, clock)
          : t('backEntryReview.enteredBy', { time: formatDateTime(entry.recordedAt, clock), name: entry.recordedBy })}
      </TableCell>
      <TableCell>
        <form
          noValidate
          className="flex flex-wrap items-start gap-2"
          onSubmit={(event) => {
            event.preventDefault();
            const trimmed = note.trim();
            setTooLong(trimmed.length > MAX_NOTE);
            if (trimmed.length > MAX_NOTE) return;
            onReview(trimmed);
          }}
        >
          <Field
            id={`${id}-note`}
            label={<span className="sr-only">{t('backEntryReview.noteLabel', { number: visit.number })}</span>}
            error={tooLong || noteRefused ? t('backEntryReview.noteTooLong', { max: MAX_NOTE }) : undefined}
            className="w-56"
          >
            {(control) => (
              <Input
                {...control}
                value={note}
                placeholder={t('backEntryReview.notePlaceholder')}
                onChange={(event) => {
                  setNote(event.target.value);
                }}
              />
            )}
          </Field>
          <Button
            type="submit"
            size="sm"
            disabled={busy}
            aria-label={t('backEntryReview.reviewLabel', { number: visit.number })}
          >
            {t('backEntryReview.review')}
          </Button>
        </form>
      </TableCell>
    </TableRow>
  );
}
