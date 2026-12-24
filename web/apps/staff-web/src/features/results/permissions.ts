/** The results module's permissions (server: ResultsConfiguration). */
export const ResultPermissions = {
  view: 'results.result.view',
  record: 'results.result.record',
  validate: 'results.result.validate',
  logCriticalCall: 'results.critical-call.log',
  manageCriticalPolicy: 'results.critical-policy.manage',
  /** Importing the lab's earlier results from its old LIS (ADR-093). */
  importHistory: 'results.history.import',
  /** Approving or declining the tests an abnormal value calls for (ADR-112): signatories. */
  decideReflex: 'results.reflex-order.decide',
  /** Having earlier results read against a corrected reference range (ADR-145): signatories. */
  correctRanges: 'results.range-correction.approve',
} as const;

/** The plan feature of results (server: ResultsFeatures). Every LIS plan includes it. */
export const RESULTS_FEATURE = 'results.results';
