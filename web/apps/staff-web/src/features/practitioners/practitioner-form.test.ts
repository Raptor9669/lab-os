import { describe, expect, it } from 'vitest';
import {
  doctorName,
  practitionerDefaults,
  practitionerSchema,
  searchable,
  serverPractitionerError,
} from './practitioner-form';

describe('the practitioner form', () => {
  it('tidies what was typed into the practitioner to add', () => {
    expect(
      practitionerSchema.parse({
        ...practitionerDefaults,
        fullName: '  Anil   Fixturemehta ',
        qualification: ' MBBS,  MD ',
        registerState: 'IN-MH',
        registrationNumber: 'mmc 1234',
        hprId: '7130-1654-9864-12',
      }),
    ).toEqual({
      fullName: 'Anil Fixturemehta',
      qualification: 'MBBS, MD',
      registerKind: 'medical',
      registerState: 'IN-MH',
      registrationNumber: 'MMC1234',
      hprId: '71301654986412',
    });
  });

  it('names each field it refuses', () => {
    const result = practitionerSchema.safeParse({
      ...practitionerDefaults,
      fullName: 'Dr 42',
      qualification: 'x'.repeat(61),
      registrationNumber: '#1',
      hprId: '123',
    });
    expect(result.error?.issues.map((issue) => [issue.path[0], issue.message])).toEqual([
      ['fullName', 'nameFormat'],
      ['qualification', 'qualificationTooLong'],
      ['registerState', 'stateRequired'],
      ['registrationNumber', 'registrationFormat'],
      ['hprId', 'hprFormat'],
    ]);
    expect(practitionerSchema.safeParse(practitionerDefaults).error?.issues.map((issue) => issue.message)).toEqual([
      'nameRequired',
      'stateRequired',
      'registrationRequired',
    ]);
  });

  it('places what the server refuses', () => {
    expect(serverPractitionerError('registrationNumber', 'Format')).toEqual({
      field: 'registrationNumber',
      message: 'registrationFormat',
    });
    expect(serverPractitionerError('somethingElse', 'Format')).toBeNull();
  });

  it('searches once two letters or digits are typed, and names a doctor with their qualification', () => {
    expect(searchable('Dr a')).toBe(false);
    expect(searchable('an')).toBe(true);
    expect(searchable('12')).toBe(true);
    expect(doctorName({ fullName: 'A. Fixture', qualification: 'MBBS' })).toBe('Dr A. Fixture, MBBS');
    expect(doctorName({ fullName: 'A. Fixture' })).toBe('Dr A. Fixture');
  });
});
