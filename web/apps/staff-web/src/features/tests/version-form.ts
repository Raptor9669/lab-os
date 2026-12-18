import {
  type Answer,
  type BaseTest,
  Department,
  type NewTest,
  type ParameterForm,
  RangeSex,
  type ReferenceRange,
  type TestVersion,
  type TestVersionForm,
  Tube,
} from '@labos/api-client/catalog';
import type { resources } from '@labos/i18n';
import { z } from 'zod';

/**
 * The rules of a version of a test, as the server has them (catalog contract, TestContentRules,
 * ADR-037). The server checks again, and alone checks what needs the whole catalogue, such as
 * overlapping ranges; these let the lab fix the rest before sending.
 */

export type ValidationKey = keyof (typeof resources)['en']['catalog']['tests']['validation'];

export const limits = {
  code: 16,
  name: 100,
  method: 100,
  preparation: 500,
  hours: 720,
  parameters: 60,
  ranges: 20,
  decimals: 4,
  source: 200,
  ageDays: 54_750,
  minAnswers: 2,
  maxAnswers: 20,
  answer: 40,
  deltaPercent: 1000,
  deltaDays: 365,
  formula: 200,
} as const;

/** How the bench enters a parameter without a unit (ADR-067): as free text, from its answer list, or as a narrative. */
export type Entry = 'text' | 'answers' | 'narrative';
export const ENTRIES: readonly Entry[] = ['text', 'answers', 'narrative'];

export interface AnswerValues {
  label: string;
  abnormal: boolean;
}

export type AgeUnit = 'years' | 'months' | 'days';
export const AGE_UNITS: readonly AgeUnit[] = ['years', 'months', 'days'];

/** A month and a year in days, as ADR-037 converts them; the server keeps ages in days only. */
const DAYS_IN: Record<AgeUnit, number> = { years: 365.25, months: 30.4375, days: 1 };

/** [value] [unit]s of age in days, rounded: 18 years is 6575 days. */
export function toDays(value: number, unit: AgeUnit): number {
  return Math.round(value * DAYS_IN[unit]);
}

/** [days] of age in the largest unit that gives them back exactly: 6575 days as 18 years. */
export function fromDays(days: number): { value: number; unit: AgeUnit } {
  for (const unit of ['years', 'months'] as const) {
    const value = Math.round(days / DAYS_IN[unit]);
    if (toDays(value, unit) === days) return { value, unit };
  }
  return { value: days, unit: 'days' };
}

export interface RangeValues {
  sex: RangeSex;
  fromValue: string;
  fromUnit: AgeUnit;
  toValue: string;
  toUnit: AgeUnit;
  low: string;
  high: string;
  /** Beyond these a value is critical and opens a critical alert (ADR-068); blank for none. */
  criticalLow: string;
  criticalHigh: string;
  source: string;
}

/**
 * A parameter's delta rule (ADR-070): checked when [on], with the largest change in its unit, as a
 * percent of the last value, or both, within some days, and its source.
 */
export interface DeltaValues {
  on: boolean;
  maxChange: string;
  maxPercent: string;
  withinDays: string;
  source: string;
}

/** A calculated parameter's formula on others of its version, and its source (ADR-071); calculated when [on]. */
export interface CalculationValues {
  on: boolean;
  formula: string;
  source: string;
}

export interface ParameterValues {
  code: string;
  name: string;
  /** The base test picked, whose unit decides whether the parameter has decimals and ranges. */
  baseTest: BaseTest | null;
  decimals: string;
  ranges: RangeValues[];
  /** For a parameter without a unit: how the bench enters it, and its answers when from a list. */
  entry: Entry;
  answers: AnswerValues[];
  /** For a parameter with a unit: how much a value may change from the patient's last. */
  delta: DeltaValues;
  /** For a parameter with a unit: how it is worked out from others, when it is. */
  calculation: CalculationValues;
}

