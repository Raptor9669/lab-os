import {
  type Answer,
  type BaseTest,
  type CollectionTiming,
  CollectionTimingMoment,
  Department,
  type NewTest,
  type ParameterForm,
  RangeSex,
  type ReferenceRange,
  type ReflexRule,
  type ReportComment,
  type SampleStability,
  type TestVersion,
  type TestVersionForm,
  Trimester,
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
  reportComment: 1_000,
  hours: 720,
  stabilityHours: 8_760,
  timingMinutes: 1_440,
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
  reflexes: 5,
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
  /** The trimester a range for women is for (ADR-110); blank for one that says nothing of pregnancy. */
  trimester: Trimester | '';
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

/** What a parameter's value can't be beyond in anyone (ADR-160): checked when [on], with a limit or two and their source. */
export interface PossibleFormValues {
  on: boolean;
  low: string;
  high: string;
  source: string;
}

/** A calculated parameter's formula on others of its version, and its source (ADR-071); calculated when [on]. */
export interface CalculationValues {
  on: boolean;
  formula: string;
  source: string;
}

/** When a reflex rule applies (ADR-112): to any abnormal value, or to one under or over limits of its own. */
export type ReflexWhen = 'abnormal' | 'limits';
export const REFLEX_WHEN: readonly ReflexWhen[] = ['abnormal', 'limits'];

/** Another of the lab's tests, as a reflex rule names it. */
export interface ReflexTestValue {
  id: string;
  code: string;
  name: string;
}

/** A test a parameter's value may call for (ADR-112), and the rule's source. */
export interface ReflexValues {
  test: ReflexTestValue | null;
  when: ReflexWhen;
  below: string;
  above: string;
  source: string;
}

/** How many hours a test's sample keeps before the lab receives it, at each temperature, and the source (ADR-111). */
export interface StabilityValues {
  roomHours: string;
  fridgeHours: string;
  frozenHours: string;
  source: string;
}

/** When the sample is taken (ADR-130): blank for any time, and the minutes only after a meal or a dose. */
export interface ReportCommentValues {
  text: string;
  source: string;
}

export interface TimingValues {
  moment: CollectionTimingMoment | '';
  minutesAfter: string;
}

/** Whether [moment] is some minutes after a meal or a dose. */
export const countsFrom = (moment: TimingValues['moment']): boolean =>
  moment === 'after-meal' || moment === 'after-dose';

export interface ParameterValues {
  code: string;
  name: string;
  /** The base test picked, whose unit decides whether the parameter has decimals and ranges. */
  baseTest: BaseTest | null;
  decimals: string;
  /** The unit reports print it in instead of the base test's, one of those it offers; blank for its own (ADR-114). */
  displayUnit: string;
  ranges: RangeValues[];
  /** For a parameter without a unit: how the bench enters it, and its answers when from a list. */
  entry: Entry;
  answers: AnswerValues[];
  /** For a parameter with a unit: how much a value may change from the patient's last. */
  delta: DeltaValues;
  /** For a parameter with a unit that isn't calculated: what its value can't be beyond. */
  possible: PossibleFormValues;
  /** For a parameter with a unit: how it is worked out from others, when it is. */
  calculation: CalculationValues;
  /** For a parameter with a unit or an answer list: the tests its value may call for. */
  reflexes: ReflexValues[];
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
  /** All blank when the lab sets no limits. */
  stability: StabilityValues;
  timing: TimingValues;
  reportComment: ReportCommentValues;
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
  trimester: '',
  source: '',
});

export const noStability = (): StabilityValues => ({ roomHours: '', fridgeHours: '', frozenHours: '', source: '' });

export const noReportComment = (): ReportCommentValues => ({ text: '', source: '' });

export const anyTime = (): TimingValues => ({ moment: '', minutesAfter: '' });

export const emptyAnswer = (): AnswerValues => ({ label: '', abnormal: false });

export const noDelta = (): DeltaValues => ({ on: false, maxChange: '', maxPercent: '', withinDays: '', source: '' });

export const noPossible = (): PossibleFormValues => ({ on: false, low: '', high: '', source: '' });

export const noCalculation = (): CalculationValues => ({ on: false, formula: '', source: '' });

export const emptyReflex = (): ReflexValues => ({ test: null, when: 'abnormal', below: '', above: '', source: '' });

export const emptyParameter = (): ParameterValues => ({
  code: '',
  name: '',
  baseTest: null,
  decimals: '',
  displayUnit: '',
  ranges: [],
  entry: 'text',
  answers: [],
  delta: noDelta(),
  possible: noPossible(),
  calculation: noCalculation(),
  reflexes: [],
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
  stability: noStability(),
  timing: anyTime(),
  reportComment: noReportComment(),
  parameters: [emptyParameter()],
});

