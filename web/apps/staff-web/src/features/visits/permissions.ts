/** The orders module's permissions (server: OrdersConfiguration). */
export const VisitPermissions = {
  create: 'orders.visit.create',
  view: 'orders.visit.view',
} as const;

/** The plan feature of visits (server: OrdersFeatures). Every LIS plan includes it. */
export const VISITS_FEATURE = 'orders.visits';
