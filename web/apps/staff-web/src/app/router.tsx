import { createRootRoute, createRoute, createRouter, type RouterHistory } from '@tanstack/react-router';
import { redirect } from '@tanstack/react-router';
import { AttentionPage } from '../features/attention/attention-page';
import { BreachPage } from '../features/breaches/breach-page';
import { BreachRegisterPage } from '../features/breaches/register-page';
import { ReportBreachPage } from '../features/breaches/report-page';
import { CataloguePage } from '../features/catalogue/catalogue-page';
import { ConsentCapturePage } from '../features/consent/capture-page';
import { ConsentInvitationPage } from '../features/consent/invitation-page';
import { ConsentWithdrawalPage } from '../features/consent/withdrawal-page';
import { ConsentCoveragePage } from '../features/consent-coverage/coverage-page';
import { AnalyzerPage } from '../features/analyzers/analyzer-page';
import { AnalyzersPage } from '../features/analyzers/analyzers-page';
import { UnmatchedPage } from '../features/analyzers/unmatched-page';
import { ExportPage } from '../features/exports/export-page';
import { DevicesPage } from '../features/lab-connect/devices-page';
import { SigningHelperPage } from '../features/signing-helper/signing-helper-page';
import { DeliverySettingsPage } from '../features/reports/delivery-settings-page';
import { ReportSettingsPage } from '../features/reports/report-settings-page';
import { ReportEvidencePage } from '../features/reports/report-evidence-page';
import { ReportPage } from '../features/reports/report-page';
import { ReportQueuePage } from '../features/reports/report-queue-page';
import { OutdatedReportsPage } from '../features/reports/outdated-reports-page';
import { HandoversPage } from '../features/reports/handovers-page';
import { RecordRightsRequestPage } from '../features/rights-requests/record-request-page';
import { RightsRequestPage } from '../features/rights-requests/request-page';
import { RightsRequestQueuePage } from '../features/rights-requests/request-queue-page';
import { PrivacyNoticePage } from '../features/privacy-notice/notice-page';
import { ProcessingRecordPage } from '../features/processing/processing-record-page';
import { NewPackagePage, PackagePage } from '../features/packages/package-pages';
import { PackagesPage } from '../features/packages/packages-page';
import { NewPanelPage, PanelPage } from '../features/panels/panel-pages';
import { PanelsPage } from '../features/panels/panels-page';
import { NewRateCardPage, RateCardPage } from '../features/rates/rate-card-pages';
import { RateListPage } from '../features/rates/rate-list-page';
import { RatesPage } from '../features/rates/rates-page';
import { MergePage } from '../features/merges/merge-page';
import { ImportPatientsPage } from '../features/patients/import-page';
import { PatientPage } from '../features/patients/patient-page';
import { RegisterPatientPage } from '../features/patients/register-page';
import { PatientSearchPage } from '../features/patients/search-page';
import { SitePage } from '../features/sites/site-page';
import { PaymentGatewayPage } from '../features/payment-gateway/payment-gateway-page';
import { EmergencyAccessPage } from '../features/emergency-access/emergency-access-page';
import { LegalHoldsPage } from '../features/legal-holds/legal-holds-page';
import { SharedPcsPage } from '../features/shared-pcs/shared-pcs-page';
import { SitesPage } from '../features/sites/sites-page';
import { AddStaffPage } from '../features/staff/add-staff-page';
import { StaffMemberPage } from '../features/staff/staff-member-page';
import { StaffPage } from '../features/staff/staff-page';
import { StaffRegistrationsPage } from '../features/staff/staff-registrations-page';
import { SupportAccessPage } from '../features/support/support-access-page';
import { TestDraftPage } from '../features/tests/draft-page';
import { NewTestPage } from '../features/tests/new-test-page';
import { TestPage } from '../features/tests/test-page';
import { TestsPage } from '../features/tests/tests-page';
import { TestVersionPage } from '../features/tests/version-page';
import { BillPage } from '../features/bills/bill-page';
import { AdvancePage } from '../features/advances/advance-page';
import { DuesPage } from '../features/advances/dues-page';
import { PaymentReceiptPage } from '../features/bills/payment-receipt-page';
import { SharedPaymentPage } from '../features/payer-receipts/shared-payment-page';
import { UnbilledVisitsPage } from '../features/bills/unbilled-visits-page';
import { DayClosePage } from '../features/day-close/day-close-page';
import { DayClosesPage } from '../features/day-close/day-closes-page';
import { NewPayerReceiptPage } from '../features/payer-receipts/new-receipt-page';
import { PayerReceiptPage } from '../features/payer-receipts/receipt-page';
import { PayerReceiptsPage } from '../features/payer-receipts/receipts-page';
import { ClientAccountsPage } from '../features/client-accounts/accounts-page';
import { ClientStatementPage } from '../features/client-accounts/statement-page';
import { RegistersPage } from '../features/registers/registers-page';
import { RefundPage } from '../features/refunds/refund-page';
import { RefundsPage } from '../features/refunds/refunds-page';
import { UnmatchedPaymentsPage } from '../features/refunds/unmatched-payments-page';
import { BillPrefixesPage } from '../features/bills/bill-prefixes-page';
import { DiscountLimitsPage } from '../features/discounts/discount-limits-page';
import { DiscountsPage } from '../features/discounts/discounts-page';
import { QcPage } from '../features/quality/qc-page';
import { AccreditationsPage } from '../features/quality/accreditations-page';
import { LisVerificationDetailsPage, LisVerificationPage } from '../features/quality/lis-verification-page';
import { ParallelRunPage, ParallelRunsPage } from '../features/quality/parallel-runs-page';
import { MisPage } from '../features/analytics/mis-page';
import { TatBoardPage } from '../features/analytics/tat-board-page';
import { WasteBagsPage } from '../features/waste/waste-bags-page';
import { WasteRegisterPage } from '../features/waste/waste-register-page';
import { QcSetupPage } from '../features/quality/qc-setup-page';
import { CriticalCallsPage } from '../features/results/critical-calls-page';
import { RangeCorrectionPage } from '../features/results/range-correction-page';
import { ReflexPage } from '../features/results/reflex-page';
import { HistoryImportPage } from '../features/results/history-import-page';
import { TestResultPage } from '../features/results/test-result-page';
import { WorklistPage } from '../features/results/worklist-page';
import { DisposalPage } from '../features/samples/disposal-page';
import { RacksPage } from '../features/samples/racks-page';
import { DowntimePage } from '../features/samples/downtime-page';
import { BackEntryReviewPage } from '../features/visits/back-entry-review-page';
import { DayVisitsPage } from '../features/visits/day-visits-page';
import { WithdrawnTestingPage } from '../features/visits/withdrawn-testing-page';
import { ReferenceLabsPage } from '../features/send-outs/reference-labs-page';
import { SendOutsPage } from '../features/send-outs/send-outs-page';
import { WaitingSamplesPage } from '../features/samples/waiting-samples-page';
import { RecollectionsPage } from '../features/samples/recollections-page';
import { SampleReceiptPage } from '../features/samples/sample-receipt-page';
import { SendSamplesPage } from '../features/samples/send-samples-page';
import { StoragePage } from '../features/samples/storage-page';
import { NewVisitPage } from '../features/visits/new-visit-page';
import { VisitPage } from '../features/visits/visit-page';
import { NotFound } from './not-found';
import { Shell } from './shell';
import { takeReturnPath } from './sign-in';

