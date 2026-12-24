/**
 * Emergency access to restricted records (server: PlatformConfiguration). Every plan has it, so its
 * screen has no plan feature.
 */
export const EmergencyAccessPermissions = {
  open: 'platform.emergency-access.open',
  review: 'platform.emergency-access.review',
} as const;
