import { Alert } from '@labos/ui';
import { useTranslation } from 'react-i18next';

/** For a screen the user reached without the permission it needs. */
export function PermissionDenied() {
  const { t } = useTranslation();
  return <Alert tone="danger">{t('errors.PLATFORM_PERMISSION_DENIED')}</Alert>;
}
