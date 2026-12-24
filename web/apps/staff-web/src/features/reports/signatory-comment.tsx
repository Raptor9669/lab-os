import type { ApiProblem } from '@labos/api-client';
import {
  getGetReportQueryKey,
  type ReportDetails,
  useRemoveReportComment,
  useWriteReportComment,
} from '@labos/api-client/reporting';
import { formatDateTime } from '@labos/i18n';
import { Alert, Button, Field, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';

/** The longest comment the server takes (contract: ReportCommentText). */
const COMMENT_LENGTH = 1000;

/**
 * What a signatory wrote on this patient's report (ADR-157), and for a signatory, while a version is
 * still to be signed, the way to write, change or remove it. A person writes it: nothing suggests it.
 */
export function SignatoryComment({ report, editable }: { report: ReportDetails; editable: boolean }) {
  const { t } = useTranslation('reporting');
  const clock = useLabClock();
  const headingId = useId();
  const [open, setOpen] = useState(false);
  const { comment } = report;
  if (comment === undefined && !editable) return null;
  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-3">
      <h2 id={headingId} className="font-medium">
        {t('comment.title')}
      </h2>
      {comment === undefined ? (
        <p className="max-w-prose text-sm text-muted-foreground">{t('comment.intro')}</p>
      ) : (
        <>
          <p className="max-w-prose whitespace-pre-line">{comment.text}</p>
          <p className="text-sm text-muted-foreground">
            {t('comment.writtenAt', { at: formatDateTime(comment.writtenAt, clock) })}
          </p>
        </>
      )}
      {comment?.outdated === true ? <Alert tone="warning">{t('comment.outdated')}</Alert> : null}
      {!editable ? null : open ? (
        <CommentForm
          report={report}
          onDone={() => {
            setOpen(false);
          }}
        />
      ) : (
        <Button
          variant="secondary"
          className="w-fit"
          onClick={() => {
            setOpen(true);
          }}
        >
          {comment === undefined ? t('comment.add') : t('comment.change')}
        </Button>
      )}
    </section>
  );
}

function CommentForm({ report, onDone }: { report: ReportDetails; onDone: () => void }) {
  const { t } = useTranslation(['reporting', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [text, setText] = useState(report.comment?.text ?? '');
  const [missing, setMissing] = useState(false);
  const mutation = {
    onSuccess: (changed: ReportDetails) => {
      queryClient.setQueryData(getGetReportQueryKey(report.id), changed);
      onDone();
    },
  };
  const write = useWriteReportComment({ mutation });
  const remove = useRemoveReportComment({ mutation });
  const pending = write.isPending || remove.isPending;
  const problem: ApiProblem | null = write.error ?? remove.error;

  return (
    <form
      noValidate
      aria-label={t('comment.title')}
      className="flex flex-col gap-4 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const typed = text.trim();
        setMissing(typed === '');
        if (typed === '') return;
        remove.reset();
        write.mutate({ reportId: report.id, data: { text: typed } });
      }}
    >
      <Field
        id={`${id}-text`}
        label={t('comment.text')}
        hint={t('comment.textHint')}
        error={missing ? t('comment.textRequired') : undefined}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            value={text}
            rows={4}
            maxLength={COMMENT_LENGTH}
            onChange={(event) => {
              setText(event.target.value);
            }}
          />
        )}
      </Field>
      {problem === null ? null : <ProblemAlert problem={problem} />}
      <div className="flex flex-wrap gap-3">
        <Button type="submit" disabled={pending}>
          {t('comment.save')}
        </Button>
        {report.comment === undefined ? null : (
          <Button
            variant="secondary"
            disabled={pending}
            onClick={() => {
              write.reset();
              remove.mutate({ reportId: report.id });
            }}
          >
            {t('comment.remove')}
          </Button>
        )}
        <Button variant="secondary" disabled={pending} onClick={onDone}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}
