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

/**
 * A lab test code no earlier run has, which sorts before theirs: the test catalogue lists tests
 * by code, so each run's tests come first even when an earlier run left some behind.
 */
export function inventedLabCode(): string {
  // The milliseconds left until a time far ahead, then two random characters for runs in parallel.
  const remaining = (FAR_AHEAD_MS - Date.now()).toString(36).padStart(COUNTDOWN_DIGITS, '0');
  const random = Math.floor(Math.random() * 36 ** 2)
    .toString(36)
    .padStart(2, '0');
  return `E2E${remaining}${random}`.toUpperCase();
}

/** The year 2286. */
const FAR_AHEAD_MS = 10 ** 13;
const COUNTDOWN_DIGITS = 9;

/**
 * A phone number for the lab's privacy contact, different on each run, so a run can tell its own
 * version of the notice from earlier runs'. 5550 is no exchange's prefix.
 */
export function inventedLabPhone(): string {
  const digits = Math.floor(Math.random() * 10_000)
    .toString()
    .padStart(4, '0');
  return `+91 20 5550 ${digits}`;
}

/**
 * A mobile number no earlier run has registered, so a run reads only its own messages: 6, then the
 * last nine digits of the time in milliseconds, which repeat only after about eleven days.
 */
export function inventedMobile(): string {
  return `6${String(Date.now() % 10 ** MOBILE_TIME_DIGITS).padStart(MOBILE_TIME_DIGITS, '0')}`;
}

const MOBILE_TIME_DIGITS = 9;

/**
 * A UPI reference no earlier run has recorded, since the lab records each one once: E2E, then the
 * time in milliseconds and three random digits. No UPI app shows one starting with letters like these.
 */
export function inventedUpiReference(): string {
  const random = Math.floor(Math.random() * 1000)
    .toString()
    .padStart(3, '0');
  return `E2E${String(Date.now())}${random}`;
}

/** The 12 digits a card machine or a bank gives a payment, invented and new for each payment. */
export function inventedRrn(): string {
  return String(Date.now()).slice(-10) + String(Math.floor(Math.random() * 100)).padStart(2, '0');
}
