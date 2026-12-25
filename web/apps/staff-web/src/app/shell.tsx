import { formatDateTime } from '@labos/i18n';
import { Button, Kbd, cn, focusRing } from '@labos/ui';
import { Link, Outlet, useNavigate, useRouterState } from '@tanstack/react-router';
import { useId, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { AttentionLink } from '../features/attention/attention-link';
import { PatientPermissions } from '../features/patients/permissions';
import { focusPatientSearch } from '../features/patients/search-input';
import { useLabClock } from './clock';
import { LanguageSelect } from './language-select';
import { type NavEntry, navigationFor } from './navigation';
import { useCan, useSession } from './session';
import { shortcuts, useShortcut } from './shortcuts';
import { SessionActions, ShiftPrompt } from './shared-pc';
import { SignOutButton } from './sign-out';

/** The namespaces that name the navigation's screens, besides the shell's own. */
const NAMESPACES = [
  'common',
  'identity',
  'catalog',
  'pricing',
  'billing',
  'specimen',
  'statutory',
  'orders',
  'results',
  'quality',
  'analytics',
  'reporting',
  'instruments',
  'consent',
  'connect',
  'platform',
] as const;

/**
 * The frame around every screen: the lab, the language and the user across the top, and the
 * navigation down the side, in groups, so that an admin's fifty screens are all within reach. On a
 * narrow screen the navigation opens from a menu button.
 */
export function Shell() {
  const { t } = useTranslation(NAMESPACES);
  const session = useSession();
  const navigate = useNavigate();
  const pathname = useRouterState({ select: (state) => state.location.pathname });
  const canView = useCan(PatientPermissions.view);
  const canRegister = useCan(PatientPermissions.register);
  const groups = useMemo(() => navigationFor(session.permissions, session), [session]);
  const id = useId();
  const [menuOpen, setMenuOpen] = useState(false);
  const clock = useLabClock();

  useShortcut(
    shortcuts.findPatient,
    () => {
      if (pathname === '/patients') focusPatientSearch();
      else void navigate({ to: '/patients' });
    },
    canView,
  );
  useShortcut(shortcuts.newPatient, () => void navigate({ to: '/patients/new' }), canRegister);

  return (
    <div className="flex min-h-screen flex-col">
      <a
        href="#main"
        className={cn(
          'sr-only rounded-md bg-surface px-3 py-2 focus:not-sr-only focus:absolute focus:top-2 focus:left-2',
          focusRing,
        )}
      >
        {t('app.skipToContent')}
      </a>
      <header className="border-b border-border bg-surface print:hidden">
        <div className="flex min-h-14 flex-wrap items-center gap-x-6 gap-y-2 px-4 py-2">
          <Button
            variant="secondary"
            className="lg:hidden"
            aria-expanded={menuOpen}
            aria-controls={`${id}-navigation`}
            onClick={() => {
              setMenuOpen(!menuOpen);
            }}
          >
            {t('app.menu')}
          </Button>
          <div className="flex items-baseline gap-2">
            <span className="font-semibold">{t('app.name')}</span>
            <span className="text-sm text-muted-foreground">{session.tenant.tenantName}</span>
          </div>
          <div className="ml-auto flex flex-wrap items-center gap-3">
            <AttentionLink key={pathname} />
            <LanguageSelect />
            <span className="text-sm text-muted-foreground">
              {t('session.signedInAs', { name: session.displayName })}
            </span>
            {session.memberships.length > 1 ? (
              <button
                type="button"
                className={cn('text-sm text-primary hover:underline', focusRing)}
                onClick={session.chooseLab}
              >
                {t('actions.switchLab')}
              </button>
            ) : null}
            {/* Our support team is never on a shared PC's shift (ADR-089). */}
            {session.support === undefined ? <SessionActions /> : <SignOutButton />}
          </div>
        </div>
      </header>
      {session.support === undefined ? null : (
        <div role="status" className="border-b border-info/30 bg-info-soft print:hidden">
          <p className="px-4 py-2 text-sm text-info">
            {t('session.supportBanner', {
              lab: session.tenant.tenantName,
              time: formatDateTime(session.support.endsAt, clock),
            })}
          </p>
        </div>
      )}
      <div className="flex flex-1 flex-col lg:flex-row">
        {/* As tall as the page, so its background reaches the bottom under a short menu. */}
        <div className="shrink-0 border-border bg-surface print:hidden lg:border-r">
          <nav
            id={`${id}-navigation`}
            aria-label={t('app.mainNavigation')}
            className={cn(
              'flex-col gap-4 border-border px-2 py-4 max-lg:border-b',
              'lg:sticky lg:top-0 lg:flex lg:max-h-screen lg:w-60 lg:overflow-y-auto',
              menuOpen ? 'flex' : 'hidden',
            )}
          >
            {groups.map((group) => (
              <div key={group.id} className="flex flex-col gap-1">
                <p id={`${id}-${group.id}`} className="px-3 text-xs font-semibold text-muted-foreground uppercase">
                  {t(`navigation.${group.id}`)}
                </p>
                <ul aria-labelledby={`${id}-${group.id}`} className="flex flex-col">
                  {group.items.map((entry) => (
                    <NavItem
                      key={entry.to}
                      entry={entry}
                      onNavigate={() => {
                        setMenuOpen(false);
                      }}
                    >
                      {t(entry.label)}
                    </NavItem>
                  ))}
                </ul>
              </div>
            ))}
          </nav>
        </div>
        <main id="main" tabIndex={-1} className="min-w-0 flex-1 px-4 py-6 outline-none">
          <div className="mx-auto max-w-6xl">
            {session.support === undefined ? <ShiftPrompt /> : null}
            <Outlet />
          </div>
        </main>
      </div>
    </div>
  );
}

interface NavItemProps {
  entry: NavEntry;
  /** Closes the menu a narrow screen opened the navigation from. */
  onNavigate: () => void;
  children: string;
}

function NavItem({ entry, onNavigate, children }: NavItemProps) {
  const shortcut = 'shortcut' in entry ? entry.shortcut : undefined;
  return (
    <li>
      <Link
        to={entry.to}
        activeOptions={{ exact: true }}
        aria-keyshortcuts={shortcut?.label}
        onClick={onNavigate}
        className={cn(
          'flex items-center justify-between gap-2 rounded-md px-3 py-1.5 text-sm hover:bg-muted',
          'aria-[current=page]:bg-muted aria-[current=page]:font-medium',
          focusRing,
        )}
      >
        {children}
        {shortcut === undefined ? null : <Kbd aria-hidden>{shortcut.label}</Kbd>}
      </Link>
    </li>
  );
}
