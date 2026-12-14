import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import { getListLabsQueryKey, type LabSetUp, useListPlans, useSetUpLab } from '@labos/api-client/saas';
import { formatDate, parseDate, todayInIst } from '@labos/i18n';
import { Button, Field, Input, Select } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { type ComponentProps, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert, useProblemMessage } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { LabPermissions } from './permissions';

export function SetUpLabPage() {
  return (
    <ScreenAccess permission={LabPermissions.setUp}>
      <SetUp />
    </ScreenAccess>
  );
}

interface SetUpForm {
  slug: string;
  legalName: string;
  displayName: string;
  siteCode: string;
  siteName: string;
  stateCode: string;
  pincode: string;
  adminName: string;
  adminEmail: string;
  plan: string;
  renewsOn: string;
}

type SetUpField = keyof SetUpForm;
type SetUpProblems = Partial<Record<SetUpField, string>>;

/** The order fields appear in, which is the order the first one to fix is found in. */
const FIELDS: readonly SetUpField[] = [
  'slug',
  'legalName',
  'displayName',
  'siteCode',
  'siteName',
  'stateCode',
  'pincode',
  'adminName',
  'adminEmail',
  'plan',
  'renewsOn',
];

// The same rules as the contract's, so most mistakes are caught before the request.
const SLUG = /^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$/;
const SITE_CODE = /^[A-Z][A-Z0-9]{1,5}$/;
const STATE_CODE = /^IN-[A-Z]{2}$/;
const PINCODE = /^[1-9][0-9]{5}$/;
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

const MAX_LEGAL_NAME = 200;
const MAX_NAME = 100;
const MAX_EMAIL = 254;
const MAX_SLUG = 63;

/** A year from today, the usual paid term, as typed dates are (DD-MM-YYYY). */
function aYearFromToday(): string {
  const [year = '', month = '', day = ''] = todayInIst().split('-');
  const sameDay = month === '02' && day === '29' ? '28' : day;
  return formatDate(`${String(Number(year) + 1)}-${month}-${sameDay}`);
}

const blank = (): SetUpForm => ({
  slug: '',
  legalName: '',
  displayName: '',
  siteCode: 'MAIN',
  siteName: '',
  stateCode: '',
  pincode: '',
  adminName: '',
  adminEmail: '',
  plan: '',
  renewsOn: aYearFromToday(),
});

/**
 * Setting a lab up (guide §24.2, ADR-035): the lab, its first site, its lab admin and its plan, in
 * one request. The same request sent again, after a lost reply, sets the lab up once.
 */
