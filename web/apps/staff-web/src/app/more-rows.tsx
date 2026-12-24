import { useTranslation } from 'react-i18next';
import { Alert } from '@labos/ui';

interface MoreRowsProps {
  /** Whether the server had more rows than it listed. */
  more: boolean | undefined;
  /** How to see the others, such as another filter; left out when working through the list brings them. */
  hint?: string;
}

/** Says that a list was cut at its longest, so nobody takes it for all there is. */
export function MoreRows({ more, hint }: MoreRowsProps) {
  const { t } = useTranslation('common');
  if (more !== true) return null;
  return (
    <Alert tone="warning">
      {t('list.more')} {hint ?? t('list.moreComes')}
    </Alert>
  );
}
