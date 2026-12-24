import { cn, focusRing } from '@labos/ui';
import { Link, Outlet } from '@tanstack/react-router';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { LabPermissions } from '../features/labs/permissions';
import { UndeliveredPermissions } from '../features/undelivered/permissions';
import { useCan, useOperator } from './session';
import { SignOutButton } from './sign-out';

/** The frame around every screen: the console, its navigation and the operator. */
export function Shell() {
  const { t } = useTranslation(['common', 'ops']);
  const operator = useOperator();
  const canView = useCan(LabPermissions.view);
  const canSetUp = useCan(LabPermissions.setUp);
  const canRecover = useCan(UndeliveredPermissions.recover);

  return (
    <div className="min-h-screen">
      <a
        href="#main"
        className={cn(
          'sr-only rounded-md bg-surface px-3 py-2 focus:not-sr-only focus:absolute focus:top-2 focus:left-2',
          focusRing,
        )}
      >
        {t('app.skipToContent')}
      </a>
      <header className="border-b border-border bg-surface">
        <div className="mx-auto flex h-14 max-w-6xl items-center gap-6 px-4">
          <span className="font-semibold">{t('ops:app.name')}</span>
          <nav aria-label={t('ops:app.mainNavigation')}>
            <ul className="flex gap-1">
              {canView ? <NavItem to="/labs">{t('ops:nav.labs')}</NavItem> : null}
              {canSetUp ? <NavItem to="/labs/new">{t('ops:nav.setUp')}</NavItem> : null}
              {canRecover ? <NavItem to="/undelivered">{t('ops:nav.undelivered')}</NavItem> : null}
            </ul>
          </nav>
          <div className="ml-auto flex items-center gap-3">
            <span className="text-sm text-muted-foreground">
              {t('session.signedInAs', { name: operator.displayName })}
            </span>
            <SignOutButton />
          </div>
        </div>
      </header>
      <main id="main" tabIndex={-1} className="mx-auto max-w-6xl px-4 py-6 outline-none">
        <Outlet />
      </main>
    </div>
  );
}

function NavItem({ to, children }: { to: '/labs' | '/labs/new' | '/undelivered'; children: ReactNode }) {
  return (
    <li>
      <Link
        to={to}
        activeOptions={{ exact: true }}
        className={cn(
          'inline-flex items-center rounded-md px-3 py-1.5 text-sm hover:bg-muted',
          'aria-[current=page]:bg-muted aria-[current=page]:font-medium',
          focusRing,
        )}
      >
        {children}
      </Link>
    </li>
  );
}
