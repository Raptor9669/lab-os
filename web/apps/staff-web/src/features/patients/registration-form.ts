import {
  AgeInputUnit,
  type BirthInput,
  type Contact,
  ContactRelationship,
  type PatientRegistration,
  Sex,
} from '@labos/api-client/identity';
import { parseDate, type resources } from '@labos/i18n';
import { z } from 'zod';

/**
 * The registration form's rules, the same as the server's (identity contract and domain). The
 * server checks again; these let the desk fix mistakes before sending.
 */

export type ValidationKey = keyof (typeof resources)['en']['identity']['register']['validation'];
export type BirthMode = 'date' | 'year' | 'age';

/**
 * Whether the form asks for the patient's ID in the lab's own LIS (ADR-036): a lab without the
 * patient index registers every patient with one, and a lab with it never asks.
 */
export type LabReferenceMode = 'required' | 'none';

export const limits = {
  nameLength: 200,
  contacts: 5,
  addressLength: 500,
  ageYears: 150,
  age: { years: 150, months: 150 * 12, days: 150 * 366 },
} as const;

// Zero-width (non-)joiners shape Devanagari conjuncts, so they may follow a letter.
// One slash is for a newborn labelled by their mother, as in "B/O Sunita Devi" (ADR-148).
const NAME = /^\p{L}(?:[\p{L}\p{M} .'’-]|\u200C|\u200D)*(?:\/\p{L}(?:[\p{L}\p{M} .'’-]|\u200C|\u200D)*)?$/u;
const MOBILE = /^[6-9]\d{9}$/;
const PINCODE = /^[1-9]\d{5}$/;
const EMAIL_ATOM = "[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+";
const EMAIL_LABEL = '[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?';
const EMAIL = new RegExp(`^${EMAIL_ATOM}(?:\\.${EMAIL_ATOM})*@${EMAIL_LABEL}(?:\\.${EMAIL_LABEL})+$`);
const MAX_EMAIL = 254;

/** Whether [text], trimmed, is one email address as the server keeps it (server: EmailAddresses, ADR-081). */
export function isEmail(text: string): boolean {
  const email = text.trim();
  return email.length <= MAX_EMAIL && EMAIL.test(email);
}

const ABHA_ADDRESS = /^[a-z0-9](?:[a-z0-9._]*[a-z0-9])?@[a-z]{2,20}$/;
const MAX_ABHA_ADDRESS = 60;

/** Whether [text] is an ABHA number: 14 digits, with or without spaces and hyphens (server: AbhaNumber, ADR-119). */
export function isAbhaNumber(text: string): boolean {
  return /^\d{14}$/.test(text.replace(/[\s-]/g, ''));
}

/** Whether [text] is an ABHA address such as name@abdm, in any letter case (server: AbhaAddress). */
export function isAbhaAddress(text: string): boolean {
  const address = text.trim().toLowerCase();
  return address.length <= MAX_ABHA_ADDRESS && ABHA_ADDRESS.test(address);
}

const WHOLE_NUMBER = /^\d{1,6}$/;
/** The patient's ID in the lab's own LIS, as the identity contract allows it. */
export const LAB_REFERENCE = /^[A-Za-z0-9][A-Za-z0-9/._-]{0,39}$/;

const validationKeys = new Set<string>([
  'fullName',
  'sex',
  'date',
  'dateInFuture',
  'dateTooOld',
  'year',
  'age',
  'mobile',
  'mobileDuplicate',
  'pincode',
  'email',
  'abhaNumber',
  'abhaAddress',
  'addressLength',
  'labReference',
  'labReferenceTaken',
] satisfies ValidationKey[]);

export function isValidationKey(value: string): value is ValidationKey {
  return validationKeys.has(value);
}

/** Whether [text] is a name the server takes: letters, with spaces and . ' - between them. */
export function isPatientName(text: string): boolean {
  const name = normaliseName(text);
  return name.length > 0 && name.length <= limits.nameLength && NAME.test(name);
}

/** A name as stored: trimmed, with single spaces. */
export function normaliseName(text: string): string {
  return text.trim().replace(/\s+/g, ' ');
}