const rootRoute = createRootRoute({ component: Shell, notFoundComponent: NotFound });

/** The front door: back to the screen sign-in interrupted, or to patients. */
const indexRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/',
  beforeLoad: () => {
    const returnPath = takeReturnPath();
    if (returnPath === undefined) redirect({ to: '/patients', replace: true, throw: true });
    else redirect({ href: returnPath, replace: true, throw: true });
  },
});

const attentionRoute = createRoute({ getParentRoute: () => rootRoute, path: '/attention', component: AttentionPage });

const patientSearchRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/patients',
  component: PatientSearchPage,
});

const registerPatientRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/patients/new',
  component: RegisterPatientPage,
});

const importPatientsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/patients/import',
  component: ImportPatientsPage,
});

export const patientRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/patients/$patientId',
  component: PatientPage,
});

const mergePatientsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/patients/$patientId/merge',
  component: MergePage,
});

const consentCaptureRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/patients/$patientId/consent',
  component: ConsentCapturePage,
});

const consentInvitationRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/patients/$patientId/consent/phone',
  component: ConsentInvitationPage,
});

const consentWithdrawalRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/patients/$patientId/consent/withdraw',
  component: ConsentWithdrawalPage,
});

const recordRightsRequestRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/patients/$patientId/rights-requests/new',
  component: RecordRightsRequestPage,
});

const rightsRequestQueueRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/rights-requests',
  component: RightsRequestQueuePage,
});

const rightsRequestRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/rights-requests/$requestId',
  component: RightsRequestPage,
});

const catalogueRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/catalogue',
  component: CataloguePage,
});

const testsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/tests',
  component: TestsPage,
});

const newTestRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/tests/new',
  component: NewTestPage,
});

export const testRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/tests/$testId',
  component: TestPage,
});

export const testDraftRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/tests/$testId/draft',
  component: TestDraftPage,
});

export const rangeCorrectionRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/tests/$testId/range-corrections',
  component: RangeCorrectionPage,
});

export const testVersionRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/tests/$testId/versions/$versionNumber',
  component: TestVersionPage,
});

const newVisitRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/patients/$patientId/visits/new',
  component: NewVisitPage,
});

const visitRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/visits/$visitId',
  component: VisitPage,
});

const billRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/bills/$billId',
  component: BillPage,
});

const paymentReceiptRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/bills/$billId/payments/$paymentId',
  component: PaymentReceiptPage,
});

const dayCloseRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/day-close',
  component: DayClosePage,
});

const dayClosesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/day-closes',
  component: DayClosesPage,
});

const billPrefixesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/bill-numbering',
  component: BillPrefixesPage,
});

const advanceRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/advances/$advanceId',
  component: AdvancePage,
});

const payerReceiptsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/payer-receipts',
  component: PayerReceiptsPage,
});

const newPayerReceiptRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/payer-receipts/new',
  component: NewPayerReceiptPage,
});

const payerReceiptRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/payer-receipts/$payerReceiptId',
  component: PayerReceiptPage,
});

const clientAccountsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/client-accounts',
  component: ClientAccountsPage,
});

const clientStatementRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/client-accounts/$rateCardId',
  component: ClientStatementPage,
});

const registersRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/registers',
  component: RegistersPage,
});

const refundsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/refunds',
  component: RefundsPage,
});

const refundRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/refunds/$refundId',
  component: RefundPage,
});

const unmatchedPaymentsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/unmatched-payments',
  component: UnmatchedPaymentsPage,
});

const unbilledVisitsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/unbilled-visits',
  component: UnbilledVisitsPage,
});

const sharedPaymentRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/shared-payment',
  component: SharedPaymentPage,
});

const duesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/dues',
  component: DuesPage,
});

const discountsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/discounts',
  component: DiscountsPage,
});

const discountLimitsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/discount-limits',
  component: DiscountLimitsPage,
});

const sampleReceiptRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/samples',
  component: SampleReceiptPage,
});

const sendSamplesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/send-samples',
  component: SendSamplesPage,
});

const storageRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/storage',
  component: StoragePage,
});

const racksRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/racks',
  component: RacksPage,
});

const downtimeRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/downtime',
  component: DowntimePage,
});

const backEntriesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/back-entries',
  component: BackEntryReviewPage,
});

const withdrawnTestingRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/withdrawn-testing',
  component: WithdrawnTestingPage,
});

const sendOutsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/send-outs',
  component: SendOutsPage,
});

const referenceLabsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/reference-labs',
  component: ReferenceLabsPage,
});

const disposalRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/disposals',
  component: DisposalPage,
});

const recollectionsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/recollections',
  component: RecollectionsPage,
});

const worklistRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/results',
  component: WorklistPage,
});

const criticalCallsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/critical-calls',
  component: CriticalCallsPage,
});

const reflexRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/reflex-tests',
  component: ReflexPage,
});

const historyImportRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/earlier-results',
  component: HistoryImportPage,
});

const qcRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/qc',
  component: QcPage,
});

const qcSetupRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/qc-setup',
  component: QcSetupPage,
});

const accreditationsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/accreditations',
  component: AccreditationsPage,
});

const lisVerificationRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/lis-verification',
  component: LisVerificationPage,
});

const lisVerificationDetailsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/lis-verification/$verificationId',
  component: LisVerificationDetailsPage,
});

const parallelRunsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/parallel-runs',
  component: ParallelRunsPage,
});

const parallelRunRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/parallel-runs/$runId',
  component: ParallelRunPage,
});

const tatBoardRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/tat',
  component: TatBoardPage,
});

const misRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/mis',
  component: MisPage,
});

export const testResultRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/results/$testResultId',
  component: TestResultPage,
});

const reportQueueRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/reports',
  component: ReportQueuePage,
});

const dayVisitsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/day-visits',
  component: DayVisitsPage,
});

const waitingSamplesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/waiting-samples',
  component: WaitingSamplesPage,
});

const handoversRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/reports-to-give',
  component: HandoversPage,
});

const wasteBagsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/waste',
  component: WasteBagsPage,
});

const wasteRegisterRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/waste-register',
  component: WasteRegisterPage,
});

const outdatedReportsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/outdated-reports',
  component: OutdatedReportsPage,
});

export const reportRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/reports/$reportId',
  component: ReportPage,
});

export const reportEvidenceRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/reports/$reportId/versions/$versionId/evidence',
  component: ReportEvidencePage,
});

const analyzersRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/analyzers',
  component: AnalyzersPage,
});

const unmatchedRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/analyzers/unmatched',
  component: UnmatchedPage,
});

export const analyzerRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/analyzers/$analyzerId',
  component: AnalyzerPage,
});

const ratesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/rates',
  component: RatesPage,
});

const rateListRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/rates/list',
  component: RateListPage,
});

const packagesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/packages',
  component: PackagesPage,
});

const newPackageRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/packages/new',
  component: NewPackagePage,
});

const packageRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/packages/$packageId',
  component: PackagePage,
});

const panelsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/panels',
  component: PanelsPage,
});

const newPanelRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/panels/new',
  component: NewPanelPage,
});

const panelRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/panels/$panelId',
  component: PanelPage,
});

const newRateCardRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/rates/cards/new',
  component: NewRateCardPage,
});

const rateCardRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/rates/cards/$rateCardId',
  component: RateCardPage,
});

const privacyNoticeRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/privacy-notice',
  component: PrivacyNoticePage,
});

const breachRegisterRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/breaches',
  component: BreachRegisterPage,
});

const reportBreachRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/breaches/new',
  component: ReportBreachPage,
});

const breachRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/breaches/$breachId',
  component: BreachPage,
});

const processingRecordRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/processing-record',
  component: ProcessingRecordPage,
});

const consentCoverageRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/consent-coverage',
  component: ConsentCoveragePage,
});

const devicesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/lab-connect',
  component: DevicesPage,
});

const signingHelperRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/signing-helper',
  component: SigningHelperPage,
});

const deliverySettingsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/report-delivery',
  component: DeliverySettingsPage,
});

const reportSettingsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/report-settings',
  component: ReportSettingsPage,
});

const paymentGatewayRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/payment-gateway',
  component: PaymentGatewayPage,
});

const emergencyAccessRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/emergency-access',
  component: EmergencyAccessPage,
});

const legalHoldsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/legal-holds',
  component: LegalHoldsPage,
});

const sharedPcsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/shared-pcs',
  component: SharedPcsPage,
});

const sitesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/sites',
  component: SitesPage,
});

export const siteRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/sites/$siteId',
  component: SitePage,
});

const staffRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/staff',
  component: StaffPage,
});

const addStaffRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/staff/new',
  component: AddStaffPage,
});

const supportAccessRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/support-access',
  component: SupportAccessPage,
});

const dataExportRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/data-export',
  component: ExportPage,
});

const staffRegistrationsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/staff/registrations',
  component: StaffRegistrationsPage,
});

export const staffMemberRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/staff/$userId',
  component: StaffMemberPage,
});

