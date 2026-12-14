import { Alert } from '@labos/ui';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { useSession } from './session';

interface ScreenAccessProps {
  /**
   * The plan feature the screen belongs to (guide §9.4). Compliance screens have none, because every
   * plan has them (plan §5.2).
   */
  feature?: string;
  /** The permission the screen needs (guide §8.4). */
  permission: string;
  children: ReactNode;
}

/**
 * Shows a screen only when the lab's plan includes its feature and the user holds its permission,
 * and otherwise says which is missing. The server checks both anyway.
 */
export function ScreenAccess({ feature, permission, children }: ScreenAccessProps) {
  const { t } = useTranslation();
  const { features, permissions } = useSession();
  if (feature !== undefined && !features.has(feature))
    return <Alert tone="info">{t('errors.PLATFORM_FEATURE_NOT_INCLUDED')}</Alert>;
  if (!permissions.has(permission)) return <Alert tone="danger">{t('errors.PLATFORM_PERMISSION_DENIED')}</Alert>;
  return children;
}