function stabilityValuesOf(stability: SampleStability | undefined): StabilityValues {
  const typed = (hours: number | undefined) => (hours === undefined ? '' : String(hours));
  return {
    roomHours: typed(stability?.roomHours),
    fridgeHours: typed(stability?.fridgeHours),
    frozenHours: typed(stability?.frozenHours),
    source: stability?.source ?? '',
  };
}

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
    stability: stabilityValuesOf(version.stability),
    reportComment: { text: version.reportComment?.text ?? '', source: version.reportComment?.source ?? '' },
    timing: {
      moment: version.timing?.moment ?? '',
      minutesAfter: version.timing?.minutesAfter === undefined ? '' : String(version.timing.minutesAfter),
    },
    parameters: version.parameters.map((parameter) => ({
      code: parameter.code,
      name: parameter.name,
      baseTest: parameter.baseTest,
      decimals: parameter.decimals === undefined ? '' : String(parameter.decimals),
      displayUnit: parameter.displayUnit ?? '',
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
      possible:
        parameter.possible === undefined
          ? noPossible()
          : {
              on: true,
              low: parameter.possible.low === undefined ? '' : String(parameter.possible.low),
              high: parameter.possible.high === undefined ? '' : String(parameter.possible.high),
              source: parameter.possible.source,
            },
      calculation:
        parameter.calculation === undefined
          ? noCalculation()
          : { on: true, formula: parameter.calculation.formula, source: parameter.calculation.source },
      reflexes: (parameter.reflexes ?? []).map(reflexValuesOf),
    })),
  };
}

