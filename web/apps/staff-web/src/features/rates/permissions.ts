/** The pricing module's permissions (server: PricingConfiguration). */
export const RatePermissions = {
  view: 'pricing.rate.view',
  manage: 'pricing.rate.manage',
  quote: 'pricing.quote.view',
} as const;

/** The plan feature of the rate card (server: PricingFeatures). Every LIS plan includes it. */
export const RATES_FEATURE = 'pricing.rates';
