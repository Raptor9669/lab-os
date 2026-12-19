/**
 * Support sessions (server: SaasConfiguration, ADR-089). Every plan includes them, so their screen
 * has no plan feature.
 */
export const SupportPermissions = {
  approve: 'saas.support-session.approve',
} as const;
