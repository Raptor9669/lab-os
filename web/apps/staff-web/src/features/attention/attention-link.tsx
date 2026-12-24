import { useListAttention } from '@labos/api-client/platform';
import { cn, focusRing } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';

const FRESH_MS = 5 * 60_000;

/**
 * How many kinds of thing wait for the staff member, on every screen (ADR-150); nothing while none do. The shell
 * mounts it anew on each screen, which is when it asks again: a timer would keep an unattended PC signed in.
 */
export function AttentionLink() {
  const { t } = useTranslation('platform');
  const attention = useListAttention({ query: { staleTime: FRESH_MS } });
  const count = attention.data?.items.length ?? 0;
  if (count === 0) return null;
  return (
    <Link
      to="/attention"
      className={cn(
        'rounded-md bg-warning-soft px-3 py-1.5 text-sm font-medium text-warning hover:underline',
        focusRing,
      )}
    >
      {t('attention.link', { count })}
    </Link>
  );
}