export interface VersionValues {
  /** The test's code: entered for a new test, and fixed for a draft, whose form doesn't show it. */
  code: string;
  name: string;
  department: Department | '';
  method: string;
  tube: Tube | '';
  routineHours: string;
  urgentHours: string;
  preparation: string;
  /** A sensitive test, such as HIV or a genetic test: its report never goes out by WhatsApp or SMS on its own (plan §3.5). */
  sensitive: boolean;
  parameters: ParameterValues[];
}

export const emptyRange = (): RangeValues => ({
  sex: RangeSex.any,
  fromValue: '0',
  fromUnit: 'years',
  toValue: '',
  toUnit: 'years',
  low: '',
  high: '',
  criticalLow: '',
  criticalHigh: '',
  source: '',
});

export const emptyAnswer = (): AnswerValues => ({ label: '', abnormal: false });

export const noDelta = (): DeltaValues => ({ on: false, maxChange: '', maxPercent: '', withinDays: '', source: '' });

export const noCalculation = (): CalculationValues => ({ on: false, formula: '', source: '' });

export const emptyParameter = (): ParameterValues => ({
  code: '',
  name: '',
  baseTest: null,
  decimals: '',
  ranges: [],
  entry: 'text',
  answers: [],
  delta: noDelta(),
  calculation: noCalculation(),
});

/** How a saved parameter is entered: from its answers, as a narrative, or as text. */
function entryOf(answers: Answer[] | undefined, narrative: boolean | undefined): Entry {
  if (answers !== undefined && answers.length > 0) return 'answers';
  return narrative === true ? 'narrative' : 'text';
}

export const emptyVersion = (): VersionValues => ({
  code: '',
  name: '',
  department: '',
  method: '',
  tube: '',
  routineHours: '',
  urgentHours: '',
  preparation: '',
  sensitive: false,
  parameters: [emptyParameter()],
});

/** The form for a change to test [code]'s [version]: its draft, or the active version a draft starts from. */
export function valuesOf(code: string, version: TestVersion): VersionValues {
  return {
    code,
    name: version.name,
    // A version saved before tests named their department has none: the lab chooses one for the change.
    department: version.department ?? '',
    method: version.method ?? '',
    tube: version.tube,
    routineHours: String(version.turnaroundHours.routine),
    urgentHours: version.turnaroundHours.urgent === undefined ? '' : String(version.turnaroundHours.urgent),
    preparation: version.preparation ?? '',
    sensitive: version.sensitive,
    parameters: version.parameters.map((parameter) => ({
      code: parameter.code,
      name: parameter.name,
      baseTest: parameter.baseTest,
      decimals: parameter.decimals === undefined ? '' : String(parameter.decimals),
      ranges: parameter.ranges.map(rangeValuesOf),
      entry: entryOf(parameter.answers, parameter.narrative),
      answers: (parameter.answers ?? []).map((answer) => ({ label: answer.label, abnormal: answer.abnormal })),
      delta:
        parameter.delta === undefined
          ? noDelta()
          : {
              on: true,
              maxChange: parameter.delta.maxChange === undefined ? '' : String(parameter.delta.maxChange),
              maxPercent: parameter.delta.maxPercent === undefined ? '' : String(parameter.delta.maxPercent),
              withinDays: String(parameter.delta.withinDays),
              source: parameter.delta.source,
            },
      calculation:
        parameter.calculation === undefined
          ? noCalculation()
          : { on: true, formula: parameter.calculation.formula, source: parameter.calculation.source },
    })),
  };
}

function rangeValuesOf(range: ReferenceRange): RangeValues {
  const from = fromDays(range.ageFromDays);
  const to = range.ageToDays === undefined ? undefined : fromDays(range.ageToDays);
  return {
    sex: range.sex,
    fromValue: String(from.value),
    fromUnit: from.unit,
    toValue: to === undefined ? '' : String(to.value),
    toUnit: to?.unit ?? 'years',
    low: range.low === undefined ? '' : String(range.low),
    high: range.high === undefined ? '' : String(range.high),
    criticalLow: range.criticalLow === undefined ? '' : String(range.criticalLow),
    criticalHigh: range.criticalHigh === undefined ? '' : String(range.criticalHigh),
    source: range.source,
  };
}

