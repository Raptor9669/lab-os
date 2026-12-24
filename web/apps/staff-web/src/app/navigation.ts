import { AnalyticsPermissions, MIS_FEATURE, TAT_FEATURE } from '../features/analytics/permissions';
import { ANALYZERS_FEATURE, AnalyzerPermissions } from '../features/analyzers/permissions';
import { BILLS_FEATURE, BillPermissions } from '../features/bills/permissions';
import { CatalogPermissions, TESTS_FEATURE } from '../features/catalogue/permissions';
import { DayClosePermissions } from '../features/day-close/permissions';
import { DiscountPermissions } from '../features/discounts/permissions';
import { ExportPermissions } from '../features/exports/permissions';
import { ConnectPermissions, DEVICES_FEATURE } from '../features/lab-connect/permissions';
import { PatientPermissions } from '../features/patients/permissions';
import { PayerReceiptPermissions } from '../features/payer-receipts/permissions';
import { PaymentGatewayPermissions } from '../features/payment-gateway/permissions';
import { ConsentPermissions } from '../features/privacy-notice/permissions';
import {
  ACCREDITATION_FEATURE,
  LIS_VERIFICATION_FEATURE,
  QUALITY_FEATURE,
  QualityPermissions,
} from '../features/quality/permissions';
import { RATES_FEATURE, RatePermissions } from '../features/rates/permissions';
import { RefundPermissions } from '../features/refunds/permissions';
import { RegisterPermissions } from '../features/registers/permissions';
import { REPORTS_FEATURE, ReportPermissions } from '../features/reports/permissions';
import { RESULTS_FEATURE, ResultPermissions } from '../features/results/permissions';
import { SAMPLES_FEATURE, SamplePermissions } from '../features/samples/permissions';
import { SendOutPermissions } from '../features/send-outs/permissions';
import { EmergencyAccessPermissions } from '../features/emergency-access/permissions';
import { RetentionPermissions } from '../features/legal-holds/permissions';
import { SharedPcPermissions } from '../features/shared-pcs/permissions';
import { SitePermissions } from '../features/sites/permissions';
import { StaffPermissions } from '../features/staff/permissions';
import { SupportPermissions } from '../features/support/permissions';
import { TestPermissions } from '../features/tests/permissions';
import { VISITS_FEATURE, VisitPermissions } from '../features/visits/permissions';
import { WastePermissions } from '../features/waste/permissions';
import { type Shortcut, shortcuts } from './shortcuts';

/** What decides whether a screen is in someone's navigation. */
interface Access {
  /**
   * The plan feature the screen belongs to (guide §9.4). Compliance screens, sites and staff have
   * none, because every plan has them (plan §5.2).
   */
  readonly feature?: string;
  /** Whether the screen only shows records, so it stays after the plan leaves its feature out (ADR-152). */
  readonly readable?: boolean;
  /** The permissions that open the screen: holding any one is enough (guide §8.4). */
  readonly anyOf: readonly string[];
  /** A permission that opens a fuller screen instead, so whoever holds it isn't offered this one. */
  readonly unless?: string;
  readonly shortcut?: Shortcut;
}

/**
 * The staff app's navigation: every screen reached from it, in the groups and the order it shows
 * them, by the work they belong to. A screen is added here, and nowhere else.
 */
