import { Alert } from '@labos/ui';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { useCan, useIncludes } from './session';

interface ScreenAccessProps {
  /** The plan feature the screen belongs to (guide §9.4). */
  feature: string;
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
  const included = useIncludes(feature);
  const allowed = useCan(permission);
  if (!included) return <Alert tone="info">{t('errors.PLATFORM_FEATURE_NOT_INCLUDED')}</Alert>;
  if (!allowed) return <Alert tone="danger">{t('errors.PLATFORM_PERMISSION_DENIED')}</Alert>;
  return children;
}
