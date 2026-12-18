/** The quality module's permissions (server: QualityConfiguration). */
export const QualityPermissions = {
  view: 'quality.qc.view',
  record: 'quality.qc.record',
  configure: 'quality.qc.configure',
  resolve: 'quality.violation.resolve',
} as const;

/** The plan feature of internal QC (server: QualityFeatures). Every LIS plan includes it from version 11. */
export const QUALITY_FEATURE = 'quality.qc';
