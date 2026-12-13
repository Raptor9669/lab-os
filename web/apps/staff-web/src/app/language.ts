import { fallbackLanguage, isLanguage, type Language } from '@labos/i18n';

const LANGUAGE_KEY = 'labos.language';

/** The language this browser last chose. */
export function storedLanguage(): Language {
  const stored = localStorage.getItem(LANGUAGE_KEY);
  return isLanguage(stored) ? stored : fallbackLanguage;
}

export function storeLanguage(language: Language): void {
  localStorage.setItem(LANGUAGE_KEY, language);
  document.documentElement.lang = language;
}
