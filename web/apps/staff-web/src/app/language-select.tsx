import { isLanguage, languages } from '@labos/i18n';
import { Select } from '@labos/ui';
import { useTranslation } from 'react-i18next';
import { storeLanguage } from './language';

export function LanguageSelect() {
  const { t, i18n } = useTranslation();
  return (
    <Select
      aria-label={t('language.label')}
      className="h-8 w-auto"
      value={i18n.resolvedLanguage}
      onChange={(event) => {
        const language = event.target.value;
        if (!isLanguage(language)) return;
        storeLanguage(language);
        void i18n.changeLanguage(language);
      }}
    >
      {languages.map((language) => (
        <option key={language} value={language} lang={language}>
          {t(`language.${language}`)}
        </option>
      ))}
    </Select>
  );
}
