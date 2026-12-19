import { formatDateTime } from '@labos/i18n';
import { Kbd, cn, focusRing } from '@labos/ui';
import { Link, Outlet, useNavigate, useRouterState } from '@tanstack/react-router';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { BILLS_FEATURE, BillPermissions } from '../features/bills/permissions';
import { DiscountPermissions } from '../features/discounts/permissions';
import { DayClosePermissions } from '../features/day-close/permissions';
import { ExportPermissions } from '../features/exports/permissions';
import { RefundPermissions } from '../features/refunds/permissions';
import { CatalogPermissions, TESTS_FEATURE } from '../features/catalogue/permissions';
import { ANALYZERS_FEATURE, AnalyzerPermissions } from '../features/analyzers/permissions';
import { AnalyticsPermissions, MIS_FEATURE, TAT_FEATURE } from '../features/analytics/permissions';
import { ConnectPermissions, DEVICES_FEATURE } from '../features/lab-connect/permissions';
import { ConsentPermissions } from '../features/privacy-notice/permissions';
import { PatientPermissions } from '../features/patients/permissions';
import { focusPatientSearch } from '../features/patients/search-input';
import { RATES_FEATURE, RatePermissions } from '../features/rates/permissions';
import { REPORTS_FEATURE, ReportPermissions } from '../features/reports/permissions';
import {
  ACCREDITATION_FEATURE,
  LIS_VERIFICATION_FEATURE,
  QUALITY_FEATURE,
  QualityPermissions,
} from '../features/quality/permissions';
import { RESULTS_FEATURE, ResultPermissions } from '../features/results/permissions';
import { SAMPLES_FEATURE, SamplePermissions } from '../features/samples/permissions';
import { SendOutPermissions } from '../features/send-outs/permissions';
import { PaymentGatewayPermissions } from '../features/payment-gateway/permissions';
import { SharedPcPermissions } from '../features/shared-pcs/permissions';
import { SitePermissions } from '../features/sites/permissions';
import { StaffPermissions } from '../features/staff/permissions';
import { SupportPermissions } from '../features/support/permissions';
import { TestPermissions } from '../features/tests/permissions';
import { VISITS_FEATURE, VisitPermissions } from '../features/visits/permissions';
import { useLabClock } from './clock';
import { LanguageSelect } from './language-select';
import { useCan, useIncludes, useSession } from './session';
import { type Shortcut, shortcuts, useShortcut } from './shortcuts';
import { SessionActions, ShiftPrompt } from './shared-pc';
import { SignOutButton } from './sign-out';

