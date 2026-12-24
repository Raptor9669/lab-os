/** The connect module's permissions (server: ConnectConfiguration). */
export const ConnectPermissions = {
  viewDevices: 'connect.device.view',
  enrol: 'connect.device.enrol',
  revoke: 'connect.device.revoke',
  manageOfflineAlerts: 'connect.offline-alert.manage',
  viewPrinters: 'connect.printer.view',
  managePrinters: 'connect.printer.manage',
  /** Held by signatories: pairing, and revoking, their own signing helpers (ADR-049). */
  pairSigningHelper: 'connect.signing-helper.pair',
} as const;

/** The plan feature of Lab Connect (server: ConnectFeatures). Every LIS plan includes it. */
export const DEVICES_FEATURE = 'connect.devices';
