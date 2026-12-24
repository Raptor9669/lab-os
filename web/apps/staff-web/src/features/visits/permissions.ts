/** The orders module's permissions (server: OrdersConfiguration). */
export const VisitPermissions = {
  create: 'orders.visit.create',
  /** Held by the desk and the lab admin: correcting a visit's referring doctor (ADR-074). */
  correct: 'orders.visit.correct',
  /** Held by the lab admin and signatories: moving a visit made on the wrong patient (ADR-141). */
  move: 'orders.visit.move',
  /** Held by the desk, the lab admin and signatories: cancelling a visit's tests (ADR-100). */
  cancelTests: 'orders.visit.cancel-tests',
  /** Held by the lab admin and signatories: cancelling a test that has all its values (ADR-100). */
  cancelResultedTests: 'orders.visit.cancel-resulted-tests',
  view: 'orders.visit.view',
  /** Held by the desk and the lab admin: registering a visit done on paper during an outage (ADR-092). */
  backEnter: 'orders.visit.back-enter',
  /** Held by the lab admin: reviewing back-entered visits (ADR-092). */
  reviewBackEntries: 'orders.back-entry.review',
} as const;

/** The plan feature of visits (server: OrdersFeatures). Every LIS plan includes it. */
export const VISITS_FEATURE = 'orders.visits';
