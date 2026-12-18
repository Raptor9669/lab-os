/** The orders module's permissions (server: OrdersConfiguration). */
export const VisitPermissions = {
  create: 'orders.visit.create',
  /** Held by the desk and the lab admin: correcting a visit's referring doctor (ADR-074). */
  correct: 'orders.visit.correct',
  view: 'orders.visit.view',
} as const;

/** The plan feature of visits (server: OrdersFeatures). Every LIS plan includes it. */
export const VISITS_FEATURE = 'orders.visits';
