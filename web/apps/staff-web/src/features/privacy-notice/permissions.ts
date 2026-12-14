/**
 * The consent module's permissions (server: ConsentConfiguration). The privacy kit is in every plan,
 * so its screens have no plan feature (plan §5.2).
 */
export const ConsentPermissions = {
  viewNotice: 'consent.notice.view',
  publishNotice: 'consent.notice.publish',
  viewConsents: 'consent.record.view',
  captureConsent: 'consent.record.capture',
  openRights: 'consent.rights.open',
  manageRights: 'consent.rights.manage',
  reportBreach: 'consent.breach.report',
  manageBreaches: 'consent.breach.manage',
  manageProcessing: 'consent.processing.manage',
  viewCoverage: 'consent.coverage.view',
} as const;

/** The template of the notice patients are shown, which names the lab's notice (server: consent/notices/). */
export const PATIENT_NOTICE = 'patient';
