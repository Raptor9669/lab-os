/** The quality module's permissions (server: QualityConfiguration). */
export const QualityPermissions = {
  view: 'quality.qc.view',
  record: 'quality.qc.record',
  configure: 'quality.qc.configure',
  resolve: 'quality.violation.resolve',
  viewAccreditations: 'quality.accreditation.view',
  manageAccreditations: 'quality.accreditation.manage',
} as const;

/** The plan feature of internal QC (server: QualityFeatures). Every LIS plan includes it from version 11. */
export const QUALITY_FEATURE = 'quality.qc';

/** The plan feature of NABL symbol control (server: QualityFeatures). Every LIS plan includes it from version 12. */
export const ACCREDITATION_FEATURE = 'quality.accreditation';
