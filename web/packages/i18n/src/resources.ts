import enAnalytics from './locales/en/analytics.json';
import enBilling from './locales/en/billing.json';
import enCatalog from './locales/en/catalog.json';
import enCommon from './locales/en/common.json';
import enConnect from './locales/en/connect.json';
import enConsent from './locales/en/consent.json';
import enErrors from './locales/en/errors.json';
import enIdentity from './locales/en/identity.json';
import enInstruments from './locales/en/instruments.json';
import enOps from './locales/en/ops.json';
import enOrders from './locales/en/orders.json';
import enPlatform from './locales/en/platform.json';
import enPricing from './locales/en/pricing.json';
import enQuality from './locales/en/quality.json';
import enReporting from './locales/en/reporting.json';
import enResults from './locales/en/results.json';
import enSpecimen from './locales/en/specimen.json';
import enStatutory from './locales/en/statutory.json';
import hiAnalytics from './locales/hi/analytics.json';
import hiBilling from './locales/hi/billing.json';
import hiCatalog from './locales/hi/catalog.json';
import hiCommon from './locales/hi/common.json';
import hiConnect from './locales/hi/connect.json';
import hiConsent from './locales/hi/consent.json';
import hiErrors from './locales/hi/errors.json';
import hiIdentity from './locales/hi/identity.json';
import hiInstruments from './locales/hi/instruments.json';
import hiOps from './locales/hi/ops.json';
import hiOrders from './locales/hi/orders.json';
import hiPlatform from './locales/hi/platform.json';
import hiPricing from './locales/hi/pricing.json';
import hiQuality from './locales/hi/quality.json';
import hiReporting from './locales/hi/reporting.json';
import hiResults from './locales/hi/results.json';
import hiSpecimen from './locales/hi/specimen.json';
import hiStatutory from './locales/hi/statutory.json';

/** The languages staff screens come in (plan §11). English is the fallback for anything missing. */
export const languages = ['en', 'hi'] as const;
export type Language = (typeof languages)[number];
export const fallbackLanguage: Language = 'en';

export function isLanguage(value: unknown): value is Language {
  return languages.some((language) => language === value);
}

/**
 * Problem messages sit under `errors` in the default namespace, so a problem's `i18nKey`, such as
 * `errors.PLATFORM_NOT_FOUND`, is a key as it stands. Each module's screens have a namespace, and
 * the ops console, our own team's app, has its own (ADR-035).
 */
const en = {
  common: { ...enCommon, errors: enErrors },
  analytics: enAnalytics,
  billing: enBilling,
  catalog: enCatalog,
  connect: enConnect,
  consent: enConsent,
  identity: enIdentity,
  instruments: enInstruments,
  ops: enOps,
  orders: enOrders,
  platform: enPlatform,
  pricing: enPricing,
  quality: enQuality,
  reporting: enReporting,
  results: enResults,
  specimen: enSpecimen,
  statutory: enStatutory,
};

const hi: typeof en = {
  common: { ...hiCommon, errors: hiErrors },
  analytics: hiAnalytics,
  billing: hiBilling,
  catalog: hiCatalog,
  connect: hiConnect,
  consent: hiConsent,
  identity: hiIdentity,
  instruments: hiInstruments,
  ops: hiOps,
  orders: hiOrders,
  platform: hiPlatform,
  pricing: hiPricing,
  quality: hiQuality,
  reporting: hiReporting,
  results: hiResults,
  specimen: hiSpecimen,
  statutory: hiStatutory,
};

export const resources: Record<Language, typeof en> = { en, hi };
export const defaultNamespace = 'common';
export type Namespace = keyof typeof en;
export const namespaces = Object.keys(en) as Namespace[];
