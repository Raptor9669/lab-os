/** The instruments module's permissions (server: InstrumentsConfiguration). */
export const AnalyzerPermissions = {
  view: 'instruments.analyzer.view',
  manage: 'instruments.analyzer.manage',
  approveMappings: 'instruments.mapping.approve',
  approveInterfaces: 'instruments.interface.approve',
  viewMessages: 'instruments.message.view',
  resolveResults: 'instruments.result.resolve',
} as const;

/** The plan feature of analyzer interfaces (server: InstrumentsFeatures). Every LIS plan includes it. */
export const ANALYZERS_FEATURE = 'instruments.analyzers';