/** The frame around every screen: the lab, the navigation, the language and the user. */
export function Shell() {
  const { t } = useTranslation([
    'common',
    'identity',
    'catalog',
    'pricing',
    'billing',
    'specimen',
    'orders',
    'results',
    'quality',
    'analytics',
    'reporting',
    'instruments',
    'consent',
    'connect',
    'platform',
  ]);
  const session = useSession();
  const navigate = useNavigate();
  const pathname = useRouterState({ select: (state) => state.location.pathname });
  // Every plan has patients, for the privacy kit; the plan decides only how they are found (ADR-036).
  const canView = useCan(PatientPermissions.view);
  const canRegister = useCan(PatientPermissions.register);
  const catalogueIncluded = useIncludes(TESTS_FEATURE);
  const canViewCatalogue = useCan(CatalogPermissions.view) && catalogueIncluded;
  const canViewTests = useCan(TestPermissions.view) && catalogueIncluded;
  const ratesIncluded = useIncludes(RATES_FEATURE);
  const canViewRates = useCan(RatePermissions.view) && ratesIncluded;
  const billsIncluded = useIncludes(BILLS_FEATURE);
  const canManageBillPrefixes = useCan(BillPermissions.managePrefixes) && billsIncluded;
  const canApproveDiscounts = useCan(DiscountPermissions.approve) && billsIncluded;
  const canViewDues = useCan(BillPermissions.view) && billsIncluded;
  const canApproveRefunds = useCan(RefundPermissions.approve) && billsIncluded;
  const canCloseDay = useCan(DayClosePermissions.close) && billsIncluded;
  const canViewCloses = useCan(DayClosePermissions.view) && billsIncluded;
  const canManageRates = useCan(RatePermissions.manage) && ratesIncluded;
  const samplesIncluded = useIncludes(SAMPLES_FEATURE);
  const canReceiveSamples = useCan(SamplePermissions.receive) && samplesIncluded;
  const canSeeRecollections = useCan(SamplePermissions.view) && samplesIncluded;
  const canStoreSamples = useCan(SamplePermissions.store) && samplesIncluded;
  const canDisposeSamples = useCan(SamplePermissions.dispose) && samplesIncluded;
  const canManageRacks = useCan(SamplePermissions.manageRacks);
  const canSeeRacks = (canStoreSamples || canManageRacks) && samplesIncluded;
  const canManageDowntime = useCan(SamplePermissions.manageDowntime) && samplesIncluded;
  const visitsIncluded = useIncludes(VISITS_FEATURE);
  const canSendOut = useCan(SendOutPermissions.manage) && visitsIncluded;
  const canManageReferenceLabs = useCan(SendOutPermissions.manageReferenceLabs) && visitsIncluded;
  const canReviewBackEntries = useCan(VisitPermissions.reviewBackEntries) && visitsIncluded;
  const resultsIncluded = useIncludes(RESULTS_FEATURE);
  const canViewResults = useCan(ResultPermissions.view) && resultsIncluded;
  const canImportHistory = useCan(ResultPermissions.importHistory) && resultsIncluded;
  const reportsIncluded = useIncludes(REPORTS_FEATURE);
  const canViewReports = useCan(ReportPermissions.view) && reportsIncluded;
  const canConfigureDelivery = useCan(ReportPermissions.configureDelivery) && reportsIncluded;
  const canConfigureReports = useCan(ReportPermissions.configure) && reportsIncluded;
  const qualityIncluded = useIncludes(QUALITY_FEATURE);
  const canViewQc = useCan(QualityPermissions.view) && qualityIncluded;
  const canConfigureQc = useCan(QualityPermissions.configure) && qualityIncluded;
  const accreditationIncluded = useIncludes(ACCREDITATION_FEATURE);
  const canViewAccreditations = useCan(QualityPermissions.viewAccreditations) && accreditationIncluded;
  const verificationIncluded = useIncludes(LIS_VERIFICATION_FEATURE);
  const canViewVerifications = useCan(QualityPermissions.viewVerifications) && verificationIncluded;
  const canViewParallelRuns = useCan(QualityPermissions.explainDifferences) && qualityIncluded;
  const tatIncluded = useIncludes(TAT_FEATURE);
  const canViewTat = useCan(AnalyticsPermissions.viewTat) && tatIncluded;
  const misIncluded = useIncludes(MIS_FEATURE);
  const canViewMis = useCan(AnalyticsPermissions.viewMis) && misIncluded;
  const analyzersIncluded = useIncludes(ANALYZERS_FEATURE);
  const canViewAnalyzers = useCan(AnalyzerPermissions.view) && analyzersIncluded;
  // The privacy kit is in every plan, so only the permission decides.
  const canViewNotice = useCan(ConsentPermissions.viewNotice);
  const canManageRights = useCan(ConsentPermissions.manageRights);
  const canReportBreach = useCan(ConsentPermissions.reportBreach);
  const canManageBreaches = useCan(ConsentPermissions.manageBreaches);
  const devicesIncluded = useIncludes(DEVICES_FEATURE);
  const canViewDevices = useCan(ConnectPermissions.viewDevices) && devicesIncluded;
  const canPairSigningHelper = useCan(ConnectPermissions.pairSigningHelper) && devicesIncluded;
  // Every plan has sites and staff to manage, so only the permission decides.
  const canManageSites = useCan(SitePermissions.manage);
  const canManageSharedPcs = useCan(SharedPcPermissions.manage);
  const canManageGateway = useCan(PaymentGatewayPermissions.manage);
  const canViewStaff = useCan(StaffPermissions.view);
  const canApproveSupport = useCan(SupportPermissions.approve);
  const canExport = useCan(ExportPermissions.manage);
  const clock = useLabClock();

  useShortcut(
    shortcuts.findPatient,
    () => {
      if (pathname === '/patients') focusPatientSearch();
      else void navigate({ to: '/patients' });
    },
    canView,
  );
  useShortcut(shortcuts.newPatient, () => void navigate({ to: '/patients/new' }), canRegister);

  return (
    <div className="min-h-screen">
      <a
        href="#main"
        className={cn(
          'sr-only rounded-md bg-surface px-3 py-2 focus:not-sr-only focus:absolute focus:top-2 focus:left-2',
          focusRing,
        )}
      >
        {t('app.skipToContent')}
      </a>
      <header className="border-b border-border bg-surface print:hidden">
        <div className="mx-auto flex h-14 max-w-6xl items-center gap-6 px-4">
          <div className="flex items-baseline gap-2">
            <span className="font-semibold">{t('app.name')}</span>
            <span className="text-sm text-muted-foreground">{session.tenant.tenantName}</span>
          </div>
          <nav aria-label={t('app.mainNavigation')}>
            <ul className="flex gap-1">
              {canView ? (
                <NavItem to="/patients" shortcut={shortcuts.findPatient}>
                  {t('identity:nav.patients')}
                </NavItem>
              ) : null}
              {canRegister ? (
                <NavItem to="/patients/new" shortcut={shortcuts.newPatient}>
                  {t('identity:nav.newPatient')}
                </NavItem>
              ) : null}
              {canViewCatalogue ? <NavItem to="/catalogue">{t('catalog:nav.catalogue')}</NavItem> : null}
              {canViewTests ? <NavItem to="/tests">{t('catalog:nav.tests')}</NavItem> : null}
              {canViewTests ? <NavItem to="/packages">{t('catalog:nav.packages')}</NavItem> : null}
              {canViewRates ? <NavItem to="/rates">{t('pricing:nav.rates')}</NavItem> : null}
              {canReceiveSamples ? <NavItem to="/samples">{t('specimen:nav.samples')}</NavItem> : null}
              {canSeeRecollections ? <NavItem to="/recollections">{t('specimen:nav.recollections')}</NavItem> : null}
              {canStoreSamples ? <NavItem to="/storage">{t('specimen:nav.storage')}</NavItem> : null}
              {canSeeRacks ? <NavItem to="/racks">{t('specimen:nav.racks')}</NavItem> : null}
              {canDisposeSamples ? <NavItem to="/disposals">{t('specimen:nav.disposals')}</NavItem> : null}
              {canManageDowntime ? <NavItem to="/downtime">{t('specimen:nav.downtime')}</NavItem> : null}
              {canReviewBackEntries ? <NavItem to="/back-entries">{t('orders:nav.backEntries')}</NavItem> : null}
              {canSendOut ? <NavItem to="/send-outs">{t('orders:nav.sendOuts')}</NavItem> : null}
              {canManageReferenceLabs ? <NavItem to="/reference-labs">{t('orders:nav.referenceLabs')}</NavItem> : null}
              {canViewResults ? <NavItem to="/results">{t('results:nav.worklist')}</NavItem> : null}
              {canViewResults ? <NavItem to="/critical-calls">{t('results:nav.criticalCalls')}</NavItem> : null}
              {canImportHistory ? <NavItem to="/earlier-results">{t('results:nav.earlierResults')}</NavItem> : null}
              {canViewTat ? <NavItem to="/tat">{t('analytics:nav.tat')}</NavItem> : null}
              {canViewQc ? <NavItem to="/qc">{t('quality:nav.qc')}</NavItem> : null}
              {canConfigureQc ? <NavItem to="/qc-setup">{t('quality:nav.setup')}</NavItem> : null}
              {canViewAccreditations ? <NavItem to="/accreditations">{t('quality:nav.accreditation')}</NavItem> : null}
              {canViewVerifications ? <NavItem to="/lis-verification">{t('quality:nav.verification')}</NavItem> : null}
              {canViewParallelRuns ? <NavItem to="/parallel-runs">{t('quality:nav.parallelRun')}</NavItem> : null}
              {canViewMis ? <NavItem to="/mis">{t('analytics:nav.mis')}</NavItem> : null}
              {canViewReports ? <NavItem to="/reports">{t('reporting:nav.reports')}</NavItem> : null}
              {canConfigureDelivery ? <NavItem to="/report-delivery">{t('reporting:nav.delivery')}</NavItem> : null}
              {canConfigureReports ? <NavItem to="/report-settings">{t('reporting:nav.settings')}</NavItem> : null}
              {canViewAnalyzers ? <NavItem to="/analyzers">{t('instruments:nav.analyzers')}</NavItem> : null}
              {canViewDues ? <NavItem to="/dues">{t('billing:nav.dues')}</NavItem> : null}
              {canApproveDiscounts ? <NavItem to="/discounts">{t('billing:nav.discounts')}</NavItem> : null}
              {canApproveRefunds ? <NavItem to="/refunds">{t('billing:nav.refunds')}</NavItem> : null}
              {canCloseDay ? <NavItem to="/day-close">{t('billing:nav.dayClose')}</NavItem> : null}
              {canViewCloses ? <NavItem to="/day-closes">{t('billing:nav.dayCloses')}</NavItem> : null}
              {canManageBillPrefixes ? <NavItem to="/bill-numbering">{t('billing:nav.billNumbering')}</NavItem> : null}
              {canManageRates ? <NavItem to="/discount-limits">{t('pricing:nav.discountLimits')}</NavItem> : null}
              {canViewNotice ? <NavItem to="/privacy-notice">{t('consent:nav.notice')}</NavItem> : null}
              {canManageRights ? <NavItem to="/rights-requests">{t('consent:nav.rights')}</NavItem> : null}
              {/* The admin reports from the register; everyone else on staff only reports. */}
              {canManageBreaches ? (
                <NavItem to="/breaches">{t('consent:nav.breaches')}</NavItem>
              ) : canReportBreach ? (
                <NavItem to="/breaches/new">{t('consent:nav.reportBreach')}</NavItem>
              ) : null}
              {canViewDevices ? <NavItem to="/lab-connect">{t('connect:nav.devices')}</NavItem> : null}
              {canPairSigningHelper ? <NavItem to="/signing-helper">{t('connect:nav.signingHelper')}</NavItem> : null}
              {canManageSites ? <NavItem to="/sites">{t('platform:nav.sites')}</NavItem> : null}
              {canManageSharedPcs ? <NavItem to="/shared-pcs">{t('platform:nav.sharedPcs')}</NavItem> : null}
              {canManageGateway ? <NavItem to="/payment-gateway">{t('billing:nav.paymentGateway')}</NavItem> : null}
              {canViewStaff ? <NavItem to="/staff">{t('platform:nav.staff')}</NavItem> : null}
              {canApproveSupport ? <NavItem to="/support-access">{t('platform:nav.support')}</NavItem> : null}
              {canExport ? <NavItem to="/data-export">{t('platform:nav.export')}</NavItem> : null}
            </ul>
          </nav>
          <div className="ml-auto flex items-center gap-3">
            <LanguageSelect />
            <span className="text-sm text-muted-foreground">
              {t('session.signedInAs', { name: session.displayName })}
            </span>
            {session.memberships.length > 1 ? (
              <button
                type="button"
                className={cn('text-sm text-primary hover:underline', focusRing)}
                onClick={session.chooseLab}
              >
                {t('actions.switchLab')}
              </button>
            ) : null}
            {/* Our support team is never on a shared PC's shift (ADR-089). */}
            {session.support === undefined ? <SessionActions /> : <SignOutButton />}
          </div>
        </div>
      </header>
      {session.support === undefined ? null : (
        <div role="status" className="border-b border-info/30 bg-info-soft print:hidden">
          <p className="mx-auto max-w-6xl px-4 py-2 text-sm text-info">
            {t('session.supportBanner', {
              lab: session.tenant.tenantName,
              time: formatDateTime(session.support.endsAt, clock),
            })}
          </p>
        </div>
      )}
      <main id="main" tabIndex={-1} className="mx-auto max-w-6xl px-4 py-6 outline-none">
        {session.support === undefined ? <ShiftPrompt /> : null}
        <Outlet />
      </main>
    </div>
  );
}

