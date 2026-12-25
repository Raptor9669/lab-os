import { bloodGroup, haemoglobin } from '../../test/fixtures';
import {
  emptyRange,
  emptyReflex,
  emptyVersion,
  fromDays,
  noCalculation,
  noDelta,
  noPossible,
  type ParameterValues,
  type RangeValues,
  type ReflexValues,
  type TimingValues,
  toDays,
  versionSchema,
  type VersionValues,
} from './version-form';

function version(...parameters: ParameterValues[]): VersionValues {
  return {
    ...emptyVersion(),
    code: 'CBC',
    name: 'Complete blood count',
    department: 'haematology',
    tube: 'edta',
    routineHours: '6',
    parameters,
  };
}

function hb(...ranges: Partial<RangeValues>[]): ParameterValues {
  return {
    code: 'hb',
    name: 'Haemoglobin',
    baseTest: haemoglobin,
    decimals: '1',
    displayUnit: '',
    ranges: ranges.map((range) => ({ ...emptyRange(), source: 'Placeholder source', low: '1', ...range })),
    entry: 'text',
    answers: [],
    delta: noDelta(),
    calculation: noCalculation(),
    reflexes: [],
    possible: noPossible(),
  };
}

/** A rapid card read from an invented answer list: no clinical content. */
function card(entry: ParameterValues['entry'], ...answers: { label: string; abnormal?: boolean }[]): ParameterValues {
  return {
    code: 'card',
    name: 'Card',
    baseTest: bloodGroup,
    decimals: '',
    displayUnit: '',
    ranges: [],
    entry,
    answers: answers.map((answer) => ({ abnormal: false, ...answer })),
    delta: noDelta(),
    calculation: noCalculation(),
    reflexes: [],
    possible: noPossible(),
  };
}

/** Another of the lab's tests, for a reflex rule to add. */
const FT4 = { id: '6a7b8c9d-0e1f-4a2b-8c3d-4e5f60718293', code: 'FT4', name: 'Free T4' };

function reflex(test: typeof FT4, values: Partial<ReflexValues> = {}): ReflexValues {
  return { ...emptyReflex(), test, source: 'Placeholder source', ...values };
}

function problems(values: VersionValues): string[] {
  const result = versionSchema.safeParse(values);
  return result.success ? [] : result.error.issues.map((issue) => `${issue.path.join('.')} ${issue.message}`);
}

describe('ages', () => {
  it('turns months and years into days as ADR-037 does', () => {
    expect(toDays(18, 'years')).toBe(6575);
    expect(toDays(6, 'months')).toBe(183);
    expect(toDays(1, 'months')).toBe(30);
    expect(toDays(28, 'days')).toBe(28);
  });

  it('shows days in the largest unit that gives them back exactly', () => {
    expect(fromDays(6575)).toEqual({ value: 18, unit: 'years' });
    expect(fromDays(183)).toEqual({ value: 6, unit: 'months' });
    expect(fromDays(28)).toEqual({ value: 28, unit: 'days' });
    expect(fromDays(0)).toEqual({ value: 0, unit: 'years' });
    for (let days = 0; days <= 800; days += 1) {
      const { value, unit } = fromDays(days);
      expect(toDays(value, unit)).toBe(days);
    }
  });
});

