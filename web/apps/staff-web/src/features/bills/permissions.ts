/** The billing module's permissions (server: BillingConfiguration). */
export const BillPermissions = {
  create: 'billing.bill.create',
  view: 'billing.bill.view',
  takePayment: 'billing.payment.create',
  managePrefixes: 'billing.prefix.manage',
  manageWording: 'billing.wording.manage',
} as const;

/** The plan feature of bills (server: BillingFeatures). Every LIS plan includes it. */
export const BILLS_FEATURE = 'billing.bills';
