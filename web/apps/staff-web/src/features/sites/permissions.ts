/**
 * The platform's site permissions (server: PlatformConfiguration). Every plan has sites, so their
 * screens have no plan feature.
 */
export const SitePermissions = {
  view: 'platform.site.view',
  manage: 'platform.site.manage',
} as const;
