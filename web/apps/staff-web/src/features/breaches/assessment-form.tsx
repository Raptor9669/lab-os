import {
  type Breach,
  type BreachAssessing,
  BreachConsequence,
  BreachData,
  BreachKind,
  BreachMeasure,
  BreachStep,
  useAssessBreach,
} from '@labos/api-client/consent';
import { formatDateTime } from '@labos/i18n';
import { Button, Card, CardContent, CardHeader, ChoiceGroup, Field, Input, Select, Textarea } from '@labos/ui';
import { type Ref, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { assessmentTag, useBreachChanged } from './breach-cache';

const MAX_TEXT = 2000;
const MAX_FACTS = 4000;
const MAX_AFFECTED = 100_000_000;
const WHOLE_NUMBER = /^\d+$/;

type Answer = 'yes' | 'no';
type Codes = 'data' | 'consequences' | 'measures' | 'steps';
type Texts = 'impact' | 'mitigation' | 'facts' | 'findings' | 'remedial';

interface AssessmentValues {
  personalData: Answer | undefined;
  certIn: Answer | undefined;
  kind: BreachKind | '';
  affectedEstimate: string;
  data: ReadonlySet<string>;
  consequences: ReadonlySet<string>;
  measures: ReadonlySet<string>;
  steps: ReadonlySet<string>;
  impact: string;
  mitigation: string;
  facts: string;
  findings: string;
  remedial: string;
}

type AssessmentProblems = Partial<
  Record<'personalData' | 'certIn' | 'kind' | 'data' | 'affectedEstimate' | 'impact', string>
>;

const CODES: Record<Codes, readonly string[]> = {
  data: Object.values(BreachData),
  consequences: Object.values(BreachConsequence),
  measures: Object.values(BreachMeasure),
  steps: Object.values(BreachStep),
};

const TEXTS: { field: Texts; rows: number; max: number }[] = [
  { field: 'impact', rows: 3, max: MAX_TEXT },
  { field: 'mitigation', rows: 3, max: MAX_TEXT },
  { field: 'facts', rows: 5, max: MAX_FACTS },
  { field: 'findings', rows: 3, max: MAX_TEXT },
  { field: 'remedial', rows: 3, max: MAX_TEXT },
];

function valuesOf(breach: Breach): AssessmentValues {
  const latest = breach.assessment;
  const answer = (value: boolean | undefined): Answer | undefined =>
    value === undefined ? undefined : value ? 'yes' : 'no';
  return {
    personalData: answer(latest?.personalData),
    certIn: answer(latest?.certIn),
    kind: latest?.kind ?? '',
    affectedEstimate: latest?.affectedEstimate === undefined ? '' : String(latest.affectedEstimate),
    data: new Set(latest?.data ?? []),
    consequences: new Set(latest?.consequences ?? []),
    measures: new Set(latest?.measures ?? []),
    steps: new Set(latest?.steps ?? []),
    impact: latest?.impact ?? '',
    mitigation: latest?.mitigation ?? '',
    facts: latest?.facts ?? '',
    findings: latest?.findings ?? '',
    remedial: latest?.remedial ?? '',
  };
}

/**
 * The incident's assessment (ADR-034): whether it is a personal data breach and must be reported
 * to CERT-In, and what the notices say of it. Each save is a new version; one made by someone else
 * meanwhile is never overwritten.
 */
export function AssessmentForm({ breach }: { breach: Breach }) {
  const { t } = useTranslation('consent');
  const clock = useLabClock();
  const titleId = useId();
  const changed = useBreachChanged();
  const [values, setValues] = useState(() => valuesOf(breach));
  const [problems, setProblems] = useState<AssessmentProblems>({});
  const personalDataInput = useRef<HTMLInputElement>(null);
  const certInInput = useRef<HTMLInputElement>(null);
  const kindInput = useRef<HTMLSelectElement>(null);
  const dataInput = useRef<HTMLInputElement>(null);
  const affectedInput = useRef<HTMLInputElement>(null);
  const impactInput = useRef<HTMLTextAreaElement>(null);
  const assess = useAssessBreach({ mutation: { onSuccess: changed } });
  const personal = values.personalData === 'yes';
  const open = breach.closure === undefined;
  const latest = breach.assessment;

  const set = <K extends keyof AssessmentValues>(field: K, value: AssessmentValues[K]) => {
    setValues((current) => ({ ...current, [field]: value }));
  };

  const submit = () => {
    const estimate = values.affectedEstimate.trim();
    const found: AssessmentProblems = {
      ...(values.personalData === undefined ? { personalData: t('breaches.assessment.answerRequired') } : {}),
      ...(values.certIn === undefined ? { certIn: t('breaches.assessment.answerRequired') } : {}),
      ...(values.kind === '' ? { kind: t('breaches.assessment.kindRequired') } : {}),
      ...(personal && values.data.size === 0 ? { data: t('breaches.assessment.dataRequired') } : {}),
      ...(personal && (!WHOLE_NUMBER.test(estimate) || Number(estimate) > MAX_AFFECTED)
        ? { affectedEstimate: t('breaches.assessment.affectedRequired') }
        : {}),
      ...(personal && values.impact.trim() === '' ? { impact: t('breaches.assessment.impactRequired') } : {}),
    };
    setProblems(found);
    const inputs: [keyof AssessmentProblems, { current: HTMLElement | null }][] = [
      ['personalData', personalDataInput],
      ['certIn', certInInput],
      ['kind', kindInput],
      ['data', dataInput],
      ['affectedEstimate', affectedInput],
      ['impact', impactInput],
    ];
    const first = inputs.find(([field]) => found[field] !== undefined);
    if (first !== undefined || values.kind === '') {
      first?.[1].current?.focus();
      return;
    }
    const text = (field: Texts) => (values[field].trim() === '' ? {} : { [field]: values[field].trim() });
    const codes = <T extends string>(field: Codes): T[] =>
      CODES[field].filter((code) => values[field].has(code)) as T[];
    const data: BreachAssessing = {
      personalData: personal,
      certIn: values.certIn === 'yes',
      kind: values.kind,
      ...(personal
        ? { data: codes<BreachData>('data'), affectedEstimate: Number(estimate), steps: codes<BreachStep>('steps') }
        : {}),
      consequences: codes<BreachConsequence>('consequences'),
      measures: codes<BreachMeasure>('measures'),
      ...TEXTS.reduce((all, { field }) => ({ ...all, ...text(field) }), {}),
    };
    assess.mutate({ breachId: breach.id, data, headers: { 'If-Match': assessmentTag(breach) } });
  };

  return (
    <Card aria-labelledby={titleId}>
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('breaches.assessment.title')}
        </h2>
        <p className="text-sm text-muted-foreground">
          {latest === undefined
            ? t('breaches.assessment.none')
            : t('breaches.assessment.latest', {
                version: latest.version,
                date: formatDateTime(latest.assessedAt, clock),
              })}
        </p>
      </CardHeader>
      <CardContent>
        <form
          noValidate
          className="flex max-w-3xl flex-col gap-6"
          onSubmit={(event) => {
            event.preventDefault();
            submit();
          }}
        >
          <fieldset disabled={!open} className="flex flex-col gap-6">
            <ChoiceGroup
              name="personalData"
              legend={t('breaches.assessment.personalData')}
              choices={yesNo(t)}
              value={values.personalData}
              onChange={(value) => {
                set('personalData', value);
              }}
              error={problems.personalData}
              inputRef={personalDataInput}
            />
            <p className="-mt-4 text-sm text-muted-foreground">{t('breaches.assessment.personalDataHint')}</p>
            <ChoiceGroup
              name="certIn"
              legend={t('breaches.assessment.certIn')}
              choices={yesNo(t)}
              value={values.certIn}
              onChange={(value) => {
                set('certIn', value);
              }}
              error={problems.certIn}
              inputRef={certInInput}
            />
            <p className="-mt-4 text-sm text-muted-foreground">{t('breaches.assessment.certInHint')}</p>
            <Field id="kind" label={t('breaches.assessment.kind')} error={problems.kind} required>
              {(control) => (
                <Select
                  {...control}
                  ref={kindInput}
                  className="max-w-md"
                  value={values.kind}
                  onChange={(event) => {
                    set('kind', event.target.value as BreachKind | '');
                  }}
                >
                  <option value="">{t('breaches.assessment.choose')}</option>
                  {Object.values(BreachKind).map((kind) => (
                    <option key={kind} value={kind}>
                      {t(`breaches.codes.kind.${kind}`)}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
            {personal ? (
              <>
                <CodeChecklist
                  legend={t('breaches.assessment.codes.data')}
                  codes={Object.values(BreachData)}
                  label={(code) => t(`breaches.codes.data.${code}`)}
                  ticked={values.data}
                  onChange={(ticked) => {
                    set('data', ticked);
                  }}
                  error={problems.data}
                  inputRef={dataInput}
                />
                <Field
                  id="affectedEstimate"
                  label={t('breaches.assessment.affectedEstimate')}
                  hint={t('breaches.assessment.affectedEstimateHint')}
                  error={problems.affectedEstimate}
                  required
                >
                  {(control) => (
                    <Input
                      {...control}
                      ref={affectedInput}
                      inputMode="numeric"
                      className="max-w-40"
                      value={values.affectedEstimate}
                      onChange={(event) => {
                        set('affectedEstimate', event.target.value);
                      }}
                    />
                  )}
                </Field>
              </>
            ) : null}
            <CodeChecklist
              legend={t('breaches.assessment.codes.consequences')}
              codes={Object.values(BreachConsequence)}
              label={(code) => t(`breaches.codes.consequences.${code}`)}
              ticked={values.consequences}
              onChange={(ticked) => {
                set('consequences', ticked);
              }}
            />
            <CodeChecklist
              legend={t('breaches.assessment.codes.measures')}
              codes={Object.values(BreachMeasure)}
              label={(code) => t(`breaches.codes.measures.${code}`)}
              ticked={values.measures}
              onChange={(ticked) => {
                set('measures', ticked);
              }}
            />
            {personal ? (
              <CodeChecklist
                legend={t('breaches.assessment.codes.steps')}
                codes={Object.values(BreachStep)}
                label={(code) => t(`breaches.codes.steps.${code}`)}
                ticked={values.steps}
                onChange={(ticked) => {
                  set('steps', ticked);
                }}
              />
            ) : null}
            {TEXTS.map(({ field, rows, max }) => (
              <Field
                key={field}
                id={field}
                label={t(`breaches.assessment.texts.${field}`)}
                hint={t(`breaches.assessment.hints.${field}`)}
                error={field === 'impact' ? problems.impact : undefined}
                required={field === 'impact' && personal}
              >
                {(control) => (
                  <Textarea
                    {...control}
                    ref={field === 'impact' ? impactInput : undefined}
                    rows={rows}
                    maxLength={max}
                    value={values[field]}
                    onChange={(event) => {
                      set(field, event.target.value);
                    }}
                  />
                )}
              </Field>
            ))}
          </fieldset>
          {assess.error === null ? null : <ProblemAlert problem={assess.error} />}
          {open ? (
            <Button type="submit" className="w-fit" disabled={assess.isPending}>
              {assess.isPending
                ? t('breaches.assessment.saving')
                : t('breaches.assessment.save', { version: (latest?.version ?? 0) + 1 })}
            </Button>
          ) : null}
        </form>
      </CardContent>
    </Card>
  );
}

function yesNo(t: (key: 'breaches.assessment.yes' | 'breaches.assessment.no') => string) {
  return [
    { value: 'yes' as const, label: t('breaches.assessment.yes') },
    { value: 'no' as const, label: t('breaches.assessment.no') },
  ];
}

interface CodeChecklistProps<T extends string> {
  legend: string;
  codes: readonly T[];
  label: (code: T) => string;
  ticked: ReadonlySet<string>;
  onChange: (ticked: ReadonlySet<string>) => void;
  error?: string | undefined;
  inputRef?: Ref<HTMLInputElement>;
}

/** The codes of one kind the notices name, such as the personal data involved: tick each that applies. */
function CodeChecklist<T extends string>({
  legend,
  codes,
  label,
  ticked,
  onChange,
  error,
  inputRef,
}: CodeChecklistProps<T>) {
  const errorId = useId();
  return (
    <fieldset aria-describedby={error === undefined ? undefined : errorId} className="flex flex-col gap-2">
      <legend className="mb-1 font-semibold">{legend}</legend>
      {error === undefined ? null : (
        <p id={errorId} className="text-sm font-medium text-danger">
          {error}
        </p>
      )}
      {codes.map((code, index) => (
        <label key={code} className="flex cursor-pointer items-start gap-3 rounded-md bg-muted px-3 py-2">
          <input
            ref={index === 0 ? inputRef : undefined}
            type="checkbox"
            className="mt-0.5 size-5 shrink-0 accent-primary"
            checked={ticked.has(code)}
            aria-invalid={error === undefined ? undefined : true}
            onChange={(event) => {
              const next = new Set(ticked);
              if (event.target.checked) next.add(code);
              else next.delete(code);
              onChange(next);
            }}
          />
          <span>{label(code)}</span>
        </label>
      ))}
    </fieldset>
  );
}
