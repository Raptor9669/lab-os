import { createRootRoute, createRoute, createRouter, type RouterHistory } from '@tanstack/react-router';
import { redirect } from '@tanstack/react-router';
import { CataloguePage } from '../features/catalogue/catalogue-page';
import { ConsentCapturePage } from '../features/consent/capture-page';
import { ConsentInvitationPage } from '../features/consent/invitation-page';
import { ConsentWithdrawalPage } from '../features/consent/withdrawal-page';
import { RecordRightsRequestPage } from '../features/rights-requests/record-request-page';
import { RightsRequestPage } from '../features/rights-requests/request-page';
import { RightsRequestQueuePage } from '../features/rights-requests/request-queue-page';
import { PrivacyNoticePage } from '../features/privacy-notice/notice-page';
import { PatientPage } from '../features/patients/patient-page';
import { RegisterPatientPage } from '../features/patients/register-page';
import { PatientSearchPage } from '../features/patients/search-page';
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

export const patientRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/patients/$patientId',
  component: PatientPage,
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

const privacyNoticeRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/privacy-notice',
  component: PrivacyNoticePage,
});

const routeTree = rootRoute.addChildren([
  indexRoute,
  patientSearchRoute,
  registerPatientRoute,
  patientRoute,
  consentCaptureRoute,
  consentInvitationRoute,
  consentWithdrawalRoute,
  recordRightsRequestRoute,
  rightsRequestQueueRoute,
  rightsRequestRoute,
  catalogueRoute,
  privacyNoticeRoute,
]);

export function createAppRouter(history?: RouterHistory) {
  return createRouter({ routeTree, ...(history === undefined ? {} : { history }) });
}

declare module '@tanstack/react-router' {
  interface Register {
    router: ReturnType<typeof createAppRouter>;
  }

  interface HistoryState {
    /** The number of a patient just registered, for the patient screen to confirm. */
    registeredNumber?: string;
  }
}
