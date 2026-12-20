import { Alert } from '@labos/ui';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from './hooks';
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
  const { features, permissions } = useSession();
  if (feature !== undefined && !features.has(feature)) return <Refusal reason="notIncluded" />;
  if (!permissions.has(permission)) return <Refusal reason="noPermission" />;
  return children;
}

const REFUSALS = {
  notIncluded: { tone: 'info', message: 'errors.PLATFORM_FEATURE_NOT_INCLUDED' },
  noPermission: { tone: 'danger', message: 'errors.PLATFORM_PERMISSION_DENIED' },
} as const;

/**
 * Says why a screen isn't shown. The screen names the tab only once it shows, so the refusal names
 * it instead (WCAG 2.4.2).
 */
function Refusal({ reason }: { reason: keyof typeof REFUSALS }) {
  const { t } = useTranslation();
  useDocumentTitle(t(`screenAccess.${reason}`));
  const { tone, message } = REFUSALS[reason];
  return <Alert tone={tone}>{t(message)}</Alert>;
}
