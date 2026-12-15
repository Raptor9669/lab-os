/** The connect module's permissions (server: ConnectConfiguration). */
export const ConnectPermissions = {
  viewDevices: 'connect.device.view',
  enrol: 'connect.device.enrol',
  revoke: 'connect.device.revoke',
  viewPrinters: 'connect.printer.view',
  managePrinters: 'connect.printer.manage',
} as const;

/** The plan feature of Lab Connect (server: ConnectFeatures). Every LIS plan includes it. */
export const DEVICES_FEATURE = 'connect.devices';
