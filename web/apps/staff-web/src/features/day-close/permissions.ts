/** Who closes a day and who sees every close (server: BillingConfiguration, ADR-056). */
export const DayClosePermissions = {
  /** Whoever takes payments closes their own day. */
  close: 'billing.payment.create',
  view: 'billing.close.view',
  /** Closing the day of someone who can't, such as one who left (ADR-139). */
  closeForOthers: 'billing.close.manage',
} as const;
