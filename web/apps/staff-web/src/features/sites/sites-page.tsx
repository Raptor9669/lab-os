import { useListSites } from '@labos/api-client/platform';
import {
  Badge,
  Card,
  CardContent,
  CardHeader,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { SitePermissions } from './permissions';

export function SitesPage() {
  const { t } = useTranslation('platform');
  useDocumentTitle(t('sites.title'));
  return (
    <ScreenAccess permission={SitePermissions.manage}>
      <Sites />
    </ScreenAccess>
  );
}

/** The lab's sites, each opening to the details its reports and bills print (ADR-045). */
function Sites() {
  const { t } = useTranslation(['platform', 'common']);
  const sites = useListSites();

  return (
    <Card className="max-w-4xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('sites.title')}</h1>
        <p className="text-muted-foreground">{t('sites.intro')}</p>
      </CardHeader>
      <CardContent>
        {sites.isError ? (
          <ProblemAlert problem={sites.error} onRetry={() => void sites.refetch()} />
        ) : sites.isPending ? (
          <p aria-busy className="text-muted-foreground">
            {t('common:status.loading')}
          </p>
        ) : sites.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('sites.empty')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('sites.columns.site')}</TableHeader>
                <TableHeader>{t('sites.columns.state')}</TableHeader>
                <TableHeader>{t('sites.columns.status')}</TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {sites.data.items.map((site) => (
                <TableRow key={site.id}>
                  <TableCell>
                    <Link to="/sites/$siteId" params={{ siteId: site.id }} className="text-primary hover:underline">
                      {site.name}
                    </Link>{' '}
                    <span className="font-mono text-sm text-muted-foreground">{site.code}</span>
                  </TableCell>
                  <TableCell className="font-mono">{site.stateCode}</TableCell>
                  <TableCell>
                    <Badge tone={site.status === 'active' ? 'success' : 'neutral'}>
                      {t(`sites.statuses.${site.status}`)}
                    </Badge>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  );
}