const TEST_CODE = /^[A-Za-z0-9][A-Za-z0-9-]{0,15}$/;
const PARAMETER_CODE = /^[A-Za-z][A-Za-z0-9-]{0,15}$/;
const WHOLE_NUMBER = /^\d{1,6}$/;
/** A limit as the server takes it: under a billion, with up to four decimals. */
const LIMIT = /^-?\d{1,9}(?:\.\d{1,4})?$/;

const text = (max: number) => z.string().trim().max(max, 'tooLong');
const required = (max: number) => text(max).min(1, 'required');
const whole = (text: string): number | undefined => (WHOLE_NUMBER.test(text.trim()) ? Number(text.trim()) : undefined);

const rangeShape = z
  .object({
    sex: z.enum(RangeSex),
    fromValue: z.string(),
    fromUnit: z.enum(['years', 'months', 'days']),
    toValue: z.string(),
    toUnit: z.enum(['years', 'months', 'days']),
    low: z.string().trim(),
    high: z.string().trim(),
    criticalLow: z.string().trim(),
    criticalHigh: z.string().trim(),
    source: required(limits.source),
  })
  .superRefine((range, context) => {
    const from = whole(range.fromValue);
    const fromDays = from === undefined ? undefined : toDays(from, range.fromUnit);
    if (fromDays === undefined || fromDays >= limits.ageDays) {
      context.addIssue({ code: 'custom', path: ['fromValue'], message: 'age' });
    }
    if (range.toValue.trim() !== '') {
      const to = whole(range.toValue);
      const toDaysValue = to === undefined ? undefined : toDays(to, range.toUnit);
      if (toDaysValue === undefined || toDaysValue < 1 || toDaysValue > limits.ageDays) {
        context.addIssue({ code: 'custom', path: ['toValue'], message: 'age' });
      } else if (fromDays !== undefined && toDaysValue <= fromDays) {
        context.addIssue({ code: 'custom', path: ['toValue'], message: 'ageToAfterFrom' });
      }
    }
    const low = limitOf(range.low);
    const high = limitOf(range.high);
    if (low === null) context.addIssue({ code: 'custom', path: ['low'], message: 'limit' });
    if (high === null) context.addIssue({ code: 'custom', path: ['high'], message: 'limit' });
    if (low === undefined && high === undefined) {
      context.addIssue({ code: 'custom', path: ['low'], message: 'noLimit' });
    }
    if (typeof low === 'number' && typeof high === 'number' && high < low) {
      context.addIssue({ code: 'custom', path: ['high'], message: 'belowLow' });
    }
    checkCritical(range, low, high, context);
  });

/** A range's critical limits (ADR-068): the critical low at most its low limit, the critical high at least its high. */
function checkCritical(
  range: { criticalLow: string; criticalHigh: string },
  low: number | null | undefined,
  high: number | null | undefined,
  context: z.RefinementCtx,
) {
  const criticalLow = limitOf(range.criticalLow);
  const criticalHigh = limitOf(range.criticalHigh);
  if (criticalLow === null) context.addIssue({ code: 'custom', path: ['criticalLow'], message: 'limit' });
  if (criticalHigh === null) context.addIssue({ code: 'custom', path: ['criticalHigh'], message: 'limit' });
  const lowest = typeof low === 'number' ? low : high;
  const highest = typeof high === 'number' ? high : low;
  if (typeof criticalLow === 'number' && typeof lowest === 'number' && criticalLow > lowest) {
    context.addIssue({ code: 'custom', path: ['criticalLow'], message: 'criticalAboveLow' });
  }
  if (typeof criticalHigh === 'number' && typeof highest === 'number' && criticalHigh < highest) {
    context.addIssue({ code: 'custom', path: ['criticalHigh'], message: 'criticalBelowHigh' });
  }
}

