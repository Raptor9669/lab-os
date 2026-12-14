import { newIdempotencyKey } from '@labos/api-client';
import { type Breach, type BreachReport, getListBreachesQueryKey, useReportBreach } from '@labos/api-client/consent';
import { formatDateTimeInput, parseDateTime } from '@labos/i18n';
import { Alert, Button, Field, Input, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { ConsentPermissions } from '../privacy-notice/permissions';
import { TimeField, timeProblem } from './time-field';

const MAX_SUMMARY = 200;
const MAX_DESCRIPTION = 4000;
const MAX_LOCATION = 500;

export function ReportBreachPage() {
  return (
    <ScreenAccess permission={ConsentPermissions.reportBreach}>
      <Report />
    </ScreenAccess>
  );
}

interface ReportForm {
  summary: string;
  description: string;
  awareAt: string;
  occurredFrom: string;
  occurredUntil: string;
  location: string;
  drill: boolean;
}

type ReportProblems = Partial<Record<keyof ReportForm, string>>;

const blank = (): ReportForm => ({
  summary: '',
  description: '',
  awareAt: formatDateTimeInput(new Date()),
  occurredFrom: '',
  occurredUntil: '',
  location: '',
  drill: false,
});

/**
 * Reporting a suspected breach, which anyone on staff can do the moment they notice one (guide §19,
 * 1a.4; ADR-034). The lab admin works it from the breach register; a drill only the admin reports.
 */
function Report() {
  const { t } = useTranslation(['consent', 'common']);
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const canManage = useCan(ConsentPermissions.manageBreaches);
  const [form, setForm] = useState(blank);
  const [problems, setProblems] = useState<ReportProblems>({});
  const [reported, setReported] = useState<Breach>();
  const attempt = useRef<{ body: string; key: string }>(undefined);
  const summaryInput = useRef<HTMLInputElement>(null);
  const descriptionInput = useRef<HTMLTextAreaElement>(null);
  const awareAtInput = useRef<HTMLInputElement>(null);
  const occurredFromInput = useRef<HTMLInputElement>(null);
  const occurredUntilInput = useRef<HTMLInputElement>(null);
  const report = useReportBreach({
    mutation: {
      onSuccess: (breach) => {
        void queryClient.invalidateQueries({ queryKey: getListBreachesQueryKey() });
        if (canManage) void navigate({ to: '/breaches/$breachId', params: { breachId: breach.id } });
        else setReported(breach);
      },
    },
  });
  useDocumentTitle(t('breaches.report.title'));

  const set = <K extends keyof ReportForm>(field: K, value: ReportForm[K]) => {
    setForm((current) => ({ ...current, [field]: value }));
  };

  const submit = () => {
    const now = new Date();
    const timeMessage = (field: 'awareAt' | 'occurredFrom' | 'occurredUntil', required: boolean) => {
      const problem = timeProblem(form[field], now, required);
      return problem === undefined ? {} : { [field]: t(`breaches.time.${problem}`) };
    };
    const from = parseDateTime(form.occurredFrom);
    const until = parseDateTime(form.occurredUntil);
    const found: ReportProblems = {
      ...(form.summary.trim() === '' ? { summary: t('breaches.report.summaryRequired') } : {}),
      ...(form.description.trim() === '' ? { description: t('breaches.report.descriptionRequired') } : {}),
      ...timeMessage('awareAt', true),
      ...timeMessage('occurredFrom', false),
      ...timeMessage('occurredUntil', false),
      ...(from !== undefined && until !== undefined && new Date(until) < new Date(from)
        ? { occurredUntil: t('breaches.report.untilBeforeFrom') }
        : {}),
    };
    setProblems(found);
    const inputs: [keyof ReportProblems, { current: HTMLElement | null }][] = [
      ['summary', summaryInput],
      ['description', descriptionInput],
      ['awareAt', awareAtInput],
      ['occurredFrom', occurredFromInput],
      ['occurredUntil', occurredUntilInput],
    ];
    const first = inputs.find(([field]) => found[field] !== undefined);
    const awareAt = parseDateTime(form.awareAt);
    if (first !== undefined || awareAt === undefined) {
      first?.[1].current?.focus();
      return;
    }
    const data: BreachReport = {
      summary: form.summary.trim(),
      description: form.description.trim(),
      awareAt,
      drill: canManage && form.drill,
      ...(from === undefined ? {} : { occurredFrom: from }),
      ...(until === undefined ? {} : { occurredUntil: until }),
      ...(form.location.trim() === '' ? {} : { location: form.location.trim() }),
    };
    // The same report sent again, after a lost reply, is recorded once; a changed one is a new report.
    const body = JSON.stringify(data);
    if (attempt.current?.body !== body) attempt.current = { body, key: newIdempotencyKey() };
    report.mutate({ data, headers: { 'Idempotency-Key': attempt.current.key } });
  };

  if (reported !== undefined) {
    return (
      <div className="flex max-w-2xl flex-col gap-4">
        <h1 className="text-xl font-semibold">{t('breaches.report.title')}</h1>
        <Alert tone="success">{t('breaches.report.done', { summary: reported.summary })}</Alert>
        <Button
          className="w-fit"
          onClick={() => {
            setReported(undefined);
            setForm(blank());
            attempt.current = undefined;
            report.reset();
          }}
        >
          {t('breaches.report.another')}
        </Button>
      </div>
    );
  }

  return (
    <div className="flex max-w-2xl flex-col gap-6">
      <header className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('breaches.report.title')}</h1>
        <p className="text-muted-foreground">{t('breaches.report.intro')}</p>
      </header>
      <form
        noValidate
        className="flex flex-col gap-5"
        onSubmit={(event) => {
          event.preventDefault();
          submit();
        }}
      >
        <Field id="summary" label={t('breaches.report.summary')} error={problems.summary} required>
          {(control) => (
            <Input
              {...control}
              ref={summaryInput}
              maxLength={MAX_SUMMARY}
              value={form.summary}
              onChange={(event) => {
                set('summary', event.target.value);
              }}
            />
          )}
        </Field>
        <Field
          id="description"
          label={t('breaches.report.description')}
          hint={t('breaches.report.descriptionHint')}
          error={problems.description}
          required
        >
          {(control) => (
            <Textarea
              {...control}
              ref={descriptionInput}
              rows={6}
              maxLength={MAX_DESCRIPTION}
              value={form.description}
              onChange={(event) => {
                set('description', event.target.value);
              }}
            />
          )}
        </Field>
        <TimeField
          id="awareAt"
          label={t('breaches.report.awareAt')}
          value={form.awareAt}
          onChange={(value) => {
            set('awareAt', value);
          }}
          error={problems.awareAt}
          required
          inputRef={awareAtInput}
        />
        <div className="flex flex-wrap gap-6">
          <TimeField
            id="occurredFrom"
            label={t('breaches.report.occurredFrom')}
            value={form.occurredFrom}
            onChange={(value) => {
              set('occurredFrom', value);
            }}
            error={problems.occurredFrom}
            inputRef={occurredFromInput}
          />
          <TimeField
            id="occurredUntil"
            label={t('breaches.report.occurredUntil')}
            value={form.occurredUntil}
            onChange={(value) => {
              set('occurredUntil', value);
            }}
            error={problems.occurredUntil}
            inputRef={occurredUntilInput}
          />
        </div>
        <Field id="location" label={t('breaches.report.location')} hint={t('breaches.report.locationHint')}>
          {(control) => (
            <Input
              {...control}
              maxLength={MAX_LOCATION}
              value={form.location}
              onChange={(event) => {
                set('location', event.target.value);
              }}
            />
          )}
        </Field>
        {canManage ? (
          <label className="flex cursor-pointer items-start gap-3 rounded-md bg-muted px-3 py-3 has-checked:bg-info-soft">
            <input
              type="checkbox"
              className="mt-0.5 size-5 shrink-0 accent-primary"
              checked={form.drill}
              onChange={(event) => {
                set('drill', event.target.checked);
              }}
            />
            <span>{t('breaches.report.drill')}</span>
          </label>
        ) : null}
        {report.error === null ? null : <ProblemAlert problem={report.error} />}
        <Button type="submit" className="w-fit" disabled={report.isPending}>
          {report.isPending ? t('breaches.report.submitting') : t('breaches.report.submit')}
        </Button>
      </form>
    </div>
  );
}
