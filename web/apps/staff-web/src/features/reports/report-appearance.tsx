import type { ApiProblem } from '@labos/api-client';
import { latestProblem } from '@labos/api-client/outcomes';
import {
  getGetReportSettingsQueryKey,
  getGetSampleReportUrl,
  PageSide,
  type ReportAppearance,
  type ReportSettings,
  Typeface,
  useRemoveReportLogo,
  useUploadReportLogo,
} from '@labos/api-client/reporting';
import { Alert, Button, Card, CardContent, CardHeader, ChoiceGroup, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** The largest logo the server keeps (contract: uploadReportLogo). */
const MAX_LOGO_BYTES = 256 * 1024;
/** The longest line at the foot of a page (contract: ReportAppearance). */
const MAX_FOOTER = 200;
const PRECONDITION_FAILED = 412;
const TYPEFACES = [
  { value: Typeface.sans, label: 'reportSettings.typefaceSans' },
  { value: Typeface.serif, label: 'reportSettings.typefaceSerif' },
] as const;
const SIDES = [
  { value: PageSide.left, label: 'reportSettings.left' },
  { value: PageSide.right, label: 'reportSettings.right' },
] as const;

/** What the form holds of how reports look: every choice made, the footer as typed. */
export type AppearanceDraft = Required<ReportAppearance>;

/** [appearance] as the form starts from it, each choice the lab hasn't made at its default. */
export function draftOf(appearance: ReportAppearance | undefined): AppearanceDraft {
  return {
    typeface: appearance?.typeface ?? Typeface.sans,
    signatureSide: appearance?.signatureSide ?? PageSide.left,
    symbolSide: appearance?.symbolSide ?? PageSide.right,
    footer: appearance?.footer ?? '',
  };
}

/** [draft] as the server takes it: a blank footer is none. */
export function appearanceOf({ footer, ...choices }: AppearanceDraft): ReportAppearance {
  const line = footer.trim();
  return line === '' ? choices : { ...choices, footer: line };
}

/** The typeface, the sides the signature and the NABL symbol print on, and the lab's line at the foot (ADR-155). */
export function AppearanceFields({
  draft,
  onChange,
}: {
  draft: AppearanceDraft;
  onChange: (draft: AppearanceDraft) => void;
}) {
  const { t } = useTranslation('reporting');
  const id = useId();
  return (
    <>
      <ChoiceGroup
        name={`${id}-typeface`}
        legend={t('reportSettings.typeface')}
        choices={TYPEFACES.map(({ value, label }) => ({ value, label: t(label) }))}
        value={draft.typeface}
        onChange={(typeface) => {
          onChange({ ...draft, typeface });
        }}
      />
      <ChoiceGroup
        name={`${id}-signature`}
        legend={t('reportSettings.signatureSide')}
        choices={SIDES.map(({ value, label }) => ({ value, label: t(label) }))}
        value={draft.signatureSide}
        onChange={(signatureSide) => {
          onChange({ ...draft, signatureSide });
        }}
      />
      <ChoiceGroup
        name={`${id}-symbol`}
        legend={t('reportSettings.symbolSide')}
        choices={SIDES.map(({ value, label }) => ({ value, label: t(label) }))}
        value={draft.symbolSide}
        onChange={(symbolSide) => {
          onChange({ ...draft, symbolSide });
        }}
      />
      <Field id={`${id}-footer`} label={t('reportSettings.footer')} hint={t('reportSettings.footerHint')}>
        {(control) => (
          <Input
            {...control}
            maxLength={MAX_FOOTER}
            value={draft.footer}
            onChange={(event) => {
              onChange({ ...draft, footer: event.target.value });
            }}
          />
        )}
      </Field>
    </>
  );
}

/** The logo reports print beside the lab's name, and a sample of a report as the settings are saved (ADR-155). */
export function LogoAndSample({ settings, onStale }: { settings: ReportSettings; onStale: () => void }) {
  const { t } = useTranslation('reporting');
  const id = useId();
  const queryClient = useQueryClient();
  const [file, setFile] = useState<File>();
  const [problem, setProblem] = useState<string>();
  const mutation = {
    onSuccess: (updated: ReportSettings) => {
      queryClient.setQueryData(getGetReportSettingsQueryKey(), updated);
    },
    onError: (error: ApiProblem) => {
      if (error.status === PRECONDITION_FAILED) onStale();
    },
  };
  const upload = useUploadReportLogo({ mutation });
  const remove = useRemoveReportLogo({ mutation });
  const headers = { 'If-Match': `"${String(settings.version)}"` };
  const pending = upload.isPending || remove.isPending;
  const error = latestProblem(upload, remove);

  return (
    <Card aria-labelledby={`${id}-title`} className="max-w-3xl">
      <CardHeader className="flex flex-col gap-1">
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('reportSettings.logo.title')}
        </h2>
        <p className="max-w-prose text-muted-foreground">
          {settings.logo ? t('reportSettings.logo.printed') : t('reportSettings.logo.none')}
        </p>
      </CardHeader>
      <CardContent className="flex flex-col gap-5">
        {error === null ? null : <ProblemAlert problem={error} />}
        {upload.isSuccess ? <Alert tone="success">{t('reportSettings.logo.uploaded')}</Alert> : null}
        {remove.isSuccess ? <Alert tone="success">{t('reportSettings.logo.removed')}</Alert> : null}
        <form
          noValidate
          aria-labelledby={`${id}-title`}
          className="flex flex-col gap-4"
          onSubmit={(event) => {
            event.preventDefault();
            const refusal = refusalOf(file);
            setProblem(refusal === undefined ? undefined : t(refusal));
            if (refusal !== undefined || file === undefined) return;
            remove.reset();
            upload.mutate({ data: { file }, headers });
          }}
        >
          <Field
            id={`${id}-file`}
            label={settings.logo ? t('reportSettings.logo.replace') : t('reportSettings.logo.file')}
            hint={t('reportSettings.logo.hint')}
            error={problem}
            className="w-96 max-w-full"
            required
          >
            {(control) => (
              <Input
                {...control}
                type="file"
                accept="image/png"
                disabled={pending}
                onChange={(event) => {
                  setProblem(undefined);
                  setFile(event.target.files?.[0]);
                }}
              />
            )}
          </Field>
          <div className="flex flex-wrap gap-3">
            <Button type="submit" disabled={pending}>
              {upload.isPending ? t('reportSettings.saving') : t('reportSettings.logo.upload')}
            </Button>
            {settings.logo ? (
              <Button
                variant="secondary"
                disabled={pending}
                onClick={() => {
                  upload.reset();
                  remove.mutate({ headers });
                }}
              >
                {remove.isPending ? t('reportSettings.saving') : t('reportSettings.logo.remove')}
              </Button>
            ) : null}
          </div>
        </form>
        <div className="flex flex-col items-start gap-1">
          <Button asChild variant="secondary">
            <a href={getGetSampleReportUrl()} target="_blank" rel="noopener noreferrer">
              {t('reportSettings.sample')}
            </a>
          </Button>
          <p className="max-w-prose text-sm text-muted-foreground">{t('reportSettings.sampleHint')}</p>
        </div>
      </CardContent>
    </Card>
  );
}

/** Why [file] can't be the logo, before it is sent; undefined when it can. The server checks its bytes. */
function refusalOf(file: File | undefined) {
  if (file === undefined) return 'reportSettings.logo.problems.missing';
  if (file.type !== 'image/png') return 'reportSettings.logo.problems.type';
  return file.size > MAX_LOGO_BYTES ? 'reportSettings.logo.problems.size' : undefined;
}