/** A typed limit: undefined when blank, null when it isn't one. */
function limitOf(text: string): number | null | undefined {
  if (text === '') return undefined;
  return LIMIT.test(text) ? Number(text) : null;
}

const parameterShape = z
  .object({
    code: z.string().trim().regex(PARAMETER_CODE, 'parameterCode'),
    name: required(limits.name),
    baseTest: z.custom<BaseTest | null>(),
    decimals: z.string(),
    // Checked below, and only for a parameter with a unit: one without has no ranges to check.
    ranges: z.array(z.custom<RangeValues>()).max(limits.ranges, 'tooManyRanges'),
    entry: z.enum(['text', 'answers', 'narrative']),
    answers: z.array(z.object({ label: z.string(), abnormal: z.boolean() })),
    delta: z.custom<DeltaValues>(),
    calculation: z.custom<CalculationValues>(),
  })
  .superRefine((parameter, context) => {
    if (parameter.baseTest === null) {
      context.addIssue({ code: 'custom', path: ['baseTest'], message: 'baseTestRequired' });
      return;
    }
    if (parameter.baseTest.unit === undefined) {
      if (parameter.entry === 'answers') checkAnswers(parameter.answers, context);
      return;
    }
    const decimals = whole(parameter.decimals);
    if (decimals === undefined || decimals > limits.decimals) {
      context.addIssue({ code: 'custom', path: ['decimals'], message: 'decimals' });
    }
    parameter.ranges.forEach((range, index) => {
      for (const issue of rangeShape.safeParse(range).error?.issues ?? []) {
        context.addIssue({ code: 'custom', path: ['ranges', index, ...issue.path], message: issue.message });
      }
    });
    if (parameter.delta.on) checkDelta(parameter.delta, context);
    if (parameter.calculation.on) checkCalculation(parameter.calculation, context);
  });

/** The characters a formula may have (ADR-071); the server alone reads it whole and checks its codes. */
const FORMULA = /^[\sA-Za-z0-9{}()+\-*/.]+$/;

/** A calculated parameter's formula and source, as far as the form can check them. */
function checkCalculation(calculation: CalculationValues, context: z.RefinementCtx) {
  const formula = calculation.formula.trim();
  if (formula === '' || formula.length > limits.formula || !FORMULA.test(formula) || !formula.includes('{')) {
    context.addIssue({
      code: 'custom',
      path: ['calculation', 'formula'],
      message: formula === '' ? 'required' : 'formula',
    });
  }
  const source = calculation.source.trim();
  if (source === '' || source.length > limits.source) {
    context.addIssue({
      code: 'custom',
      path: ['calculation', 'source'],
      message: source === '' ? 'required' : 'tooLong',
    });
  }
}

/** A delta rule (ADR-070): a change above 0, a percent from 1 to 1,000 or both, within 1 to 365 days, and a source. */
function checkDelta(delta: DeltaValues, context: z.RefinementCtx) {
  const change = limitOf(delta.maxChange.trim());
  const percentText = delta.maxPercent.trim();
  const percent = whole(percentText);
  if (change === null || (typeof change === 'number' && change <= 0)) {
    context.addIssue({ code: 'custom', path: ['delta', 'maxChange'], message: 'deltaChange' });
  }
  if (percentText !== '' && (percent === undefined || percent < 1 || percent > limits.deltaPercent)) {
    context.addIssue({ code: 'custom', path: ['delta', 'maxPercent'], message: 'deltaPercent' });
  }
  if (change === undefined && percentText === '') {
    context.addIssue({ code: 'custom', path: ['delta', 'maxChange'], message: 'deltaNoLimit' });
  }
  const days = whole(delta.withinDays);
  if (days === undefined || days < 1 || days > limits.deltaDays) {
    context.addIssue({ code: 'custom', path: ['delta', 'withinDays'], message: 'deltaDays' });
  }
  const source = delta.source.trim();
  if (source === '' || source.length > limits.source) {
    context.addIssue({ code: 'custom', path: ['delta', 'source'], message: source === '' ? 'required' : 'tooLong' });
  }
}

