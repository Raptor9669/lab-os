/** The reporting module's permissions (server: ReportingConfiguration). */
export const ReportPermissions = {
  view: 'reporting.report.view',
  /** Held by signatories: the signatory engine then says, on each report, whether they may sign it (ADR-047). */
  authorise: 'reporting.report.authorise',
} as const;

/** The plan feature of reports (server: ReportingFeatures). Every LIS plan includes it. */
export const REPORTS_FEATURE = 'reporting.reports';
