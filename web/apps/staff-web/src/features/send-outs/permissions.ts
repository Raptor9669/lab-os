/** Send-outs' permissions (server: OrdersConfiguration, ADR-066). */
export const SendOutPermissions = {
  /** Send tests out, record the reports that come back, and see the reference labs. */
  manage: 'orders.send-out.manage',
  /** Add and retire reference labs. */
  manageReferenceLabs: 'orders.reference-lab.manage',
} as const;