interface NavItemProps {
  to:
    | '/patients'
    | '/patients/new'
    | '/catalogue'
    | '/tests'
    | '/packages'
    | '/rates'
    | '/bill-numbering'
    | '/discounts'
    | '/dues'
    | '/refunds'
    | '/day-close'
    | '/day-closes'
    | '/discount-limits'
    | '/samples'
    | '/recollections'
    | '/storage'
    | '/racks'
    | '/disposals'
    | '/downtime'
    | '/back-entries'
    | '/send-outs'
    | '/reference-labs'
    | '/results'
    | '/critical-calls'
    | '/earlier-results'
    | '/qc'
    | '/qc-setup'
    | '/accreditations'
    | '/lis-verification'
    | '/parallel-runs'
    | '/tat'
    | '/mis'
    | '/reports'
    | '/analyzers'
    | '/privacy-notice'
    | '/rights-requests'
    | '/breaches'
    | '/breaches/new'
    | '/lab-connect'
    | '/signing-helper'
    | '/report-delivery'
    | '/report-settings'
    | '/sites'
    | '/shared-pcs'
    | '/payment-gateway'
    | '/staff'
    | '/support-access'
    | '/data-export';
  shortcut?: Shortcut;
  children: ReactNode;
}

function NavItem({ to, shortcut, children }: NavItemProps) {
  return (
    <li>
      <Link
        to={to}
        activeOptions={{ exact: true }}
        aria-keyshortcuts={shortcut?.label}
        className={cn(
          'inline-flex items-center gap-2 rounded-md px-3 py-1.5 text-sm hover:bg-muted',
          'aria-[current=page]:bg-muted aria-[current=page]:font-medium',
          focusRing,
        )}
      >
        {children}
        {shortcut === undefined ? null : <Kbd aria-hidden>{shortcut.label}</Kbd>}
      </Link>
    </li>
  );
}
