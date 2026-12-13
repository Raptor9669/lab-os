/** The identity module's permissions (server: IdentityConfiguration). */
export const PatientPermissions = {
  register: 'identity.patient.register',
  view: 'identity.patient.view',
} as const;

/** The plan feature of every patient screen (server: IdentityFeatures). Every LIS plan includes it. */
export const PATIENTS_FEATURE = 'identity.patients';
