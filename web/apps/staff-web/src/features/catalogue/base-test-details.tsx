import type { BaseTest } from '@labos/api-client/catalog';
import { useTranslation } from 'react-i18next';

/** A base test's name, with the codes and specimen a pathologist checks a mapping against. */
export function BaseTestDetails({ baseTest }: { baseTest: BaseTest }) {
  const { t } = useTranslation('catalog');
  return (
    <div className="flex flex-col">
      <span className="font-medium">{baseTest.name}</span>
      <span className="text-sm text-muted-foreground">
        {t('baseTest.details', { loinc: baseTest.loinc, specimen: baseTest.specimen })}
        {baseTest.unit === undefined ? null : <> · {t('baseTest.unit', { unit: baseTest.unit })}</>}
      </span>
    </div>
  );
}
