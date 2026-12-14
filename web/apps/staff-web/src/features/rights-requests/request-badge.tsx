import type { RightsRequest } from '@labos/api-client/consent';
import { Badge } from '@labos/ui';
import { useTranslation } from 'react-i18next';
import { outcomeTones, standing, statusTones, timerTones } from './format';

/** Where a request stands, in one badge: its outcome once closed, a deadline near or past, else its status. */
export function RequestBadge({ request }: { request: RightsRequest }) {
  const { t } = useTranslation('consent');
  const shown = standing(request);
  switch (shown.kind) {
    case 'outcome':
      return <Badge tone={outcomeTones[shown.value]}>{t(`rights.outcomes.${shown.value}`)}</Badge>;
    case 'timer':
      return <Badge tone={timerTones[shown.value]}>{t(`rights.timer.${shown.value}`)}</Badge>;
    case 'status':
      return <Badge tone={statusTones[shown.value]}>{t(`rights.status.${shown.value}`)}</Badge>;
  }
}
