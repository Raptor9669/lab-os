import { Alert } from '@labos/ui';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { useCan } from './session';

/** Shows a screen only to an operator who holds its permission. The server checks it anyway. */
export function ScreenAccess({ permission, children }: { permission: string; children: ReactNode }) {
  const { t } = useTranslation();
  if (!useCan(permission)) return <Alert tone="danger">{t('errors.PLATFORM_PERMISSION_DENIED')}</Alert>;
  return children;
}
