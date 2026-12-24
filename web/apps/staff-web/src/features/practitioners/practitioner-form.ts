import type { NewPractitioner, Practitioner, RegisterKind } from '@labos/api-client/identity';
import { z } from 'zod';

/** The register a national commission keeps, in place of a state's (server: PractitionerTerms). */
export const NATIONAL = 'IN';

/** The states and union territories of India, as ISO 3166-2:IN codes them (server: PractitionerTerms). */
export const STATES = [
  'IN-AN',
  'IN-AP',
  'IN-AR',
  'IN-AS',
  'IN-BR',
  'IN-CG',
  'IN-CH',
  'IN-DH',
  'IN-DL',
  'IN-GA',
  'IN-GJ',
  'IN-HP',
  'IN-HR',
  'IN-JH',
  'IN-JK',
  'IN-KA',
  'IN-KL',
  'IN-LA',
  'IN-LD',
  'IN-MH',
  'IN-ML',
  'IN-MN',
  'IN-MP',
  'IN-MZ',
  'IN-NL',
  'IN-OD',
  'IN-PB',
  'IN-PY',
  'IN-RJ',
  'IN-SK',
  'IN-TN',
  'IN-TR',
  'IN-TS',
  'IN-UK',
  'IN-UP',
  'IN-WB',
] as const;

export const REGISTER_KINDS: readonly RegisterKind[] = ['medical', 'dental', 'ayush', 'homoeopathy'];

const MAX_NAME = 100;
const MAX_QUALIFICATION = 60;
// The zero-width joiners some Indic spellings need are alternatives of their own, not a joined sequence.
const NAME = /^\p{L}(?:[\p{L}\p{M} .'\u2019-]|\u200C|\u200D)*$/u;
const TITLE = /^(?:dr\.?|doctor|डॉ\.?|डॉक्टर)\s+/iu;
const REGISTRATION = /^[A-Z0-9][A-Z0-9/.-]{0,29}$/;
const HPR = /^[0-9]{14}$/;

/** The practitioner form as typed. */
export interface PractitionerValues {
  fullName: string;
  qualification: string;
  registerKind: RegisterKind;
  registerState: string;
  registrationNumber: string;
  hprId: string;
}

export const practitionerDefaults: PractitionerValues = {
  fullName: '',
  qualification: '',
  registerKind: 'medical',
  registerState: '',
  registrationNumber: '',
  hprId: '',
};

/** The form as [practitioner]'s details fill it, to correct them. */
export const practitionerValuesOf = (practitioner: Practitioner): PractitionerValues => ({
  fullName: practitioner.fullName,
  qualification: practitioner.qualification ?? '',
  registerKind: practitioner.registerKind,
  registerState: practitioner.registerState,
  registrationNumber: practitioner.registrationNumber,
  hprId: practitioner.hprId ?? '',
});

const validationKeys = [
  'nameRequired',
  'nameFormat',
  'qualificationTooLong',
  'stateRequired',
  'registrationRequired',
  'registrationFormat',
  'hprFormat',
] as const;
export type PractitionerValidationKey = (typeof validationKeys)[number];

export function isPractitionerValidationKey(value: string): value is PractitionerValidationKey {
  return validationKeys.some((key) => key === value);
}

/** The form's field and message for an error the server named; null for one it can't place. */
export function serverPractitionerError(
  field: string,
  code: string,
): { field: keyof PractitionerValues; message: PractitionerValidationKey } | null {
  if (field === 'fullName') return { field, message: code === 'Required' ? 'nameRequired' : 'nameFormat' };
  if (field === 'qualification') return { field, message: 'qualificationTooLong' };
  if (field === 'registerState') return { field, message: 'stateRequired' };
  if (field === 'registrationNumber') {
    return { field, message: code === 'Required' ? 'registrationRequired' : 'registrationFormat' };
  }
  if (field === 'hprId') return { field, message: 'hprFormat' };
  return null;
}

const spaces = (text: string) => text.trim().replace(/\s+/g, ' ');

/** A registration number as the index keeps it: capitals, no spaces. */
export function registrationOf(typed: string): string {
  return typed.replace(/\s+/g, '').toUpperCase();
}

/** Checks the practitioner form as the server will, and turns it into the practitioner to add. */
export const practitionerSchema = z
  .object({
    fullName: z.string(),
    qualification: z.string(),
    registerKind: z.enum(['medical', 'dental', 'ayush', 'homoeopathy']),
    registerState: z.string(),
    registrationNumber: z.string(),
    hprId: z.string(),
  })
  .superRefine((values, context) => {
    const issue = (path: keyof PractitionerValues, message: PractitionerValidationKey) => {
      context.addIssue({ code: 'custom', path: [path], message });
    };
    const name = spaces(values.fullName).replace(TITLE, '');
    if (name === '') issue('fullName', 'nameRequired');
    else if (name.length > MAX_NAME || !NAME.test(name)) issue('fullName', 'nameFormat');
    if (spaces(values.qualification).length > MAX_QUALIFICATION) issue('qualification', 'qualificationTooLong');
    if (values.registerState === '') issue('registerState', 'stateRequired');
    const number = registrationOf(values.registrationNumber);
    if (number === '') issue('registrationNumber', 'registrationRequired');
    else if (!REGISTRATION.test(number)) issue('registrationNumber', 'registrationFormat');
    const hpr = values.hprId.replace(/[\s-]+/g, '');
    if (hpr !== '' && !HPR.test(hpr)) issue('hprId', 'hprFormat');
  })
  .transform((values): NewPractitioner => {
    const qualification = spaces(values.qualification);
    const hprId = values.hprId.replace(/[\s-]+/g, '');
    return {
      fullName: spaces(values.fullName),
      registerKind: values.registerKind,
      registerState: values.registerState,
      registrationNumber: registrationOf(values.registrationNumber),
      ...(qualification === '' ? {} : { qualification }),
      ...(hprId === '' ? {} : { hprId }),
    };
  });

/** The words a search for practitioners needs before it runs: two letters or digits. */
export function searchable(query: string): boolean {
  return (
    query
      .trim()
      .replace(TITLE, '')
      .replace(/[^\p{L}\p{N}]/gu, '').length >= 2
  );
}

/** A practitioner as a list names them: `Dr A. Mehta, MBBS`. */
export function doctorName(practitioner: Pick<Practitioner, 'fullName' | 'qualification'>): string {
  return [`Dr ${practitioner.fullName}`, practitioner.qualification].filter(Boolean).join(', ');
}
