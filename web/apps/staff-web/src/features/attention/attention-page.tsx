import { type AttentionItem, type AttentionKind, useListAttention } from '@labos/api-client/platform';
import { formatDateTime } from '@labos/i18n';
import { Badge, Card, CardContent, CardHeader } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';

/** The screen on which each kind is dealt with. */
const SCREENS = {
  'breach-open': '/breaches',
  'rights-request-due': '/rights-requests',
  'own-certificate-ending': '/signing-helper',
  'certificate-ending': '/staff',
  'client-over-limit': '/client-accounts',
  'set-up-site': '/sites',
  'set-up-notice': '/privacy-notice',
  'set-up-tests': '/tests',
  'set-up-prices': '/rates',
  'set-up-signing': '/staff',
  'set-up-escalation': '/critical-calls',
} as const satisfies Record<AttentionKind, string>;

/** What waits for the staff member to act on, each with the screen to do it on (ADR-150). Anyone may open it. */
export function AttentionPage() {
  const { t } = useTranslation(['platform', 'common']);
  useDocumentTitle(t('attention.title'));
  const attention = useListAttention({ query: { refetchOnMount: 'always' } });
  return (
    <Card className="max-w-3xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('attention.title')}</h1>
        <p className="text-muted-foreground">{t('attention.intro')}</p>
      </CardHeader>
      <CardContent>
        {attention.isError ? (
          <ProblemAlert problem={attention.error} onRetry={() => void attention.refetch()} />
        ) : attention.isPending ? (
          <p aria-busy className="text-muted-foreground">
            {t('common:status.loading')}
          </p>
        ) : attention.data.items.length === 0 ? (
          <p>{t('attention.none')}</p>
        ) : (
          <ul className="flex flex-col divide-y divide-border">
            {attention.data.items.map((item) => (
              <Item key={item.kind} item={item} />
            ))}
          </ul>
        )}
      </CardContent>
    </Card>
  );
}

function Item({ item }: { item: AttentionItem }) {
  const { t } = useTranslation('platform');
  const clock = useLabClock();
  const [openedAt] = useState(() => Date.now());
  const { kind, count, dueAt } = item;
  return (
    <li className="flex flex-col gap-1 py-3">
      <span className="flex flex-wrap items-center gap-2">
        <Link to={SCREENS[kind]} className="font-medium text-primary underline-offset-4 hover:underline">
          {t(`attention.kinds.${kind}.title`, { count })}
        </Link>
        {dueAt === undefined ? null : Date.parse(dueAt) < openedAt ? (
          <Badge tone="danger">{t('attention.passed', { time: formatDateTime(dueAt, clock) })}</Badge>
        ) : (
          <Badge tone="warning">{t('attention.due', { time: formatDateTime(dueAt, clock) })}</Badge>
        )}
      </span>
      <span className="text-sm text-muted-foreground">{t(`attention.kinds.${kind}.body`)}</span>
    </li>
  );
}
