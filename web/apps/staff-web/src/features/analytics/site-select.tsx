import { useListSites } from '@labos/api-client/platform';
import { Field, Select } from '@labos/ui';
import { useEffect, useId } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

interface SiteSelectProps {
  siteId: string;
  onChange: (siteId: string) => void;
}

/**
 * The lab's active sites to choose from, the first chosen until another is; shown only when there
 * are several. The server answers only for a site the staff member works at.
 */
export function SiteSelect({ siteId, onChange }: SiteSelectProps) {
  const { t } = useTranslation(['analytics', 'common']);
  const id = useId();
  const sites = useListSites();
  const active = sites.data?.items.filter((site) => site.status === 'active') ?? [];
  const first = active[0]?.id;
  const known = active.some((site) => site.id === siteId);
  useEffect(() => {
    if (!known && first !== undefined) onChange(first);
  }, [known, first, onChange]);
  if (sites.isError) return <ProblemAlert problem={sites.error} onRetry={() => void sites.refetch()} />;
  if (active.length < 2) return null;
  return (
    <Field id={`${id}-site`} label={t('site')} className="w-64">
      {(control) => (
        <Select
          {...control}
          value={siteId}
          onChange={(event) => {
            onChange(event.target.value);
          }}
        >
          {active.map((site) => (
            <option key={site.id} value={site.id}>
              {site.name}
            </option>
          ))}
        </Select>
      )}
    </Field>
  );
}