/** An answer list (ADR-067): 2 to 20 answers, each labelled once whatever its case. */
function checkAnswers(answers: AnswerValues[], context: z.RefinementCtx) {
  if (answers.length < limits.minAnswers || answers.length > limits.maxAnswers) {
    context.addIssue({ code: 'custom', path: ['answers'], message: 'answersSize' });
  }
  const seen = new Set<string>();
  answers.forEach((answer, index) => {
    const label = answer.label.trim();
    if (label === '') {
      context.addIssue({ code: 'custom', path: ['answers', index, 'label'], message: 'required' });
    } else if (label.length > limits.answer) {
      context.addIssue({ code: 'custom', path: ['answers', index, 'label'], message: 'tooLong' });
    } else if (seen.has(label.toLowerCase())) {
      context.addIssue({ code: 'custom', path: ['answers', index, 'label'], message: 'duplicateAnswer' });
    }
    seen.add(label.toLowerCase());
  });
}

const versionShape = {
  name: required(limits.name),
  department: z.union([z.enum(Department), z.literal('')]).refine((department) => department !== '', 'required'),
  method: text(limits.method),
  tube: z.union([z.enum(Tube), z.literal('')]).refine((tube) => tube !== '', 'required'),
  routineHours: z.string(),
  urgentHours: z.string(),
  preparation: text(limits.preparation),
  sensitive: z.boolean(),
  parameters: z.array(parameterShape).min(1, 'parametersRequired').max(limits.parameters, 'tooManyParameters'),
};

type ParsedVersion = z.output<z.ZodObject<typeof versionShape>>;

function checkVersion(version: ParsedVersion, context: z.RefinementCtx) {
  const routine = whole(version.routineHours);
  if (routine === undefined || routine < 1 || routine > limits.hours) {
    context.addIssue({ code: 'custom', path: ['routineHours'], message: 'hours' });
  }
  if (version.urgentHours.trim() !== '') {
    const urgent = whole(version.urgentHours);
    if (urgent === undefined || urgent < 1 || urgent > limits.hours) {
      context.addIssue({ code: 'custom', path: ['urgentHours'], message: 'hours' });
    } else if (routine !== undefined && urgent > routine) {
      context.addIssue({ code: 'custom', path: ['urgentHours'], message: 'aboveRoutine' });
    }
  }
  const seen = new Set<string>();
  version.parameters.forEach((parameter, index) => {
    const code = parameter.code.toUpperCase();
    if (code !== '' && seen.has(code)) {
      context.addIssue({ code: 'custom', path: ['parameters', index, 'code'], message: 'duplicateCode' });
    }
    seen.add(code);
  });
}

/** The version, as the contract takes it. Only a parameter with a unit has decimals and ranges. */
function toForm(version: ParsedVersion): TestVersionForm {
  const urgent = version.urgentHours.trim();
  return {
    name: version.name,
    department: version.department,
    tube: version.tube,
    turnaroundHours: {
      routine: Number(version.routineHours.trim()),
      ...(urgent === '' ? {} : { urgent: Number(urgent) }),
    },
    ...(version.method === '' ? {} : { method: version.method }),
    ...(version.preparation === '' ? {} : { preparation: version.preparation }),
    sensitive: version.sensitive,
    parameters: version.parameters.map(toParameterForm),
  };
}

