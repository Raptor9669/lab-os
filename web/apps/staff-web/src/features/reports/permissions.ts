/** The reporting module's permissions (server: ReportingConfiguration). */
export const ReportPermissions = {
  view: 'reporting.report.view',
  /** Held by signatories and technologists: seeing, and printing, a report with a sensitive test (ADR-079, ADR-082). */
  viewSensitive: 'reporting.report.view-sensitive',
  /** Held by signatories: the signatory engine then says, on each report, whether they may sign it (ADR-047). */
  authorise: 'reporting.report.authorise',
  /** Held by signatories: reopening a signed report to amend it (ADR-073). */
  amend: 'reporting.report.amend',
  /** Held by signatories and technologists: sending a validated test back to the bench before signing (ADR-101). */
  returnTests: 'reporting.report.return-tests',
  /** Held by the desk, signatories and the lab admin: sending a signed report's link to the patient (ADR-050). */
  deliver: 'reporting.report.deliver',
  /** Held by the lab admin: whether reports go out on their own, and how long links open. */
  configureDelivery: 'reporting.delivery.configure',
  /** Held by the lab admin: drawing a signed report's data for an evidence certificate (ADR-118). */
  drawEvidence: 'reporting.report.draw-evidence',
  /** Held by the lab admin: how reports print, such as the earlier results they show (ADR-075). */
  configure: 'reporting.report.configure',
} as const;

/** The plan feature of reports (server: ReportingFeatures). Every LIS plan includes it. */
export const REPORTS_FEATURE = 'reporting.reports';
