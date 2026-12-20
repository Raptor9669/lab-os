/** The identity module's permissions (server: IdentityConfiguration). */
export const PatientPermissions = {
  register: 'identity.patient.register',
  view: 'identity.patient.view',
  correct: 'identity.patient.correct',
  import: 'identity.patient.import',
} as const;

/**
 * The patient index (server: IdentityFeatures), which every LIS plan includes: name search and
 * likely duplicates, and Lab OS giving each patient their ID. Without it, a lab still registers,
 * imports, opens and finds patients by the ID its own LIS gave them (ADR-036).
 */
export const PATIENTS_FEATURE = 'identity.patients';
