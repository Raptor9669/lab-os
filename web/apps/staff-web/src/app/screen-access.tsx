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
  /** Whether the screen only shows records, so it still opens after the plan leaves its feature out (ADR-152). */
  readable?: boolean;
  /** The permission the screen needs (guide §8.4). */
  permission: string;
  children: ReactNode;
}

/**
 * Shows a screen only when the lab's plan includes its feature and the user holds its permission,
 * and otherwise says which is missing. A [readable] screen of a feature the lab once had opens, saying
 * that nothing on it can be changed. The server checks all of it anyway.
 */
export function ScreenAccess({ feature, readable = false, permission, children }: ScreenAccessProps) {
  const { t } = useTranslation();
  const { features, readOnlyFeatures, permissions } = useSession();
  const included = feature === undefined || features.has(feature);
  if (!included && !(readable && readOnlyFeatures.has(feature))) return <Refusal reason="notIncluded" />;
  if (!permissions.has(permission)) return <Refusal reason="noPermission" />;
  if (included) return children;
  return (
    <div className="flex flex-col gap-4">
      <Alert tone="info">{t('screenAccess.readOnly')}</Alert>
      {children}
    </div>
  );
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
