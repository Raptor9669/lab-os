/**
 * The tenant export (server: SaasConfiguration, ADR-091). Every plan includes it, so its screen has
 * no plan feature.
 */
export const ExportPermissions = {
  manage: 'saas.export.manage',
} as const;
