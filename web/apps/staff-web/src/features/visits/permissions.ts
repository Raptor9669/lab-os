/** The orders module's permissions (server: OrdersConfiguration). */
export const VisitPermissions = {
  create: 'orders.visit.create',
  /** Held by the desk and the lab admin: correcting a visit's referring doctor (ADR-074). */
  correct: 'orders.visit.correct',
  view: 'orders.visit.view',
  /** Held by the desk and the lab admin: registering a visit done on paper during an outage (ADR-092). */
  backEnter: 'orders.visit.back-enter',
  /** Held by the lab admin: reviewing back-entered visits (ADR-092). */
  reviewBackEntries: 'orders.back-entry.review',
} as const;

/** The plan feature of visits (server: OrdersFeatures). Every LIS plan includes it. */
export const VISITS_FEATURE = 'orders.visits';
