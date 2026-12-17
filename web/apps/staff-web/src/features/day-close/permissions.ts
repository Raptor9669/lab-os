/** Who closes a day and who sees every close (server: BillingConfiguration, ADR-056). */
export const DayClosePermissions = {
  /** Whoever takes payments closes their own day. */
  close: 'billing.payment.create',
  view: 'billing.close.view',
} as const;