function reflexValuesOf(rule: ReflexRule): ReflexValues {
  return {
    test: { id: rule.testId, code: rule.testCode, name: rule.testName },
    when: rule.whenAbnormal ? 'abnormal' : 'limits',
    below: rule.below === undefined ? '' : String(rule.below),
    above: rule.above === undefined ? '' : String(rule.above),
    source: rule.source,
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
    trimester: range.trimester ?? '',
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
    trimester: z.union([z.enum(Trimester), z.literal('')]),
    source: required(limits.source),
  })
  .superRefine((range, context) => {
    if (range.trimester !== '' && range.sex !== RangeSex.female) {
      context.addIssue({ code: 'custom', path: ['trimester'], message: 'trimesterFemale' });
    }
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
    displayUnit: z.string(),
    // Checked below, and only for a parameter with a unit: one without has no ranges to check.
    ranges: z.array(z.custom<RangeValues>()).max(limits.ranges, 'tooManyRanges'),
    entry: z.enum(['text', 'answers', 'narrative']),
    answers: z.array(z.object({ label: z.string(), abnormal: z.boolean() })),
    delta: z.custom<DeltaValues>(),
    possible: z.custom<PossibleFormValues>(),
    calculation: z.custom<CalculationValues>(),
    // Checked below, and only for a parameter whose value a rule can read.
    reflexes: z.array(z.custom<ReflexValues>()).max(limits.reflexes, 'tooManyReflexes'),
  })
  .superRefine((parameter, context) => {
    if (parameter.baseTest === null) {
      context.addIssue({ code: 'custom', path: ['baseTest'], message: 'baseTestRequired' });
      return;
    }
    if (parameter.baseTest.unit === undefined) {
      if (parameter.entry === 'answers') {
        checkAnswers(parameter.answers, context);
        // An answer is only ever abnormal: it has no limits to be under or over.
        checkReflexes(parameter.reflexes.map(onAbnormal), context);
      }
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
    if (checksPossible(parameter)) checkPossible(parameter.possible, parameter.ranges, context);
    if (parameter.calculation.on) checkCalculation(parameter.calculation, context);
    checkReflexes(parameter.reflexes, context);
  });

const onAbnormal = (rule: ReflexValues): ReflexValues => ({ ...rule, when: 'abnormal' });

/** Reflex rules (ADR-112): each another test, named once, its limits when it has them, and its source. */
function checkReflexes(rules: ReflexValues[], context: z.RefinementCtx) {
  const seen = new Set<string>();
  rules.forEach((rule, index) => {
    const issue = (field: keyof ReflexValues, message: ValidationKey) => {
      context.addIssue({ code: 'custom', path: ['reflexes', index, field], message });
    };
    if (rule.test === null) issue('test', 'reflexTestRequired');
    else if (seen.has(rule.test.id)) issue('test', 'duplicateReflex');
    else seen.add(rule.test.id);
    if (rule.when === 'limits') {
      const below = limitOf(rule.below.trim());
      const above = limitOf(rule.above.trim());
      if (below === null) issue('below', 'limit');
      if (above === null) issue('above', 'limit');
      if (below === undefined && above === undefined) issue('below', 'reflexNoLimit');
      if (typeof below === 'number' && typeof above === 'number' && above < below) issue('above', 'reflexAboveBelow');
    }
    const source = rule.source.trim();
    if (source === '') issue('source', 'required');
    else if (source.length > limits.source) issue('source', 'tooLong');
  });
}

/** The characters a formula may have (ADR-071, ADR-149); the server alone reads it whole and checks its codes. */
const FORMULA = /^[\sA-Za-z0-9{}()+\-*/.^,]+$/;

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

/** Whether [parameter]'s values are held to what is possible: a calculated one follows from values that are. */
export const checksPossible = (parameter: Pick<ParameterValues, 'possible' | 'calculation'>): boolean =>
  parameter.possible.on && !parameter.calculation.on;

/** Possible values (ADR-160): a limit or two, at or beyond every limit of the parameter's ranges, and a source. */
function checkPossible(possible: PossibleFormValues, ranges: RangeValues[], context: z.RefinementCtx) {
  const issue = (field: 'low' | 'high' | 'source', message: ValidationKey) => {
    context.addIssue({ code: 'custom', path: ['possible', field], message });
  };
  const low = limitOf(possible.low.trim());
  const high = limitOf(possible.high.trim());
  const inUse = ranges
    .flatMap((range) => [range.low, range.high, range.criticalLow, range.criticalHigh])
    .map((typed) => limitOf(typed.trim()))
    .filter((limit) => typeof limit === 'number');
  if (low === null) issue('low', 'limit');
  else if (low === undefined && high === undefined) issue('low', 'noLimit');
  else if (low !== undefined && inUse.some((limit) => limit < low)) issue('low', 'possibleInsideRange');
  if (high === null) issue('high', 'limit');
  else if (typeof low === 'number' && high !== undefined && high <= low) issue('high', 'possibleBelowLow');
  else if (high !== undefined && inUse.some((limit) => limit > high)) issue('high', 'possibleInsideRange');
  const source = possible.source.trim();
  if (source === '') issue('source', 'required');
  else if (source.length > limits.source) issue('source', 'tooLong');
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
  stability: z.object({ roomHours: z.string(), fridgeHours: z.string(), frozenHours: z.string(), source: z.string() }),
  reportComment: z.object({ text: text(limits.reportComment), source: text(limits.source) }),
  timing: z.object({
    moment: z.union([z.enum(CollectionTimingMoment), z.literal('')]),
    minutesAfter: z.string(),
  }),
  parameters: z.array(parameterShape).min(1, 'parametersRequired').max(limits.parameters, 'tooManyParameters'),
};

const STABILITY_HOURS = ['roomHours', 'fridgeHours', 'frozenHours'] as const;

/** Stability limits (ADR-111): none at all, or whole hours at one temperature or more, with their source. */
function checkStability(stability: StabilityValues, context: z.RefinementCtx) {
  const source = stability.source.trim();
  const entered = STABILITY_HOURS.filter((field) => stability[field].trim() !== '');
  if (entered.length === 0 && source === '') return;
  for (const field of entered) {
    const hours = whole(stability[field]);
    if (hours === undefined || hours < 1 || hours > limits.stabilityHours) {
      context.addIssue({ code: 'custom', path: ['stability', field], message: 'stabilityHours' });
    }
  }
  if (entered.length === 0) {
    context.addIssue({ code: 'custom', path: ['stability', 'roomHours'], message: 'stabilityNoLimit' });
  }
  if (source === '' || source.length > limits.source) {
    context.addIssue({
      code: 'custom',
      path: ['stability', 'source'],
      message: source === '' ? 'required' : 'tooLong',
    });
  }
}

/** Checked stability limits as the server takes them, or nothing when there are none. */
function stabilityForm(stability: StabilityValues): SampleStability | undefined {
  const source = stability.source.trim();
  if (source === '') return undefined;
  return {
    ...Object.fromEntries(
      STABILITY_HOURS.filter((field) => stability[field].trim() !== '').map((field) => [
        field,
        Number(stability[field].trim()),
      ]),
    ),
    source,
  };
}

/** A checked timing as the server takes it, or nothing when any time will do. */
function timingForm({ moment, minutesAfter }: TimingValues): CollectionTiming | undefined {
  if (moment === '') return undefined;
  return countsFrom(moment) ? { moment, minutesAfter: Number(minutesAfter.trim()) } : { moment };
}

/** A report comment and its source (ADR-131): both, or neither. */
function checkReportComment({ text, source }: ReportCommentValues, context: z.RefinementCtx) {
  if (text !== '' && source === '') {
    context.addIssue({ code: 'custom', path: ['reportComment', 'source'], message: 'required' });
  } else if (text === '' && source !== '') {
    context.addIssue({ code: 'custom', path: ['reportComment', 'text'], message: 'required' });
  }
}

/** A checked report comment as the server takes it, or nothing when there is none. */
const reportCommentForm = (comment: ReportCommentValues): ReportComment | undefined =>
  comment.text === '' ? undefined : comment;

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
  checkStability(version.stability, context);
  checkReportComment(version.reportComment, context);
  if (countsFrom(version.timing.moment)) {
    const minutes = whole(version.timing.minutesAfter);
    if (minutes === undefined || minutes < 1 || minutes > limits.timingMinutes) {
      context.addIssue({ code: 'custom', path: ['timing', 'minutesAfter'], message: 'timingMinutes' });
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
  const stability = stabilityForm(version.stability);
  const timing = timingForm(version.timing);
  const reportComment = reportCommentForm(version.reportComment);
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
    ...(stability === undefined ? {} : { stability }),
    ...(timing === undefined ? {} : { timing }),
    ...(reportComment === undefined ? {} : { reportComment }),
    parameters: version.parameters.map(toParameterForm),
  };
}

function toParameterForm(parameter: ParsedVersion['parameters'][number]): ParameterForm {
  const { baseTest } = parameter;
  if (baseTest === null) throw new Error('A parameter is checked for its base test before it is sent');
  const measured = baseTest.unit !== undefined;
  const reflexes = measured
    ? parameter.reflexes
    : parameter.entry === 'answers'
      ? parameter.reflexes.map(onAbnormal)
      : [];
  return {
    code: parameter.code.toUpperCase(),
    name: parameter.name,
    baseTest: baseTest.code,
    ...(measured ? { decimals: Number(parameter.decimals.trim()) } : {}),
    ...(parameter.displayUnit === '' ? {} : { displayUnit: parameter.displayUnit }),
    ...(!measured && parameter.entry === 'answers'
      ? { answers: parameter.answers.map((answer) => ({ label: answer.label.trim(), abnormal: answer.abnormal })) }
      : {}),
    ...(!measured && parameter.entry === 'narrative' ? { narrative: true } : {}),
    ...(measured && parameter.delta.on ? { delta: deltaForm(parameter.delta) } : {}),
    ...(measured && checksPossible(parameter) ? { possible: possibleForm(parameter.possible) } : {}),
    ...(measured && parameter.calculation.on
      ? { calculation: { formula: parameter.calculation.formula.trim(), source: parameter.calculation.source.trim() } }
      : {}),
    ...(reflexes.length > 0 ? { reflexes: reflexes.map(reflexForm) } : {}),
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
            ...(range.trimester === '' ? {} : { trimester: range.trimester }),
            source: range.source,
          };
        })
      : [],
  };
}