/** Ten digits from a number typed with spaces, hyphens, +91, 91 or 0 in front; undefined if it isn't a mobile number. */
export function normaliseMobile(text: string): string | undefined {
  const digits = text.replace(/[\s-]/g, '');
  const local = digits.replace(/^(?:\+91|0091|91(?=\d{10}$)|0(?=\d{10}$))/, '');
  return MOBILE.test(local) ? local : undefined;
}

interface BirthValues {
  birthMode: BirthMode;
  dateOfBirth: string;
  birthYear: string;
  ageValue: string;
  ageUnit: AgeInputUnit;
}

type BirthField = 'dateOfBirth' | 'birthYear' | 'ageValue';
type BirthOutcome = { valid: true; birth: BirthInput } | { valid: false; field: BirthField; key: ValidationKey };

/** The birth the form describes, as of [today] in India, or why it can't be one. */
export function birthOf(values: BirthValues, today: string): BirthOutcome {
  const year = Number(today.slice(0, 4));
  switch (values.birthMode) {
    case 'date': {
      const date = parseDate(values.dateOfBirth);
      if (date === undefined) return { valid: false, field: 'dateOfBirth', key: 'date' };
      if (date > today) return { valid: false, field: 'dateOfBirth', key: 'dateInFuture' };
      if (date < `${String(year - limits.ageYears)}${today.slice(4)}`) {
        return { valid: false, field: 'dateOfBirth', key: 'dateTooOld' };
      }
      return { valid: true, birth: { dateOfBirth: date } };
    }
    case 'year': {
      const birthYear = Number(values.birthYear.trim());
      const isYear =
        WHOLE_NUMBER.test(values.birthYear.trim()) && birthYear >= year - limits.ageYears && birthYear <= year;
      return isYear ? { valid: true, birth: { birthYear } } : { valid: false, field: 'birthYear', key: 'year' };
    }
    case 'age': {
      const value = Number(values.ageValue.trim());
      const isAge = WHOLE_NUMBER.test(values.ageValue.trim()) && value <= limits.age[values.ageUnit];
      return isAge
        ? { valid: true, birth: { age: { value, unit: values.ageUnit } } }
        : { valid: false, field: 'ageValue', key: 'age' };
    }
  }
}

/** The fields the birth and mobile number checks read, valid in themselves. */
const birthAndContacts = z.object({
  birthMode: z.enum(['date', 'year', 'age']),
  dateOfBirth: z.string(),
  birthYear: z.string(),
  ageValue: z.string(),
  ageUnit: z.enum(AgeInputUnit),
  contacts: z.array(z.object({ mobile: z.string(), relationship: z.enum(ContactRelationship) })).max(limits.contacts),
});