const routeTree = rootRoute.addChildren([
  indexRoute,
  attentionRoute,
  patientSearchRoute,
  registerPatientRoute,
  importPatientsRoute,
  patientRoute,
  mergePatientsRoute,
  consentCaptureRoute,
  consentInvitationRoute,
  consentWithdrawalRoute,
  recordRightsRequestRoute,
  rightsRequestQueueRoute,
  rightsRequestRoute,
  catalogueRoute,
  testsRoute,
  newTestRoute,
  testRoute,
  testDraftRoute,
  testVersionRoute,
  rangeCorrectionRoute,
  packagesRoute,
  panelsRoute,
  newPackageRoute,
  newPanelRoute,
  packageRoute,
  panelRoute,
  ratesRoute,
  newRateCardRoute,
  rateCardRoute,
  rateListRoute,
  newVisitRoute,
  visitRoute,
  billRoute,
  paymentReceiptRoute,
  billPrefixesRoute,
  advanceRoute,
  duesRoute,
  unbilledVisitsRoute,
  sharedPaymentRoute,
  payerReceiptsRoute,
  newPayerReceiptRoute,
  payerReceiptRoute,
  clientAccountsRoute,
  clientStatementRoute,
  registersRoute,
  refundsRoute,
  refundRoute,
  unmatchedPaymentsRoute,
  dayCloseRoute,
  dayClosesRoute,
  discountsRoute,
  discountLimitsRoute,
  sampleReceiptRoute,
  recollectionsRoute,
  sendSamplesRoute,
  storageRoute,
  racksRoute,
  downtimeRoute,
  backEntriesRoute,
  withdrawnTestingRoute,
  sendOutsRoute,
  referenceLabsRoute,
  disposalRoute,
  worklistRoute,
  testResultRoute,
  criticalCallsRoute,
  reflexRoute,
  historyImportRoute,
  qcRoute,
  qcSetupRoute,
  accreditationsRoute,
  lisVerificationRoute,
  lisVerificationDetailsRoute,
  parallelRunsRoute,
  parallelRunRoute,
  tatBoardRoute,
  misRoute,
  reportQueueRoute,
  handoversRoute,
  dayVisitsRoute,
  waitingSamplesRoute,
  outdatedReportsRoute,
  wasteBagsRoute,
  wasteRegisterRoute,
  reportRoute,
  reportEvidenceRoute,
  analyzersRoute,
  unmatchedRoute,
  analyzerRoute,
  privacyNoticeRoute,
  breachRegisterRoute,
  reportBreachRoute,
  breachRoute,
  processingRecordRoute,
  consentCoverageRoute,
  devicesRoute,
  signingHelperRoute,
  deliverySettingsRoute,
  reportSettingsRoute,
  sitesRoute,
  paymentGatewayRoute,
  emergencyAccessRoute,
  legalHoldsRoute,
  sharedPcsRoute,
  siteRoute,
  staffRoute,
  addStaffRoute,
  staffRegistrationsRoute,
  staffMemberRoute,
  supportAccessRoute,
  dataExportRoute,
]);

/**
 * Another record's screen starts afresh: going from one patient, test or report straight to another
 * would otherwise keep what was typed, opened or announced for the first.
 */
export function createAppRouter(history?: RouterHistory) {
  return createRouter({
    routeTree,
    defaultRemountDeps: ({ params }) => params,
    ...(history === undefined ? {} : { history }),
  });
}

declare module '@tanstack/react-router' {
  interface Register {
    router: ReturnType<typeof createAppRouter>;
  }

  interface HistoryState {
    /** The number of a patient just registered, for the patient screen to confirm. */
    registeredNumber?: string;
    /** The number of a record just merged into this one, for the patient screen to confirm (ADR-059). */
    mergedNumber?: string;
    /** The patient's ID in the lab's own LIS, handed between the lookup and registering (ADR-036). */
    labReference?: string;
    /** Whether the staff member was added just now, for their screen to confirm. */
    justAdded?: boolean;
    /** How a test's draft was just saved, for the test's screen to confirm. */
    testSaved?: 'created' | 'saved';
    /** Whether the package was made just now, for its screen to confirm. */
    packageMade?: boolean;
    panelMade?: boolean;
    /** Whether the visit was made just now, for its screen to confirm. */
    visitMade?: boolean;
    /** Whether the bill was issued just now, for its screen to confirm. */
    billIssued?: boolean;
    /** Whether the advance was taken just now, for its receipt to confirm. */
    advanceTaken?: boolean;
    /** What a payer's money is recorded for: one bill, or the bills of a rate card (ADR-136). */
    payerReceiptFor?: { billId: string } | { rateCard: string };
    /** The bill one payment for several bills was opened from (ADR-139). */
    sharedPaymentFor?: string;
    /** Whether the payer's receipt was recorded just now, for its screen to confirm. */
    payerReceiptMade?: boolean;
  }
}
