/** The analytics module's permissions (server: AnalyticsConfiguration). */
export const AnalyticsPermissions = {
  viewTat: 'analytics.tat.view',
  viewMis: 'analytics.mis.view',
} as const;

/** The plan feature of the TAT board (server: AnalyticsFeatures). Every LIS plan includes it from version 14. */
export const TAT_FEATURE = 'analytics.tat';

/** The plan feature of basic MIS (server: AnalyticsFeatures). Every LIS plan includes it from version 14. */
export const MIS_FEATURE = 'analytics.mis';