describe('the form rules', () => {
  it('sends a formula and its source for a calculated parameter with a unit, and checks its characters (ADR-071)', () => {
    const calculation = { on: true, formula: ' {HB} * 2 ', source: ' Placeholder ' };
    expect(versionSchema.parse(version({ ...hb({ high: '15.5' }), calculation })).parameters[0]?.calculation).toEqual({
      formula: '{HB} * 2',
      source: 'Placeholder',
    });
    expect(problems(version({ ...hb({ high: '15.5' }), calculation: { on: true, formula: '', source: '' } }))).toEqual([
      'parameters.0.calculation.formula required',
      'parameters.0.calculation.source required',
    ]);
    expect(problems(version({ ...hb({ high: '15.5' }), calculation: { ...calculation, formula: 'HB % 2' } }))).toEqual([
      'parameters.0.calculation.formula formula',
    ]);
  });

  it('sends a delta rule only when it is on, with a change, a percent or both, within 1 to 365 days (ADR-070)', () => {
    const rule = { on: true, maxChange: '2.0', maxPercent: '', withinDays: '30', source: ' Placeholder ' };
    expect(versionSchema.parse(version({ ...hb({ high: '15.5' }), delta: rule })).parameters[0]?.delta).toEqual({
      maxChange: 2,
      withinDays: 30,
      source: 'Placeholder',
    });
    expect(
      versionSchema.parse(version({ ...hb({ high: '15.5' }), delta: { ...rule, on: false } })).parameters[0]?.delta,
    ).toBeUndefined();

    expect(
      problems(
        version({
          ...hb({ high: '15.5' }),
          delta: { on: true, maxChange: '', maxPercent: '', withinDays: '0', source: '' },
        }),
      ),
    ).toEqual([
      'parameters.0.delta.maxChange deltaNoLimit',
      'parameters.0.delta.withinDays deltaDays',
      'parameters.0.delta.source required',
    ]);
    expect(
      problems(
        version({
          ...hb({ high: '15.5' }),
          delta: { ...rule, maxChange: '-1', maxPercent: '1001', withinDays: '366' },
        }),
      ),
    ).toEqual([
      'parameters.0.delta.maxChange deltaChange',
      'parameters.0.delta.maxPercent deltaPercent',
      'parameters.0.delta.withinDays deltaDays',
    ]);
  });

  it('sends a report comment with its source, both or neither [REQ-CATL-019]', () => {
    const commented = (text: string, source: string) => ({ ...version(hb({})), reportComment: { text, source } });
    expect(versionSchema.parse(commented(' ', ''))).not.toHaveProperty('reportComment');
    expect(versionSchema.parse(commented(' Placeholder comment ', 'Fixture guideline')).reportComment).toEqual({
      text: 'Placeholder comment',
      source: 'Fixture guideline',
    });
    expect(problems(commented('Placeholder comment', ''))).toEqual(['reportComment.source required']);
    expect(problems(commented('', 'Fixture guideline'))).toEqual(['reportComment.text required']);
    expect(problems(commented('x'.repeat(1001), 'Fixture guideline'))).toEqual(['reportComment.text tooLong']);
  });

  it('sends stability limits with their source, and none when all are blank [REQ-CATL-013]', () => {
    expect(versionSchema.parse(version(hb({})))).not.toHaveProperty('stability');
    const limits = { roomHours: '8', fridgeHours: '', frozenHours: '720', source: ' Kit insert ' };
    expect(versionSchema.parse({ ...version(hb({})), stability: limits }).stability).toEqual({
      roomHours: 8,
      frozenHours: 720,
      source: 'Kit insert',
    });

    const none = { roomHours: '', fridgeHours: '', frozenHours: '', source: 'Kit insert' };
    expect(problems({ ...version(hb({})), stability: none })).toEqual(['stability.roomHours stabilityNoLimit']);
    expect(problems({ ...version(hb({})), stability: { ...none, fridgeHours: '1.5', source: '' } })).toEqual([
      'stability.fridgeHours stabilityHours',
      'stability.source required',
    ]);
  });

  it('sends when the sample is taken, with the minutes only after a meal or a dose [REQ-CATL-018]', () => {
    const at = (moment: TimingValues['moment'], minutesAfter = '') => ({
      ...version(hb({})),
      timing: { moment, minutesAfter },
    });
    expect(versionSchema.parse(at(''))).not.toHaveProperty('timing');
    expect(versionSchema.parse(at('fasting', '120')).timing).toEqual({ moment: 'fasting' });
    expect(versionSchema.parse(at('after-meal', ' 120 ')).timing).toEqual({ moment: 'after-meal', minutesAfter: 120 });
    expect(problems(at('after-dose'))).toEqual(['timing.minutesAfter timingMinutes']);
    expect(problems(at('after-dose', '1441'))).toEqual(['timing.minutesAfter timingMinutes']);
  });

  it('sends the trimester a range for women is for, and refuses one on any other range [REQ-CATL-012]', () => {
    const parsed = versionSchema.parse(version(hb({ sex: 'female', trimester: 'second' }, { sex: 'female' })));
    expect(parsed.parameters[0]?.ranges.map((range) => range.trimester)).toEqual(['second', undefined]);

    expect(problems(version(hb({ sex: 'any', trimester: 'first' }, { sex: 'male', trimester: 'first' })))).toEqual([
      'parameters.0.ranges.0.trimester trimesterFemale',
      'parameters.0.ranges.1.trimester trimesterFemale',
    ]);
  });

  it('sends a range with its critical limits, the critical low at most the low limit and the critical high at least the high (ADR-068)', () => {
    const parsed = versionSchema.parse(version(hb({ low: '12', high: '15.5', criticalLow: '7', criticalHigh: '20' })));
    expect(parsed.parameters[0]?.ranges[0]).toMatchObject({ low: 12, high: 15.5, criticalLow: 7, criticalHigh: 20 });

    expect(problems(version(hb({ low: '12', high: '15.5', criticalLow: '12.5', criticalHigh: '15' })))).toEqual([
      'parameters.0.ranges.0.criticalLow criticalAboveLow',
      'parameters.0.ranges.0.criticalHigh criticalBelowHigh',
    ]);
    expect(problems(version(hb({ low: '12', criticalLow: 'seven' })))).toEqual([
      'parameters.0.ranges.0.criticalLow limit',
    ]);
  });

  it('sends an answer list in order with each answer marked, and a narrative as such (ADR-067)', () => {
    const parsed = versionSchema.parse(
      version(card('answers', { label: ' Positive ', abnormal: true }, { label: 'Negative' }), {
        ...card('narrative'),
        code: 'notes',
      }),
    );

    expect(parsed.parameters).toEqual([
      {
        code: 'CARD',
        name: 'Card',
        baseTest: 'ABO',
        ranges: [],
        answers: [
          { label: 'Positive', abnormal: true },
          { label: 'Negative', abnormal: false },
        ],
      },
      { code: 'NOTES', name: 'Card', baseTest: 'ABO', ranges: [], narrative: true },
    ]);
  });

  it('wants 2 to 20 answers, each labelled once whatever its case', () => {
    expect(problems(version(card('answers', { label: 'Positive' })))).toEqual(['parameters.0.answers answersSize']);
    expect(problems(version(card('answers', { label: 'Positive' }, { label: 'positive' }, { label: ' ' })))).toEqual([
      'parameters.0.answers.1.label duplicateAnswer',
      'parameters.0.answers.2.label required',
    ]);
  });

  it('sends the tests a value calls for, by its range or limits, or for an abnormal answer [REQ-CATL-014]', () => {
    const limited = reflex(FT4, { when: 'limits', below: '0.1', above: '10' });
    const answered = {
      ...card('answers', { label: 'Positive', abnormal: true }, { label: 'Negative' }),
      reflexes: [limited],
      possible: noPossible(),
    };
    const parsed = versionSchema.parse(version({ ...hb({}), reflexes: [limited] }, answered));

    expect(parsed.parameters[0]?.reflexes).toEqual([
      { testId: FT4.id, whenAbnormal: false, below: 0.1, above: 10, source: 'Placeholder source' },
    ]);
    // An answer has no limits to be past: the rule is for an abnormal one.
    expect(parsed.parameters[1]?.reflexes).toEqual([
      { testId: FT4.id, whenAbnormal: true, source: 'Placeholder source' },
    ]);
  });

  it('wants each reflex rule to name a test once, with a limit when it goes by limits, and its source [REQ-CATL-014]', () => {
    const rules = [
      emptyReflex(),
      reflex(FT4, { when: 'limits', source: ' ' }),
      reflex(FT4, { when: 'limits', below: '5', above: '2' }),
    ];
    expect(problems(version({ ...hb({}), reflexes: rules }))).toEqual([
      'parameters.0.reflexes.0.test reflexTestRequired',
      'parameters.0.reflexes.0.source required',
      'parameters.0.reflexes.1.below reflexNoLimit',
      'parameters.0.reflexes.1.source required',
      'parameters.0.reflexes.2.test duplicateReflex',
      'parameters.0.reflexes.2.above reflexAboveBelow',
    ]);
  });

  it('takes possible values with a source, at or beyond every limit in use, and none for a calculated parameter [REQ-CATL-022]', () => {
    const possible = (values: Partial<ReturnType<typeof noPossible>>) => ({ ...noPossible(), on: true, ...values });
    const range = { low: '12', high: '15', criticalLow: '7' };
    const sent = (parameter: ParameterValues) => versionSchema.parse(version(parameter)).parameters[0]?.possible;

    const source = ' Placeholder source ';
    expect(sent({ ...hb(range), possible: possible({ low: '2', high: '25', source }) })).toEqual({
      low: 2,
      high: 25,
      source: 'Placeholder source',
    });
    expect(sent({ ...hb(range), possible: noPossible() })).toBeUndefined();
    expect(problems(version({ ...hb(range), possible: possible({}) }))).toEqual([
      'parameters.0.possible.low noLimit',
      'parameters.0.possible.source required',
    ]);
    expect(problems(version({ ...hb(range), possible: possible({ low: '8', high: '14', source }) }))).toEqual([
      'parameters.0.possible.low possibleInsideRange',
      'parameters.0.possible.high possibleInsideRange',
    ]);
    expect(problems(version({ ...hb(range), possible: possible({ low: '5', high: '5', source }) }))).toEqual([
      'parameters.0.possible.high possibleBelowLow',
    ]);
    const calculation = { on: true, formula: '{A} * 2', source: 'Placeholder' };
    expect(sent({ ...hb(range), calculation, possible: possible({ low: '2', source }) })).toBeUndefined();
  });

  it('sends the display unit chosen, and nothing for the unit of the base test [REQ-CATL-016]', () => {
    const sent = (displayUnit: string) =>
      versionSchema.parse(version({ ...hb({}), displayUnit })).parameters[0]?.displayUnit;

    expect(sent('lakhs/cumm')).toBe('lakhs/cumm');
    expect(sent('')).toBeUndefined();
  });

  it('sends a parameter without a unit with no decimals and no ranges', () => {
    const parsed = versionSchema.parse(
      version({
        code: 'abo',
        name: 'Blood group',
        baseTest: bloodGroup,
        decimals: '3',
        displayUnit: '',
        ranges: [emptyRange()],
        entry: 'text',
        answers: [],
        delta: { on: true, maxChange: '2', maxPercent: '', withinDays: '30', source: 'Placeholder' },
        calculation: { on: true, formula: '{A} * 2', source: 'Placeholder' },
        reflexes: [emptyReflex()],
        possible: noPossible(),
      }),
    );

    expect(parsed).toEqual({
      name: 'Complete blood count',
      department: 'haematology',
      tube: 'edta',
      turnaroundHours: { routine: 6 },
      sensitive: false,
      parameters: [{ code: 'ABO', name: 'Blood group', baseTest: 'ABO', ranges: [] }],
    });
  });

  it('checks turnaround times, parameter codes and the limits of each range', () => {
    const values = {
      ...version(hb({ low: '', high: '' }, { low: '15', high: '12', fromValue: '2', toValue: '1' }), {
        ...hb(),
        name: 'Repeat',
        decimals: '5',
        displayUnit: '',
      }),
      routineHours: '4',
      urgentHours: '6',
    };

    expect(problems(values)).toEqual([
      'parameters.0.ranges.0.low noLimit',
      'parameters.0.ranges.1.toValue ageToAfterFrom',
      'parameters.0.ranges.1.high belowLow',
      'parameters.1.decimals decimals',
      'urgentHours aboveRoutine',
      'parameters.1.code duplicateCode',
    ]);
  });

  it("needs a department, which decides who may sign the test's reports", () => {
    expect(problems({ ...version(hb({ high: '2' })), department: '' })).toEqual(['department required']);
  });
});
