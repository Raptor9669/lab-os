/** The catalog module's permissions (server: CatalogConfiguration). */
export const CatalogPermissions = {
  view: 'catalog.mapping.view',
  import: 'catalog.mapping.import',
  propose: 'catalog.mapping.propose',
  approve: 'catalog.mapping.approve',
} as const;

/** The plan feature of the test catalogue screen (server: CatalogFeatures). Every LIS plan includes it. */
export const TESTS_FEATURE = 'catalog.tests';