function SetUp() {
  const { t } = useTranslation(['ops', 'common']);
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const problemMessage = useProblemMessage();
  const plans = useListPlans();
  const [form, setForm] = useState(blank);
  const [problems, setProblems] = useState<SetUpProblems>({});
  const attempt = useRef<{ body: string; key: string }>(undefined);
  const setUp = useSetUpLab({
    mutation: {
      onSuccess: (lab) => {
        void queryClient.invalidateQueries({ queryKey: getListLabsQueryKey() });
        void navigate({ to: '/labs/$labId', params: { labId: lab.id }, state: { justSetUp: true } });
      },
      onError: (problem) => {
        // A taken address is the operator's to change; anything else shows above the button.
        if (problem.code === 'PLATFORM_TENANT_SLUG_TAKEN') {
          setProblems({ slug: problemMessage(problem) });
          document.getElementById('slug')?.focus();
        }
      },
    },
  });
  useDocumentTitle(t('setUp.title'));

  const plan = form.plan === '' ? (plans.data?.items[0]?.plan ?? '') : form.plan;
  // What the chosen plan includes, so the operator sees what the lab gets.
  const offer = plans.data?.items.find((candidate) => candidate.plan === plan);
  const planHint =
    offer === undefined
      ? undefined
      : offer.features.length === 0
        ? t('setUp.planPrivacyOnly')
        : t('setUp.planFeatures', { features: offer.features.join(', ') });
  const set = (field: SetUpField, value: string) => {
    setForm((current) => ({ ...current, [field]: value }));
  };

  const submit = () => {
    const renewsOn = parseDate(form.renewsOn);
    const values = { ...form, plan };
    const required = (field: SetUpField) => (values[field].trim() === '' ? t('setUp.problems.required') : undefined);
    const mismatch = (field: SetUpField, pattern: RegExp, message: string) =>
      required(field) ?? (pattern.test(values[field].trim()) ? undefined : message);
    const found: SetUpProblems = Object.fromEntries(
      Object.entries({
        slug: mismatch('slug', SLUG, t('setUp.problems.slug')),
        legalName: required('legalName'),
        displayName: required('displayName'),
        siteCode: mismatch('siteCode', SITE_CODE, t('setUp.problems.siteCode')),
        siteName: required('siteName'),
        stateCode: mismatch('stateCode', STATE_CODE, t('setUp.problems.stateCode')),
        pincode: mismatch('pincode', PINCODE, t('setUp.problems.pincode')),
        adminName: required('adminName'),
        adminEmail: mismatch('adminEmail', EMAIL, t('setUp.problems.email')),
        plan: required('plan'),
        renewsOn: renewsOn === undefined || renewsOn <= todayInIst() ? t('setUp.problems.renewsOn') : undefined,
      }).filter(([, message]) => message !== undefined),
    );
    setProblems(found);
    const first = FIELDS.find((field) => found[field] !== undefined);
    if (first !== undefined || renewsOn === undefined) {
      if (first !== undefined) document.getElementById(first)?.focus();
      return;
    }
    const data: LabSetUp = {
      slug: values.slug.trim(),
      legalName: values.legalName.trim(),
      displayName: values.displayName.trim(),
      site: {
        code: values.siteCode.trim(),
        name: values.siteName.trim(),
        stateCode: values.stateCode.trim(),
        pincode: values.pincode.trim(),
      },
      admin: { displayName: values.adminName.trim(), email: values.adminEmail.trim() },
      plan,
      renewsOn,
    };
    // The same lab sent again, after a lost reply, is set up once; a changed one is a new request.
    const body = JSON.stringify(data);
    if (attempt.current?.body !== body) attempt.current = { body, key: newIdempotencyKey() };
    setUp.mutate({ data, headers: { 'Idempotency-Key': attempt.current.key } });
  };

  const text = (
    field: SetUpField,
    props: Omit<ComponentProps<typeof TextField>, 'id' | 'value' | 'onChange' | 'error'>,
  ) => (
    <TextField
      {...props}
      id={field}
      value={form[field]}
      error={problems[field]}
      onChange={(value) => {
        set(field, value);
      }}
    />
  );

  const shownProblem =
    setUp.error instanceof ApiProblem && setUp.error.code !== 'PLATFORM_TENANT_SLUG_TAKEN' ? setUp.error : undefined;
  return (
    <div className="flex max-w-2xl flex-col gap-6">
      <header className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('setUp.title')}</h1>
        <p className="text-muted-foreground">{t('setUp.intro')}</p>
      </header>
      <form
        noValidate
        className="flex flex-col gap-6"
        onSubmit={(event) => {
          event.preventDefault();
          submit();
        }}
      >
        <fieldset className="flex flex-col gap-4">
          <legend className="mb-2 font-medium">{t('setUp.lab')}</legend>
          {text('slug', { label: t('setUp.slug'), hint: t('setUp.slugHint'), maxLength: MAX_SLUG, mono: true })}
          {text('legalName', {
            label: t('setUp.legalName'),
            hint: t('setUp.legalNameHint'),
            maxLength: MAX_LEGAL_NAME,
          })}
          {text('displayName', { label: t('setUp.displayName'), maxLength: MAX_NAME })}
        </fieldset>
        <fieldset className="flex flex-col gap-4">
          <legend className="mb-2 font-medium">{t('setUp.site')}</legend>
          {text('siteCode', { label: t('setUp.siteCode'), hint: t('setUp.siteCodeHint'), maxLength: 6, mono: true })}
          {text('siteName', { label: t('setUp.siteName'), maxLength: MAX_NAME })}
          {text('stateCode', { label: t('setUp.stateCode'), hint: t('setUp.stateCodeHint'), maxLength: 5, mono: true })}
          {text('pincode', { label: t('setUp.pincode'), maxLength: 6, inputMode: 'numeric' })}
        </fieldset>
        <fieldset className="flex flex-col gap-4">
          <legend className="mb-2 font-medium">{t('setUp.admin')}</legend>
          {text('adminName', { label: t('setUp.adminName'), maxLength: MAX_NAME })}
          {text('adminEmail', {
            label: t('setUp.adminEmail'),
            hint: t('setUp.adminEmailHint'),
            maxLength: MAX_EMAIL,
            type: 'email',
          })}
        </fieldset>
        <fieldset className="flex flex-col gap-4">
          <legend className="mb-2 font-medium">{t('setUp.plan')}</legend>
          {plans.isError ? <ProblemAlert problem={plans.error} onRetry={() => void plans.refetch()} /> : null}
          <Field id="plan" label={t('setUp.plan')} hint={planHint} error={problems.plan} required>
            {(control) => (
              <Select
                {...control}
                value={plan}
                disabled={plans.isPending}
                onChange={(event) => {
                  set('plan', event.target.value);
                }}
              >
                {plans.data?.items.map((offer) => (
                  <option key={offer.plan} value={offer.plan}>
                    {t('setUp.planChoice', { plan: offer.plan, tier: offer.tier })}
                  </option>
                ))}
              </Select>
            )}
          </Field>
          {text('renewsOn', {
            label: t('setUp.renewsOn'),
            hint: t('setUp.renewsOnHint'),
            maxLength: 10,
            inputMode: 'numeric',
          })}
        </fieldset>
        {shownProblem === undefined ? null : <ProblemAlert problem={shownProblem} />}
        <Button type="submit" className="w-fit" disabled={setUp.isPending}>
          {setUp.isPending ? t('setUp.submitting') : t('setUp.submit')}
        </Button>
      </form>
    </div>
  );
}

interface TextFieldProps {
  id: string;
  label: string;
  hint?: string | undefined;
  error?: string | undefined;
  value: string;
  onChange: (value: string) => void;
  maxLength: number;
  mono?: boolean;
  type?: 'text' | 'email';
  inputMode?: 'numeric';
}

function TextField({
  id,
  label,
  hint,
  error,
  value,
  onChange,
  maxLength,
  mono = false,
  type = 'text',
  inputMode,
}: TextFieldProps) {
  return (
    <Field id={id} label={label} hint={hint} error={error} required>
      {(control) => (
        <Input
          {...control}
          type={type}
          value={value}
          maxLength={maxLength}
          spellCheck={false}
          autoComplete="off"
          className={mono ? 'font-mono' : undefined}
          {...(inputMode === undefined ? {} : { inputMode })}
          onChange={(event) => {
            onChange(event.target.value);
          }}
        />
      )}
    </Field>
  );
}
