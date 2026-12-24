import { type Site, StaffRole } from '@labos/api-client/platform';
import { cn, ScrollBox } from '@labos/ui';
import { type Ref, useId } from 'react';
import { useTranslation } from 'react-i18next';
import { type GrantKey, keyOf, ROLES, sitesToShow } from './roles';

interface RolesFieldProps {
  /** Every site of the lab. */
  sites: readonly Site[];
  value: ReadonlySet<GrantKey>;
  onChange: (value: ReadonlySet<GrantKey>) => void;
  error?: string | undefined;
  /** Receives the first box, for a form to focus when no role is chosen. */
  inputRef?: Ref<HTMLInputElement>;
  disabled?: boolean;
}

/**
 * The roles someone holds. With one site, each role is for every site; with more, each is for
 * every site or for the sites ticked. The lab admin role is always for every site.
 */
export function RolesField({ sites, value, onChange, error, inputRef, disabled = false }: RolesFieldProps) {
  const { t } = useTranslation('platform');
  const baseId = useId();
  const hintId = `${baseId}-hint`;
  const errorId = `${baseId}-error`;
  const shown = sitesToShow(sites, value);
  const name = (role: StaffRole) => t(`roles.${role}.name`);

  const keysOfRole = (role: StaffRole) => [keyOf(role), ...shown.map((site) => keyOf(role, site.id))];
  const holds = (role: StaffRole) => keysOfRole(role).some((key) => value.has(key));
  /** Gives the role for every site, or takes it away entirely. */
  const setEverySite = (role: StaffRole, on: boolean) => {
    const next = new Set(value);
    keysOfRole(role).forEach((key) => next.delete(key));
    if (on) next.add(keyOf(role));
    onChange(next);
  };
  const setAtSite = (role: StaffRole, site: Site, on: boolean) => {
    const next = new Set(value);
    if (on) next.add(keyOf(role, site.id));
    else next.delete(keyOf(role, site.id));
    onChange(next);
  };

  const describedBy = [hintId, error === undefined ? undefined : errorId].filter(Boolean).join(' ');
  return (
    <fieldset aria-describedby={describedBy} disabled={disabled} className="flex flex-col gap-2">
      <legend className="mb-1 font-semibold">{t('rolesField.legend')}</legend>
      <p id={hintId} className="text-sm text-muted-foreground">
        {t('rolesField.hint')}
      </p>
      {error === undefined ? null : (
        <p id={errorId} className="text-sm font-medium text-danger">
          {error}
        </p>
      )}
      {shown.length <= 1 ? (
        ROLES.map((role, index) => (
          <div key={role} className="flex items-start gap-3 rounded-md bg-muted px-3 py-2">
            <input
              id={`${baseId}-${role}`}
              ref={index === 0 ? inputRef : undefined}
              type="checkbox"
              className="mt-0.5 size-5 shrink-0 accent-primary"
              checked={holds(role)}
              aria-describedby={`${baseId}-${role}-description`}
              aria-invalid={error === undefined ? undefined : true}
              onChange={(event) => {
                setEverySite(role, event.target.checked);
              }}
            />
            <div className="flex flex-col">
              <label htmlFor={`${baseId}-${role}`} className="cursor-pointer font-medium">
                {name(role)}
              </label>
              <p id={`${baseId}-${role}-description`} className="text-sm text-muted-foreground">
                {t(`roles.${role}.description`)}
              </p>
            </div>
          </div>
        ))
      ) : (
        <ScrollBox className="rounded-md border border-border">
          <table className="w-full text-sm">
            <thead className="bg-muted text-left">
              <tr>
                <th scope="col" className="px-3 py-2 font-medium">
                  {t('rolesField.role')}
                </th>
                <th scope="col" className="px-3 py-2 text-center font-medium">
                  {t('rolesField.everySite')}
                </th>
                {shown.map((site) => (
                  <th key={site.id} scope="col" className="px-3 py-2 text-center font-medium" title={site.name}>
                    {site.code}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {ROLES.map((role, index) => {
                const everySite = value.has(keyOf(role));
                return (
                  <tr key={role} className="border-t border-border">
                    <th scope="row" className="px-3 py-2 text-left font-normal">
                      <span className="block font-medium">{name(role)}</span>
                      <span id={`${baseId}-${role}-description`} className="block text-muted-foreground">
                        {t(`roles.${role}.description`)}
                      </span>
                    </th>
                    <td className="px-3 py-2 text-center">
                      <input
                        ref={index === 0 ? inputRef : undefined}
                        type="checkbox"
                        className="size-5 accent-primary"
                        checked={everySite}
                        aria-label={t('rolesField.atEverySite', { role: name(role) })}
                        aria-describedby={`${baseId}-${role}-description`}
                        aria-invalid={error === undefined ? undefined : true}
                        onChange={(event) => {
                          setEverySite(role, event.target.checked);
                        }}
                      />
                    </td>
                    {shown.map((site) => (
                      <td key={site.id} className="px-3 py-2 text-center">
                        <input
                          type="checkbox"
                          className={cn(
                            'size-5 accent-primary',
                            (everySite || role === StaffRole.lab_admin) && 'opacity-40',
                          )}
                          checked={everySite || value.has(keyOf(role, site.id))}
                          disabled={everySite || role === StaffRole.lab_admin}
                          aria-label={t('rolesField.atSite', { role: name(role), site: site.name })}
                          onChange={(event) => {
                            setAtSite(role, site, event.target.checked);
                          }}
                        />
                      </td>
                    ))}
                  </tr>
                );
              })}
            </tbody>
          </table>
        </ScrollBox>
      )}
    </fieldset>
  );
}