const NAVIGATION = [
  {
    id: 'frontDesk',
    items: [
      // Every plan has patients, for the privacy kit; the plan decides only how they are found (ADR-036).
      {
        to: '/patients',
        label: 'identity:nav.patients',
        anyOf: [PatientPermissions.view],
        shortcut: shortcuts.findPatient,
      },
      {
        to: '/patients/new',
        label: 'identity:nav.newPatient',
        anyOf: [PatientPermissions.register],
        shortcut: shortcuts.newPatient,
      },
      {
        to: '/day-visits',
        label: 'orders:nav.dayVisits',
        feature: VISITS_FEATURE,
        readable: true,
        anyOf: [VisitPermissions.view],
      },
      { to: '/dues', label: 'billing:nav.dues', feature: BILLS_FEATURE, readable: true, anyOf: [BillPermissions.view] },
      {
        to: '/unbilled-visits',
        label: 'billing:nav.unbilled',
        feature: BILLS_FEATURE,
        anyOf: [BillPermissions.create],
      },
      { to: '/day-close', label: 'billing:nav.dayClose', feature: BILLS_FEATURE, anyOf: [DayClosePermissions.close] },
      {
        to: '/reports-to-give',
        label: 'reporting:nav.handovers',
        feature: REPORTS_FEATURE,
        anyOf: [ReportPermissions.deliver],
      },
    ],
  },
  {
    id: 'samples',
    items: [
      { to: '/send-samples', label: 'specimen:nav.sending', feature: SAMPLES_FEATURE, anyOf: [SamplePermissions.send] },
      { to: '/samples', label: 'specimen:nav.samples', feature: SAMPLES_FEATURE, anyOf: [SamplePermissions.receive] },
      {
        to: '/waiting-samples',
        label: 'specimen:nav.waiting',
        feature: SAMPLES_FEATURE,
        anyOf: [SamplePermissions.view],
      },
      {
        to: '/recollections',
        label: 'specimen:nav.recollections',
        feature: SAMPLES_FEATURE,
        anyOf: [SamplePermissions.view],
      },
      { to: '/storage', label: 'specimen:nav.storage', feature: SAMPLES_FEATURE, anyOf: [SamplePermissions.store] },
      {
        to: '/racks',
        label: 'specimen:nav.racks',
        feature: SAMPLES_FEATURE,
        anyOf: [SamplePermissions.store, SamplePermissions.manageRacks],
      },
      {
        to: '/disposals',
        label: 'specimen:nav.disposals',
        feature: SAMPLES_FEATURE,
        anyOf: [SamplePermissions.dispose],
      },
      { to: '/send-outs', label: 'orders:nav.sendOuts', feature: VISITS_FEATURE, anyOf: [SendOutPermissions.manage] },
      {
        to: '/downtime',
        label: 'specimen:nav.downtime',
        feature: SAMPLES_FEATURE,
        anyOf: [SamplePermissions.manageDowntime],
      },
      {
        to: '/back-entries',
        label: 'orders:nav.backEntries',
        feature: VISITS_FEATURE,
        anyOf: [VisitPermissions.reviewBackEntries],
      },
      {
        to: '/withdrawn-testing',
        label: 'orders:nav.withdrawnTesting',
        feature: VISITS_FEATURE,
        anyOf: [VisitPermissions.cancelTests],
      },
      { to: '/waste', label: 'statutory:nav.waste', anyOf: [WastePermissions.record] },
    ],
  },
  {
    id: 'results',
    items: [
      { to: '/results', label: 'results:nav.worklist', feature: RESULTS_FEATURE, anyOf: [ResultPermissions.view] },
      {
        to: '/critical-calls',
        label: 'results:nav.criticalCalls',
        feature: RESULTS_FEATURE,
        anyOf: [ResultPermissions.view],
      },
      {
        to: '/reflex-tests',
        label: 'results:nav.reflexTests',
        feature: RESULTS_FEATURE,
        anyOf: [ResultPermissions.decideReflex],
      },
      {
        to: '/reports',
        label: 'reporting:nav.reports',
        feature: REPORTS_FEATURE,
        readable: true,
        anyOf: [ReportPermissions.view],
      },
      {
        to: '/outdated-reports',
        label: 'reporting:nav.outdated',
        feature: REPORTS_FEATURE,
        anyOf: [ReportPermissions.amend],
      },
      { to: '/tat', label: 'analytics:nav.tat', feature: TAT_FEATURE, anyOf: [AnalyticsPermissions.viewTat] },
    ],
  },
  {
    id: 'quality',
    items: [
      { to: '/qc', label: 'quality:nav.qc', feature: QUALITY_FEATURE, anyOf: [QualityPermissions.view] },
      { to: '/qc-setup', label: 'quality:nav.setup', feature: QUALITY_FEATURE, anyOf: [QualityPermissions.configure] },
      {
        to: '/accreditations',
        label: 'quality:nav.accreditation',
        feature: ACCREDITATION_FEATURE,
        anyOf: [QualityPermissions.viewAccreditations],
      },
      {
        to: '/lis-verification',
        label: 'quality:nav.verification',
        feature: LIS_VERIFICATION_FEATURE,
        anyOf: [QualityPermissions.viewVerifications],
      },
      {
        to: '/parallel-runs',
        label: 'quality:nav.parallelRun',
        feature: QUALITY_FEATURE,
        anyOf: [QualityPermissions.explainDifferences],
      },
      { to: '/waste-register', label: 'statutory:nav.register', anyOf: [WastePermissions.view] },
      { to: '/mis', label: 'analytics:nav.mis', feature: MIS_FEATURE, anyOf: [AnalyticsPermissions.viewMis] },
    ],
  },
  {
    id: 'billing',
    items: [
      {
        to: '/rates',
        label: 'pricing:nav.rates',
        feature: RATES_FEATURE,
        readable: true,
        anyOf: [RatePermissions.view],
      },
      {
        to: '/discounts',
        label: 'billing:nav.discounts',
        feature: BILLS_FEATURE,
        anyOf: [DiscountPermissions.approve],
      },
      { to: '/refunds', label: 'billing:nav.refunds', feature: BILLS_FEATURE, anyOf: [RefundPermissions.approve] },
      {
        to: '/unmatched-payments',
        label: 'billing:nav.unmatchedPayments',
        feature: BILLS_FEATURE,
        anyOf: [RefundPermissions.approve],
      },
      {
        to: '/payer-receipts',
        label: 'billing:nav.payerReceipts',
        feature: BILLS_FEATURE,
        anyOf: [PayerReceiptPermissions.manage],
      },
      {
        to: '/client-accounts',
        label: 'billing:nav.clientAccounts',
        feature: BILLS_FEATURE,
        readable: true,
        anyOf: [RegisterPermissions.view],
      },
      {
        to: '/registers',
        label: 'billing:nav.registers',
        feature: BILLS_FEATURE,
        readable: true,
        anyOf: [RegisterPermissions.view],
      },
      { to: '/day-closes', label: 'billing:nav.dayCloses', feature: BILLS_FEATURE, anyOf: [DayClosePermissions.view] },
      {
        to: '/bill-numbering',
        label: 'billing:nav.billNumbering',
        feature: BILLS_FEATURE,
        anyOf: [BillPermissions.managePrefixes],
      },
      {
        to: '/discount-limits',
        label: 'pricing:nav.discountLimits',
        feature: RATES_FEATURE,
        anyOf: [RatePermissions.manage],
      },
      { to: '/payment-gateway', label: 'billing:nav.paymentGateway', anyOf: [PaymentGatewayPermissions.manage] },
    ],
  },
  {
    // The privacy kit is in every plan, so only the permission decides.
    id: 'privacy',
    items: [
      { to: '/privacy-notice', label: 'consent:nav.notice', anyOf: [ConsentPermissions.viewNotice] },
      { to: '/rights-requests', label: 'consent:nav.rights', anyOf: [ConsentPermissions.manageRights] },
      // The admin reports from the register; everyone else on staff only reports.
      { to: '/breaches', label: 'consent:nav.breaches', anyOf: [ConsentPermissions.manageBreaches] },
      {
        to: '/breaches/new',
        label: 'consent:nav.reportBreach',
        anyOf: [ConsentPermissions.reportBreach],
        unless: ConsentPermissions.manageBreaches,
      },
    ],
  },
  {
    id: 'setup',
    items: [
      { to: '/catalogue', label: 'catalog:nav.catalogue', feature: TESTS_FEATURE, anyOf: [CatalogPermissions.view] },
      {
        to: '/tests',
        label: 'catalog:nav.tests',
        feature: TESTS_FEATURE,
        readable: true,
        anyOf: [TestPermissions.view],
      },
      {
        to: '/panels',
        label: 'catalog:nav.panels',
        feature: TESTS_FEATURE,
        readable: true,
        anyOf: [TestPermissions.view],
      },
      {
        to: '/packages',
        label: 'catalog:nav.packages',
        feature: TESTS_FEATURE,
        readable: true,
        anyOf: [TestPermissions.view],
      },
      {
        to: '/reference-labs',
        label: 'orders:nav.referenceLabs',
        feature: VISITS_FEATURE,
        anyOf: [SendOutPermissions.manageReferenceLabs],
      },
      {
        to: '/earlier-results',
        label: 'results:nav.earlierResults',
        feature: RESULTS_FEATURE,
        anyOf: [ResultPermissions.importHistory],
      },
      {
        to: '/report-delivery',
        label: 'reporting:nav.delivery',
        feature: REPORTS_FEATURE,
        anyOf: [ReportPermissions.configureDelivery],
      },
      {
        to: '/report-settings',
        label: 'reporting:nav.settings',
        feature: REPORTS_FEATURE,
        anyOf: [ReportPermissions.configure],
      },
      {
        to: '/analyzers',
        label: 'instruments:nav.analyzers',
        feature: ANALYZERS_FEATURE,
        anyOf: [AnalyzerPermissions.view],
      },
      {
        to: '/lab-connect',
        label: 'connect:nav.devices',
        feature: DEVICES_FEATURE,
        anyOf: [ConnectPermissions.viewDevices],
      },
      {
        to: '/signing-helper',
        label: 'connect:nav.signingHelper',
        feature: DEVICES_FEATURE,
        anyOf: [ConnectPermissions.pairSigningHelper],
      },
      // Every plan has sites and staff to manage, so only the permission decides.
      { to: '/sites', label: 'platform:nav.sites', anyOf: [SitePermissions.manage] },
      { to: '/shared-pcs', label: 'platform:nav.sharedPcs', anyOf: [SharedPcPermissions.manage] },
      { to: '/staff', label: 'platform:nav.staff', anyOf: [StaffPermissions.view] },
      { to: '/support-access', label: 'platform:nav.support', anyOf: [SupportPermissions.approve] },
      {
        to: '/emergency-access',
        label: 'platform:nav.emergencyAccess',
        anyOf: [EmergencyAccessPermissions.review],
      },
      { to: '/legal-holds', label: 'platform:nav.legalHolds', anyOf: [RetentionPermissions.manage] },
      { to: '/data-export', label: 'platform:nav.export', anyOf: [ExportPermissions.manage] },
    ],
  },
] as const satisfies readonly { id: string; items: readonly (Access & { to: string; label: string })[] }[];

