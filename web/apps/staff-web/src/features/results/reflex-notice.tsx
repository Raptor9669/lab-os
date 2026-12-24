import { useListReflexOrders } from '@labos/api-client/results';
import { Alert } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { useCan, useIncludes } from '../../app/session';
import { RESULTS_FEATURE, ResultPermissions } from './permissions';

/**
 * Says, to those who decide, that tests an abnormal value of the visit called for still wait
 * (ADR-112): before they sign its report, since a test added after needs an amendment.
 */
export function ReflexNotice({ visitId }: { visitId: string }) {
  const { t } = useTranslation('results');
  const included = useIncludes(RESULTS_FEATURE);
  const enabled = useCan(ResultPermissions.decideReflex) && included;
  const waiting = useListReflexOrders({ visitId }, { query: { enabled } });
  const count = waiting.data?.items.length ?? 0;
  if (!enabled || count === 0) return null;
  return (
    <Alert tone="warning">
      {t('reflex.waiting', { count })}{' '}
      <Link to="/reflex-tests" className="font-medium underline">
        {t('reflex.decide')}
      </Link>
    </Alert>
  );
}
