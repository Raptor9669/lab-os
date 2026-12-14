import './types';

export { createI18n } from './i18n';
export {
  type Clock,
  formatDate,
  formatDateTime,
  formatDateTimeInput,
  formatNumber,
  parseDate,
  parseDateTime,
  todayInIst,
} from './format';
export {
  defaultNamespace,
  fallbackLanguage,
  isLanguage,
  type Language,
  languages,
  type Namespace,
  namespaces,
  resources,
} from './resources';
