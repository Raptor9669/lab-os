/** The results module's permissions (server: ResultsConfiguration). */
export const ResultPermissions = {
  view: 'results.result.view',
  record: 'results.result.record',
  validate: 'results.result.validate',
  logCriticalCall: 'results.critical-call.log',
  manageCriticalPolicy: 'results.critical-policy.manage',
} as const;

/** The plan feature of results (server: ResultsFeatures). Every LIS plan includes it. */
export const RESULTS_FEATURE = 'results.results';
