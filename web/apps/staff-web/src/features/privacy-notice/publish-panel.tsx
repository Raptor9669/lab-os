import { zodResolver } from '@hookform/resolvers/zod';
import { type ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  getGetNoticeQueryKey,
  getListNoticeTemplatesQueryKey,
  type Notice,
  type NoticeDetails,
  type NoticeTemplate,
  type NoticeVersion,
  useGetNoticeVersion,
  useListNoticeTemplates,
  usePreviewNotice,
  usePublishNotice,
} from '@labos/api-client/consent';
import { formatDate } from '@labos/i18n';
import { Alert, Button, Card, CardContent, CardHeader, Field, Input, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useId, useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { registerOpeningField } from '../../app/forms';
import { ProblemAlert } from '../../app/problem-alert';
import {
  initialDetails,
  isValidationKey,
  limits,
  noticeDetailsSchema,
  type NoticeDetailsValues,
} from './notice-details';
import { NoticeDocument } from './notice-document';
import { PATIENT_NOTICE } from './permissions';

const PRECONDITION_FAILED = 412;
const TEMPLATE_SUPERSEDED = 'CONSENT_NOTICE_TEMPLATE_SUPERSEDED';
/** The field the cursor starts in. */
const OPENING_FIELD = 'fiduciaryName';

interface PublishPanelProps {
  /** The lab's notice as loaded; the new version follows its latest. */
  notice: Notice;
  onPublished: (version: NoticeVersion) => void;
  /** Someone else published meanwhile, so the page shows their version instead. */
  onStale: () => void;
  onCancel: () => void;
}

/**
 * Publishes the next version of the lab's notice, from the latest approved notice text, with the
 * lab's details filled in from its latest version.
 */
export function PublishPanel({ notice, onPublished, onStale, onCancel }: PublishPanelProps) {
  const { t } = useTranslation(['consent', 'common']);
  const templates = useListNoticeTemplates();
  const hasLatest = notice.version > 0;
  const latest = useGetNoticeVersion(PATIENT_NOTICE, notice.version, { query: { enabled: hasLatest } });
  const template = templates.data?.items.find((each) => each.template === PATIENT_NOTICE);
  const problem = templates.error ?? (hasLatest ? latest.error : null);
  const number = notice.version + 1;

  return (
    <Card>
      <CardHeader className="flex flex-col gap-1">
        <h2 className="text-lg font-semibold">{t('publish.title', { number })}</h2>
        <p className="text-sm text-muted-foreground">{t('publish.intro')}</p>
      </CardHeader>
      <CardContent>
        {problem !== null ? (
          <ProblemAlert problem={problem} />
        ) : templates.isPending || (hasLatest && latest.isPending) ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : template === undefined ? (
          <div className="flex flex-col gap-4">
            <Alert tone="info">{t('publish.noTemplate')}</Alert>
            <Button variant="ghost" className="w-fit" onClick={onCancel}>
              {t('common:actions.cancel')}
            </Button>
          </div>
        ) : (
          <PublishForm
            notice={notice}
            template={template}
            details={latest.data?.details}
            onPublished={onPublished}
            onStale={onStale}
            onCancel={onCancel}
          />
        )}
      </CardContent>
    </Card>
  );
}

interface PublishFormProps extends PublishPanelProps {
  template: NoticeTemplate;
  /** The latest version's details, to start from. */
  details: NoticeDetails | undefined;
}

/**
 * The admin fills in the lab's details, previews the notice in every language, and publishes
 * exactly what was previewed. Changing a detail discards the preview. Each preview gets its own
 * idempotency key, so a retry after a lost reply publishes once.
 */
function PublishForm({ notice, template, details, onPublished, onStale, onCancel }: PublishFormProps) {
  const { t } = useTranslation(['consent', 'common']);
  const queryClient = useQueryClient();
  const previewTitleId = useId();
  const number = notice.version + 1;
  const form = useForm<NoticeDetailsValues, unknown, NoticeDetails>({
    resolver: zodResolver(noticeDetailsSchema),
    defaultValues: initialDetails(details),
    mode: 'onTouched',
  });
  const { errors } = form.formState;
  const [previewed, setPreviewed] = useState<{ details: NoticeDetails; idempotencyKey: string }>();

  const preview = usePreviewNotice({
    mutation: {
      onSuccess: (_, { data }) => {
        setPreviewed({ details: data, idempotencyKey: newIdempotencyKey() });
      },
    },
  });
  const discardPreview = () => {
    preview.reset();
    setPreviewed(undefined);
  };
  const publish = usePublishNotice({
    mutation: {
      onSuccess: (version) => {
        void queryClient.invalidateQueries({ queryKey: getGetNoticeQueryKey(PATIENT_NOTICE) });
        onPublished(version);
      },
      onError: (problem: ApiProblem) => {
        if (problem.status === PRECONDITION_FAILED) onStale();
        // A newer notice text was approved: the admin starts again from it.
        if (problem.code === TEMPLATE_SUPERSEDED) {
          setPreviewed(undefined);
          void queryClient.invalidateQueries({ queryKey: getListNoticeTemplatesQueryKey() });
        }
      },
    },
  });

  useEffect(() => {
    form.setFocus(OPENING_FIELD);
  }, [form]);

  const message = (key: string | undefined) => {
    if (key === undefined) return undefined;
    return isValidationKey(key) ? t(`publish.validation.${key}`) : t('common:errors.fallback');
  };
  const field = (name: keyof NoticeDetailsValues) =>
    name === OPENING_FIELD
      ? registerOpeningField(form, name, { onChange: discardPreview })
      : form.register(name, { onChange: discardPreview });
  const submitPreview = form.handleSubmit((data) => {
    publish.reset();
    preview.mutate({ template: template.template, templateVersion: template.version, data });
  });

  return (
    <div className="flex flex-col gap-6">
      <p className="text-sm text-muted-foreground">
        {t('publish.template', {
          version: template.version,
          approvedBy: template.approval.approvedBy,
          approvedOn: formatDate(template.approval.approvedOn),
        })}
      </p>
      <form noValidate className="flex max-w-2xl flex-col gap-4" onSubmit={(event) => void submitPreview(event)}>
        <Field
          id="fiduciaryName"
          label={t('publish.fiduciaryName')}
          hint={t('publish.fiduciaryNameHint')}
          error={message(errors.fiduciaryName?.message)}
          required
        >
          {(control) => (
            <Input {...control} {...field('fiduciaryName')} autoComplete="organization" maxLength={limits.name} />
          )}
        </Field>
        <Field
          id="fiduciaryAddress"
          label={t('publish.fiduciaryAddress')}
          error={message(errors.fiduciaryAddress?.message)}
          required
        >
          {(control) => <Textarea {...control} {...field('fiduciaryAddress')} rows={2} maxLength={limits.address} />}
        </Field>
        <Field
          id="contactEmail"
          label={t('publish.contactEmail')}
          hint={t('publish.contactHint')}
          error={message(errors.contactEmail?.message)}
          required
        >
          {(control) => <Input {...control} {...field('contactEmail')} type="email" maxLength={limits.email} />}
        </Field>
        <Field
          id="contactPhone"
          label={t('publish.contactPhone')}
          error={message(errors.contactPhone?.message)}
          required
          className="max-w-xs"
        >
          {(control) => <Input {...control} {...field('contactPhone')} type="tel" maxLength={limits.phone} />}
        </Field>
        {preview.error === null ? null : <ProblemAlert problem={preview.error} />}
        <div className="flex items-center gap-3">
          <Button
            type="submit"
            variant={previewed === undefined ? 'primary' : 'secondary'}
            disabled={preview.isPending}
          >
            {preview.isPending ? t('publish.previewing') : t('publish.preview')}
          </Button>
          <Button variant="ghost" onClick={onCancel}>
            {t('common:actions.cancel')}
          </Button>
        </div>
      </form>
      {previewed === undefined || preview.data === undefined ? null : (
        <section aria-labelledby={previewTitleId} className="flex flex-col gap-4 border-t border-border pt-6">
          <h3 id={previewTitleId} className="font-semibold">
            {t('publish.previewTitle', { number })}
          </h3>
          <NoticeDocument texts={preview.data.texts} headingLevel={4} />
          <Button
            size="lg"
            className="w-fit"
            disabled={publish.isPending}
            onClick={() => {
              publish.mutate({
                template: PATIENT_NOTICE,
                data: { templateVersion: template.version, details: previewed.details },
                headers: { 'Idempotency-Key': previewed.idempotencyKey, 'If-Match': `"${String(notice.version)}"` },
              });
            }}
          >
            {publish.isPending ? t('publish.submitting') : t('publish.submit', { number })}
          </Button>
        </section>
      )}
      {/* Outside the preview, which a superseded notice text discards. */}
      {publish.error === null ? null : <ProblemAlert problem={publish.error} />}
    </div>
  );
}
