import {
  emptyRegistration,
  matchCandidate,
  normaliseMobile,
  registrationSchema,
  type RegistrationValues,
} from './registration-form';

const TODAY = '2026-12-14';
const schema = registrationSchema(TODAY);

function form(overrides: Partial<RegistrationValues>): RegistrationValues {
  return { ...emptyRegistration(), fullName: 'Asha Verma', sex: 'female', dateOfBirth: '04-02-1990', ...overrides };
}

function problems(values: RegistrationValues): Record<string, string> {
  const result = schema.safeParse(values);
  return result.success
    ? {}
    : Object.fromEntries(result.error.issues.map((issue) => [issue.path.join('.'), issue.message]));
}

describe('mobile numbers', () => {
  it.each([
    ['98765 43210', '9876543210'],
    ['98765-43210', '9876543210'],
    ['+91 98765 43210', '9876543210'],
    ['0091 9876543210', '9876543210'],
    ['919876543210', '9876543210'],
    ['09876543210', '9876543210'],
  ])('reads %s as %s', (typed, mobile) => {
    expect(normaliseMobile(typed)).toBe(mobile);
  });

  it.each(['5876543210', '98765', '98765432101', '+1 9876543210', 'abcdefghij'])('refuses %s', (typed) => {
    expect(normaliseMobile(typed)).toBeUndefined();
  });
});

describe('the registration form', () => {
  it('turns what was typed into the registration to send', () => {
    const parsed = schema.parse(
      form({
        fullName: '  Asha   Verma ',
        contacts: [
          { mobile: '98765 43210', relationship: 'self' },
          { mobile: '', relationship: 'relative' },
        ],
        addressLine: ' 12 Test Lane ',
        pincode: '411001',
      }),
    );

    expect(parsed).toEqual({
      fullName: 'Asha Verma',
      sex: 'female',
      birth: { dateOfBirth: '1990-02-04' },
      contacts: [{ mobile: '9876543210', relationship: 'self' }],
      address: { line: '12 Test Lane', pincode: '411001' },
    });
  });

  it('accepts names in Devanagari, joiners included', () => {
    expect(problems(form({ fullName: 'क्‍षमा शर्मा' }))).toEqual({});
    expect(problems(form({ fullName: "D'Souza-Pinto" }))).toEqual({});
  });

  it.each([['Asha 2'], ['@sha'], ['   '], ['A'.repeat(201)]])('refuses the name %s', (fullName) => {
    expect(problems(form({ fullName }))).toEqual({ fullName: 'fullName' });
  });

  it.each([
    ['15-12-2026', 'dateInFuture'],
    ['13-12-1876', 'dateTooOld'],
    ['30-02-1990', 'date'],
    ['1990-02-04', 'date'],
  ])('refuses the date of birth %s', (dateOfBirth, key) => {
    expect(problems(form({ dateOfBirth }))).toEqual({ dateOfBirth: key });
  });

  it('takes a birth year from the last 150 years', () => {
    expect(schema.parse(form({ birthMode: 'year', birthYear: '1876' })).birth).toEqual({ birthYear: 1876 });
    expect(problems(form({ birthMode: 'year', birthYear: '1875' }))).toEqual({ birthYear: 'year' });
    expect(problems(form({ birthMode: 'year', birthYear: '2027' }))).toEqual({ birthYear: 'year' });
  });

  it('takes an age up to 150 years in any unit', () => {
    expect(schema.parse(form({ birthMode: 'age', ageValue: '1800', ageUnit: 'months' })).birth).toEqual({
      age: { value: 1800, unit: 'months' },
    });
    expect(problems(form({ birthMode: 'age', ageValue: '151', ageUnit: 'years' }))).toEqual({ ageValue: 'age' });
    expect(problems(form({ birthMode: 'age', ageValue: '3.5', ageUnit: 'years' }))).toEqual({ ageValue: 'age' });
  });

  it('refuses a missing sex, a bad pincode and a long address', () => {
    expect(problems(form({ sex: '', pincode: '012345', addressLine: 'x'.repeat(501) }))).toEqual({
      sex: 'sex',
      pincode: 'pincode',
      addressLine: 'addressLength',
    });
  });

  it("takes the patient's own email address, trimmed, and refuses anything else [REQ-IDEN-013]", () => {
    expect(schema.parse(form({ email: ' invented.patient@example.com ' })).email).toBe('invented.patient@example.com');
    expect(schema.parse(form({ email: '' })).email).toBeUndefined();
    for (const email of ['name', 'name@example', 'two@at@example.com', 'a b@example.com']) {
      expect(problems(form({ email }))).toEqual({ email: 'email' });
    }
  });

  it('refuses invalid and repeated mobile numbers', () => {
    const contacts = [
      { mobile: '98765 43210', relationship: 'self' as const },
      { mobile: '09876543210', relationship: 'parent' as const },
      { mobile: '12345', relationship: 'other' as const },
    ];
    expect(problems(form({ contacts }))).toEqual({
      'contacts.1.mobile': 'mobileDuplicate',
      'contacts.2.mobile': 'mobile',
    });
  });
});

describe('the likely-duplicate check', () => {
  it('waits for a name, sex and birth', () => {
    expect(matchCandidate(form({ fullName: 'A' }), TODAY)).toBeUndefined();
    expect(matchCandidate(form({ sex: '' }), TODAY)).toBeUndefined();
    expect(matchCandidate(form({ dateOfBirth: '04-02' }), TODAY)).toBeUndefined();
  });

  it('uses whichever mobile numbers and pincode are valid so far', () => {
    const candidate = matchCandidate(
      form({
        contacts: [
          { mobile: '98765 43210', relationship: 'self' },
          { mobile: '91234', relationship: 'spouse' },
        ],
        pincode: '4110',
      }),
      TODAY,
    );

    expect(candidate).toEqual({
      fullName: 'Asha Verma',
      sex: 'female',
      birth: { dateOfBirth: '1990-02-04' },
      contacts: [{ mobile: '9876543210', relationship: 'self' }],
    });
  });
});
