/** What operators may do with labs (ADR-035). Every operator holds them all for now. */
export const LabPermissions = {
  view: 'saas.lab.view',
  setUp: 'saas.lab.set-up',
  changePlan: 'saas.plan.change',
  manageSites: 'saas.site.manage',
} as const;

/** What operators may do about support sessions with a lab (ADR-089). */
export const SupportPermissions = {
  request: 'saas.support-session.request',
} as const;

/** What operators may see of a lab's services, none of it patient data (ADR-035). */
export const ServicePermissions = {
  viewDevices: 'connect.device.oversee',
  viewFailedMessages: 'integration.failed-message.view',
} as const;
