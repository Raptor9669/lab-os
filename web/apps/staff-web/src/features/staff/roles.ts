import { type RoleGrant, type Site, StaffRole } from '@labos/api-client/platform';

/** The standard roles, in the order the lab admin sees them: the one that manages the rest first. */
export const ROLES: readonly StaffRole[] = [
  StaffRole['lab-admin'],
  StaffRole['front-desk'],
  StaffRole.phlebotomist,
  StaffRole.technologist,
  StaffRole.signatory,
  StaffRole['quality-manager'],
  StaffRole.accounts,
];

const EVERY_SITE = '*';

/** One grant as a key, for a set of them: the role, and its site or every site. */
export type GrantKey = `${StaffRole}@${string}`;

export function keyOf(role: StaffRole, siteId?: string): GrantKey {
  return `${role}@${siteId ?? EVERY_SITE}`;
}

export function keysOf(grants: readonly RoleGrant[]): ReadonlySet<GrantKey> {
  return new Set(grants.map((grant) => keyOf(grant.role, grant.siteId)));
}

/** The grants for a set of keys, every-site grants of each role first. */
export function grantsOf(keys: ReadonlySet<GrantKey>): RoleGrant[] {
  return [...keys]
    .map((key) => {
      const [role = '', site = EVERY_SITE] = key.split('@');
      return site === EVERY_SITE ? { role: role as StaffRole } : { role: role as StaffRole, siteId: site };
    })
    .sort((a, b) => ROLES.indexOf(a.role) - ROLES.indexOf(b.role) || (a.siteId ?? '').localeCompare(b.siteId ?? ''));
}

/** Whether two sets hold the same grants. */
export function sameGrants(a: ReadonlySet<GrantKey>, b: ReadonlySet<GrantKey>): boolean {
  return a.size === b.size && [...a].every((key) => b.has(key));
}

/**
 * The sites a role can be given for: the open ones, and any closed one the account still holds a
 * role at, so the screen shows it.
 */
export function sitesToShow(sites: readonly Site[], keys: ReadonlySet<GrantKey>): Site[] {
  return sites.filter((site) => site.status === 'active' || ROLES.some((role) => keys.has(keyOf(role, site.id))));
}
