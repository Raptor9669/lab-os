import i18next, { type i18n as I18n } from 'i18next';
import { initReactI18next } from 'react-i18next';
import { defaultNamespace, fallbackLanguage, type Language, languages, namespaces, resources } from './resources';

/**
 * An i18next instance for [language], ready at once: the catalogues are bundled, so nothing loads
 * over the network and no screen shows untranslated keys while it waits.
 */
export function createI18n(language: Language): I18n {
  const instance = i18next.createInstance();
  void instance.use(initReactI18next).init({
    lng: language,
    fallbackLng: fallbackLanguage,
    supportedLngs: languages,
    resources,
    ns: namespaces,
    defaultNS: defaultNamespace,
    initAsync: false,
    // React escapes what it renders.
    interpolation: { escapeValue: false },
  });
  return instance;
}
