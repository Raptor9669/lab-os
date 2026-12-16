/** The reporting module's permissions (server: ReportingConfiguration). */
export const ReportPermissions = {
  view: 'reporting.report.view',
} as const;

/** The plan feature of reports (server: ReportingFeatures). Every LIS plan includes it. */
export const REPORTS_FEATURE = 'reporting.reports';