/** A screen in the navigation: where it is and the string that names it. */
export type NavEntry = (typeof NAVIGATION)[number]['items'][number];

/** A group of screens that belong to the same work, under one heading. */
export interface NavGroup {
  readonly id: (typeof NAVIGATION)[number]['id'];
  readonly items: readonly NavEntry[];
}

interface Plan {
  readonly features: ReadonlySet<string>;
  readonly readOnlyFeatures: ReadonlySet<string>;
}

function open(entry: Access, permissions: ReadonlySet<string>, plan: Plan): boolean {
  if (entry.feature !== undefined && !plan.features.has(entry.feature)) {
    if (entry.readable !== true || !plan.readOnlyFeatures.has(entry.feature)) return false;
  }
  if (entry.unless !== undefined && permissions.has(entry.unless)) return false;
  return entry.anyOf.some((permission) => permissions.has(permission));
}

/**
 * The navigation of someone who holds [permissions] at a lab on [plan]: the screens they may open, in
 * their groups; a group with none is left out. The server checks both anyway.
 */
export function navigationFor(permissions: ReadonlySet<string>, plan: Plan): NavGroup[] {
  return NAVIGATION.map((group): NavGroup => ({
    id: group.id,
    items: group.items.filter((entry) => open(entry, permissions, plan)),
  })).filter((group) => group.items.length > 0);
}
