import type { SpecimenStatus } from '@labos/api-client/specimen';
import { Badge } from '@labos/ui';
import { useTranslation } from 'react-i18next';

const TONES = {
  labelled: 'neutral',
  collected: 'info',
  'in-transit': 'info',
  received: 'warning',
  accepted: 'success',
  rejected: 'danger',
  stored: 'success',
  disposed: 'neutral',
} as const satisfies Record<SpecimenStatus, 'neutral' | 'info' | 'warning' | 'success' | 'danger'>;

/** The last step recorded for a sample. */
export function SampleStatus({ status }: { status: SpecimenStatus }) {
  const { t } = useTranslation('specimen');
  return <Badge tone={TONES[status]}>{t(`status.${status}`)}</Badge>;
}