/** The form's rules as of [today] in India. Parsing gives the registration to send. */
export function registrationSchema(today: string, labReferenceMode: LabReferenceMode = 'none') {
  return z
    .object({
      labReference: z
        .string()
        .transform((reference) => reference.trim())
        .pipe(
          z.string().refine((reference) => labReferenceMode === 'none' || LAB_REFERENCE.test(reference), {
            error: 'labReference',
          }),
        ),
      fullName: z
        .string()
        .transform(normaliseName)
        .pipe(
          z
            .string()
            .min(1, { error: 'fullName' })
            .max(limits.nameLength, { error: 'fullName' })
            .regex(NAME, { error: 'fullName' }),
        ),
      sex: z.union([z.enum(Sex), z.literal('')]).pipe(z.enum(Sex, { error: 'sex' })),
      ...birthAndContacts.shape,
      addressLine: z
        .string()
        .transform((line) => line.trim())
        .pipe(z.string().max(limits.addressLength, { error: 'addressLength' })),
      pincode: z
        .string()
        .transform((pincode) => pincode.trim())
        .pipe(z.string().refine((pincode) => pincode === '' || PINCODE.test(pincode), { error: 'pincode' })),
      email: z
        .string()
        .transform((email) => email.trim())
        .pipe(z.string().refine((email) => email === '' || isEmail(email), { error: 'email' })),
      abhaNumber: z
        .string()
        .transform((number) => number.trim())
        .pipe(z.string().refine((number) => number === '' || isAbhaNumber(number), { error: 'abhaNumber' })),
      abhaAddress: z
        .string()
        .transform((address) => address.trim())
        .pipe(z.string().refine((address) => address === '' || isAbhaAddress(address), { error: 'abhaAddress' })),
    })
    .superRefine(
      (values, context) => {
        const birth = birthOf(values, today);
        if (!birth.valid) context.addIssue({ code: 'custom', path: [birth.field], message: birth.key });

        const seen = new Set<string>();
        values.contacts.forEach((contact, index) => {
          if (contact.mobile.trim() === '') return;
          const mobile = normaliseMobile(contact.mobile);
          const problem: ValidationKey | undefined =
            mobile === undefined ? 'mobile' : seen.has(mobile) ? 'mobileDuplicate' : undefined;
          if (problem !== undefined)
            context.addIssue({ code: 'custom', path: ['contacts', index, 'mobile'], message: problem });
          if (mobile !== undefined) seen.add(mobile);
        });
        // Runs even while the name or sex is invalid, so the desk sees every problem at once.
      },
      { when: (payload) => birthAndContacts.safeParse(payload.value).success },
    )
    .transform((values): PatientRegistration => {
      const birth = birthOf(values, today);
      const contacts = contactsOf(values.contacts);
      const address = {
        ...(values.addressLine === '' ? {} : { line: values.addressLine }),
        ...(values.pincode === '' ? {} : { pincode: values.pincode }),
      };
      return {
        fullName: values.fullName,
        sex: values.sex,
        birth: birth.valid ? birth.birth : {},
        ...(contacts.length === 0 ? {} : { contacts }),
        ...(Object.keys(address).length === 0 ? {} : { address }),
        ...(values.email === '' ? {} : { email: values.email }),
        ...(values.abhaNumber === '' ? {} : { abhaNumber: values.abhaNumber }),
        ...(values.abhaAddress === '' ? {} : { abhaAddress: values.abhaAddress }),
        ...(labReferenceMode === 'none' ? {} : { labReference: values.labReference }),
      };
    });
}

export type RegistrationSchema = ReturnType<typeof registrationSchema>;
export type RegistrationValues = z.input<RegistrationSchema>;

export function emptyRegistration(labReference = ''): RegistrationValues {
  return {
    labReference,
    fullName: '',
    sex: '',
    birthMode: 'date',
    dateOfBirth: '',
    birthYear: '',
    ageValue: '',
    ageUnit: 'years',
    contacts: [{ mobile: '', relationship: 'self' }],
    addressLine: '',
    pincode: '',
    email: '',
    abhaNumber: '',
    abhaAddress: '',
  };
}

/** The valid mobile numbers among [contacts], each once. */
function contactsOf(contacts: readonly { mobile: string; relationship: ContactRelationship }[]): Contact[] {
  const seen = new Set<string>();
  return contacts.flatMap(({ mobile, relationship }) => {
    const normalised = normaliseMobile(mobile);
    if (normalised === undefined || seen.has(normalised)) return [];
    seen.add(normalised);
    return [{ mobile: normalised, relationship }];
  });
}

/**
 * What to check for likely duplicates while the form is still being filled: the name, sex and
 * birth once they are valid, with whichever mobile numbers and pincode are valid so far.
 */
export function matchCandidate(values: RegistrationValues, today: string): PatientRegistration | undefined {
  const fullName = normaliseName(values.fullName);
  if (fullName.length < 2 || !NAME.test(fullName) || values.sex === '') return undefined;
  const birth = birthOf(values, today);
  if (!birth.valid) return undefined;
  const contacts = contactsOf(values.contacts);
  const pincode = values.pincode.trim();
  return {
    fullName,
    sex: values.sex,
    birth: birth.birth,
    ...(contacts.length === 0 ? {} : { contacts }),
    ...(PINCODE.test(pincode) ? { address: { pincode } } : {}),
  };
}