/** A checked reflex rule as the server takes it. */
function reflexForm(rule: ReflexValues): NonNullable<ParameterForm['reflexes']>[number] {
  if (rule.test === null) throw new Error('A reflex rule is checked for its test before it is sent');
  const below = rule.when === 'limits' ? rule.below.trim() : '';
  const above = rule.when === 'limits' ? rule.above.trim() : '';
  return {
    testId: rule.test.id,
    whenAbnormal: rule.when === 'abnormal',
    ...(below === '' ? {} : { below: Number(below) }),
    ...(above === '' ? {} : { above: Number(above) }),
    source: rule.source.trim(),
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

/** Checked possible values as the server takes them. */
function possibleForm(possible: PossibleFormValues): NonNullable<ParameterForm['possible']> {
  const low = possible.low.trim();
  const high = possible.high.trim();
  return {
    ...(low === '' ? {} : { low: Number(low) }),
    ...(high === '' ? {} : { high: Number(high) }),
    source: possible.source.trim(),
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
  'trimesterFemale',
  'stabilityHours',
  'stabilityNoLimit',
  'timingMinutes',
  'answersSize',
  'duplicateAnswer',
  'deltaChange',
  'deltaPercent',
  'deltaNoLimit',
  'deltaDays',
  'possibleInsideRange',
  'possibleBelowLow',
  'formula',
  'tooManyReflexes',
  'reflexTestRequired',
  'duplicateReflex',
  'reflexNoLimit',
  'reflexAboveBelow',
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
  'NotFemale',
  'BelowLow',
  'AboveLow',
  'BelowHigh',
  'Decimals',
  'Overlap',
  'Inputs',
  'InsideRange',
] satisfies ServerErrorCode[]);

export function isServerErrorCode(value: string): value is ServerErrorCode {
  return serverErrorCodes.has(value);
}
