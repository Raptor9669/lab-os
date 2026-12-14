/**
 * The platform's staff permissions (server: PlatformConfiguration). Every plan includes managing
 * staff, so its screens have no plan feature.
 */
export const StaffPermissions = {
  view: 'platform.staff.view',
  manage: 'platform.staff.manage',
} as const;
