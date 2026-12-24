import {
  type StaffRegistration,
  type StandingRegistration,
  useListStaffRegistrations,
} from '@labos/api-client/platform';
import { formatDate } from '@labos/i18n';
import { Alert, Badge, Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { StaffPermissions } from './permissions';
import { hours } from './training-hours';

export function StaffRegistrationsPage() {
  const { t } = useTranslation('platform');
  useDocumentTitle(t('registrations.title'));
  return (
    <ScreenAccess permission={StaffPermissions.view}>
      <Registrations />
    </ScreenAccess>
  );
}

/** Whether a registration has ended or is about to, so the lab admin must act. */
function ending(staff: StaffRegistration): boolean {
  return [staff.council, staff.ncahp].some((it) => it !== undefined && it.standing !== 'valid');
}

/** How the professional registrations of the lab's staff stand (ADR-117), those ending first. */
function Registrations() {
  const { t } = useTranslation(['platform', 'common']);
  const registrations = useListStaffRegistrations();
  const items = registrations.data?.items ?? [];
  const needed = registrations.data?.minutesNeeded ?? 0;
  return (
    <div className="flex flex-col gap-6">
      <header className="flex max-w-3xl flex-col gap-1">
        <h1 className="text-xl font-semibold">{t('registrations.title')}</h1>
        <p className="text-muted-foreground">{t('registrations.intro')}</p>
      </header>
      {registrations.isError ? (
        <ProblemAlert problem={registrations.error} onRetry={() => void registrations.refetch()} />
      ) : registrations.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : items.length === 0 ? (
        <p className="text-muted-foreground">{t('registrations.empty')}</p>
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('staff.name')}</TableHeader>
              <TableHeader>{t('registrations.council')}</TableHeader>
              <TableHeader>{t('registrations.ncahp')}</TableHeader>
              <TableHeader>{t('registrations.training')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {[...items.filter(ending), ...items.filter((it) => !ending(it))].map((staff) => (
              <TableRow key={staff.userId}>
                <TableCell>
                  <Link
                    to="/staff/$userId"
                    params={{ userId: staff.userId }}
                    className="font-medium text-primary underline-offset-4 hover:underline"
                  >
                    {staff.displayName}
                  </Link>
                </TableCell>
                <TableCell>
                  <Standing registration={staff.council} />
                </TableCell>
                <TableCell>
                  <Standing registration={staff.ncahp} />
                </TableCell>
                <TableCell>
                  {staff.technologist
                    ? t('registrations.hours', { done: hours(staff.minutesInYear), needed: hours(needed) })
                    : '–'}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </div>
  );
}

const TONES = { valid: 'success', expiring: 'warning', expired: 'danger' } as const;

function Standing({ registration }: { registration: StandingRegistration | undefined }) {
  const { t } = useTranslation('platform');
  if (registration === undefined) return <>{t('registrations.none')}</>;
  return (
    <span className="flex flex-wrap items-center gap-2">
      <Badge tone={TONES[registration.standing]}>{t(`registrations.standings.${registration.standing}`)}</Badge>
      {registration.validUntil === undefined ? null : formatDate(registration.validUntil)}
    </span>
  );
}

/** Warns on the staff list that registrations have ended or are about to. */
export function EndingRegistrations() {
  const { t } = useTranslation('platform');
  const registrations = useListStaffRegistrations();
  const count = registrations.data?.items.filter(ending).length ?? 0;
  return count === 0 ? null : <Alert tone="warning">{t('registrations.ending', { count })}</Alert>;
}
