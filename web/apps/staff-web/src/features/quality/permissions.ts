/** The quality module's permissions (server: QualityConfiguration). */
export const QualityPermissions = {
  view: 'quality.qc.view',
  record: 'quality.qc.record',
  configure: 'quality.qc.configure',
  resolve: 'quality.violation.resolve',
  viewAccreditations: 'quality.accreditation.view',
  manageAccreditations: 'quality.accreditation.manage',
  viewVerifications: 'quality.lis-verification.view',
  runVerifications: 'quality.lis-verification.run',
  runParallelRuns: 'quality.parallel-run.run',
  explainDifferences: 'quality.parallel-run.explain',
} as const;

/** The plan feature of internal QC (server: QualityFeatures). Every LIS plan includes it from version 11. */
export const QUALITY_FEATURE = 'quality.qc';

/** The plan feature of NABL symbol control (server: QualityFeatures). Every LIS plan includes it from version 12. */
export const ACCREDITATION_FEATURE = 'quality.accreditation';

/** The plan feature of LIS verification (server: QualityFeatures). Every LIS plan includes it from version 13. */
export const LIS_VERIFICATION_FEATURE = 'quality.lis-verification';