function toParameterForm(parameter: ParsedVersion['parameters'][number]): ParameterForm {
  const { baseTest } = parameter;
  if (baseTest === null) throw new Error('A parameter is checked for its base test before it is sent');
  const measured = baseTest.unit !== undefined;
  return {
    code: parameter.code.toUpperCase(),
    name: parameter.name,
    baseTest: baseTest.code,
    ...(measured ? { decimals: Number(parameter.decimals.trim()) } : {}),
    ...(!measured && parameter.entry === 'answers'
      ? { answers: parameter.answers.map((answer) => ({ label: answer.label.trim(), abnormal: answer.abnormal })) }
      : {}),
    ...(!measured && parameter.entry === 'narrative' ? { narrative: true } : {}),
    ...(measured && parameter.delta.on ? { delta: deltaForm(parameter.delta) } : {}),
    ...(measured && parameter.calculation.on
      ? { calculation: { formula: parameter.calculation.formula.trim(), source: parameter.calculation.source.trim() } }
      : {}),
    ranges: measured
      ? parameter.ranges.map((typed) => {
          const range = rangeShape.parse(typed);
          const to = range.toValue.trim();
          return {
            sex: range.sex,
            ageFromDays: toDays(Number(range.fromValue.trim()), range.fromUnit),
            ...(to === '' ? {} : { ageToDays: toDays(Number(to), range.toUnit) }),
            ...(range.low === '' ? {} : { low: Number(range.low) }),
            ...(range.high === '' ? {} : { high: Number(range.high) }),
            ...(range.criticalLow === '' ? {} : { criticalLow: Number(range.criticalLow) }),
            ...(range.criticalHigh === '' ? {} : { criticalHigh: Number(range.criticalHigh) }),
            source: range.source,
          };
        })
      : [],
  };
}

/** A checked delta rule as the server takes it. */
function deltaForm(delta: DeltaValues): NonNullable<ParameterForm['delta']> {
  const change = delta.maxChange.trim();
  const percent = delta.maxPercent.trim();
  return {
    ...(change === '' ? {} : { maxChange: Number(change) }),
    ...(percent === '' ? {} : { maxPercent: Number(percent) }),
    withinDays: Number(delta.withinDays.trim()),
    source: delta.source.trim(),
  };
}

export const versionSchema = z
  .object({ code: z.string(), ...versionShape })
  .superRefine(checkVersion)
  // The code is the test's own and fixed; a draft sends only the version.
  .transform(toForm);

export const newTestSchema = z
  .object({ code: z.string().trim().regex(TEST_CODE, 'testCode'), ...versionShape })
  .superRefine(checkVersion)
  .transform(({ code, ...version }): NewTest => ({ code: code.toUpperCase(), version: toForm(version) }));

const validationKeys = new Set<string>([
  'required',
  'tooLong',
  'testCode',
  'parameterCode',
  'duplicateCode',
  'hours',
  'aboveRoutine',
  'parametersRequired',
  'tooManyParameters',
  'baseTestRequired',
  'decimals',
  'tooManyRanges',
  'age',
  'ageToAfterFrom',
  'limit',
  'noLimit',
  'belowLow',
  'criticalAboveLow',
  'criticalBelowHigh',
  'answersSize',
  'duplicateAnswer',
  'deltaChange',
  'deltaPercent',
  'deltaNoLimit',
  'deltaDays',
  'formula',
] satisfies ValidationKey[]);

export function isValidationKey(value: string): value is ValidationKey {
  return validationKeys.has(value);
}

/** The codes the server names a field with (TestContentRules), each with its own message. */
export type ServerErrorCode = keyof (typeof resources)['en']['catalog']['tests']['serverErrors'];

const serverErrorCodes = new Set<string>([
  'Required',
  'Size',
  'Unknown',
  'Range',
  'AboveRoutine',
  'Format',
  'Duplicate',
  'NotAllowed',
  'NoLimit',
  'NotAfterFrom',
  'BelowLow',
  'AboveLow',
  'BelowHigh',
  'Decimals',
  'Overlap',
  'Inputs',
] satisfies ServerErrorCode[]);

export function isServerErrorCode(value: string): value is ServerErrorCode {
  return serverErrorCodes.has(value);
}
