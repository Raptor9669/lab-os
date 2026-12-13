/**
 * Patients the demo tenant always has. The loader registers libs/testkit's canary household
 * first, so its members have the first patient IDs (server/src/dev/kotlin/com/labos/dev/DemoTenant.kt).
 */
export const canaryMother = {
  patientNumber: 'P00000001',
  fullName: 'Ojasvini Kanaryavanshi',
  familyName: 'Kanaryavanshi',
  dateOfBirth: '23-09-1984',
  mobile: '6000000917',
} as const;

export const canarySon = {
  patientNumber: 'P00000002',
  fullName: 'Tejomay Kanaryavanshi',
} as const;

/**
 * A family name no one else has, made of letters only, so that each run registers a new person
 * without matching earlier runs' patients.
 */
export function inventedFamilyName(): string {
  // The time in milliseconds and a random number below 1000, written in base 26 with letters a to z.
  let value = Date.now() * 1000 + Math.floor(Math.random() * 1000);
  let letters = '';
  while (value > 0) {
    letters = String.fromCharCode(LETTER_A + (value % 26)) + letters;
    value = Math.floor(value / 26);
  }
  return `Q${letters}`;
}

const LETTER_A = 'a'.charCodeAt(0);
