import { priceSchema } from './price-form';

const schema = priceSchema('2026-12-14');

function issues(values: { amount: string; timing: 'now' | 'day'; day: string }) {
  const result = schema.safeParse(values);
  return result.success ? [] : result.error.issues.map((issue) => `${issue.path.join('.')}: ${issue.message}`);
}

describe('the price form', () => {
  it('turns rupees into paise, from now or from a later day', () => {
    expect(schema.parse({ amount: '450.5', timing: 'now', day: '01-01-2027' })).toEqual({ amountPaise: 45050 });
    expect(schema.parse({ amount: '1,000', timing: 'day', day: '15-12-2026' })).toEqual({
      amountPaise: 100000,
      effectiveOn: '2026-12-15',
    });
    expect(schema.parse({ amount: '10,00,000', timing: 'day', day: '14-12-2027' })).toEqual({
      amountPaise: 100000000,
      effectiveOn: '2027-12-14',
    });
  });

  it('refuses a missing, malformed or too high price', () => {
    expect(issues({ amount: ' ', timing: 'now', day: '' })).toEqual(['amount: amountRequired']);
    expect(issues({ amount: '4.505', timing: 'now', day: '' })).toEqual(['amount: amountInvalid']);
    expect(issues({ amount: '10,00,000.01', timing: 'now', day: '' })).toEqual(['amount: amountTooHigh']);
  });

  it('refuses a day that is not real, not later than today, or more than a year away', () => {
    expect(issues({ amount: '450', timing: 'day', day: '31-02-2027' })).toEqual(['day: dayInvalid']);
    expect(issues({ amount: '450', timing: 'day', day: '14-12-2026' })).toEqual(['day: dayPast']);
    expect(issues({ amount: '450', timing: 'day', day: '15-12-2027' })).toEqual(['day: dayTooFar']);
    expect(issues({ amount: '', timing: 'day', day: '' })).toEqual(['amount: amountRequired', 'day: dayInvalid']);
  });
});
