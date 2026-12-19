import { newIdempotencyKey } from '@labos/api-client';
import {
  getDownloadTenantExportUrl,
  getListTenantExportsQueryKey,
  type TenantExport,
  useListTenantExports,
  useRequestTenantExport,
} from '@labos/api-client/saas';
import { formatDateTime, formatNumber } from '@labos/i18n';
import {
  Alert,
  Badge,
  type BadgeProps,
  Button,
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
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { ExportPermissions } from './permissions';

export function ExportPage() {
  const { t } = useTranslation('platform');
  useDocumentTitle(t('exports.title'));
  return (
    <ScreenAccess permission={ExportPermissions.manage}>
      <Exports />
    </ScreenAccess>
  );
}

/** How often the list is read again while an export is being prepared. */
const REFRESH_MS = 5000;
const BYTES_IN_MB = 1024 * 1024;

const STATE_TONES: Record<TenantExport['state'], BadgeProps['tone']> = {
  preparing: 'info',
  ready: 'success',
  failed: 'danger',
  expired: 'neutral',
};

/**
 * The lab's whole record, exported for the lab admin (ADR-091): asking for an export, watching it
 * being prepared, and downloading it within its 7 days.
 */
function Exports() {
  const { t } = useTranslation(['platform', 'common']);
  const queryClient = useQueryClient();
  const exports = useListTenantExports({
    query: {
      refetchInterval: (query) =>
        query.state.data?.items.some((item) => item.state === 'preparing') === true ? REFRESH_MS : false,
    },
  });
  const [idempotencyKey, setIdempotencyKey] = useState(newIdempotencyKey);
  const [asked, setAsked] = useState(false);
  const request = useRequestTenantExport({
    mutation: {
      onSuccess: () => {
        setAsked(true);
        setIdempotencyKey(newIdempotencyKey());
        void queryClient.invalidateQueries({ queryKey: getListTenantExportsQueryKey() });
      },
    },
  });
  const preparing = exports.data?.items.some((item) => item.state === 'preparing') === true;

  return (
    <Card className="max-w-5xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('exports.title')}</h1>
        <p className="text-muted-foreground">{t('exports.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <div>
          <Button
            disabled={request.isPending || preparing || exports.isPending}
            onClick={() => {
              setAsked(false);
              request.mutate({ headers: { 'Idempotency-Key': idempotencyKey } });
            }}
          >
            {t('exports.request')}
          </Button>
        </div>
        {asked ? <Alert tone="success">{t('exports.requested')}</Alert> : null}
        {request.error === null ? null : <ProblemAlert problem={request.error} />}
        {exports.isError ? (
          <ProblemAlert problem={exports.error} onRetry={() => void exports.refetch()} />
        ) : exports.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : exports.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('exports.none')}</p>
        ) : (
          <ExportTable items={exports.data.items} />
        )}
      </CardContent>
    </Card>
  );
}

function ExportTable({ items }: { items: TenantExport[] }) {
  const { t } = useTranslation('platform');
  const clock = useLabClock();
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('exports.columns.asked')}</TableHeader>
          <TableHeader>{t('exports.columns.state')}</TableHeader>
          <TableHeader>{t('exports.columns.contents')}</TableHeader>
          <TableHeader>
            <span className="sr-only">{t('exports.columns.actions')}</span>
          </TableHeader>
        </tr>
      </TableHead>
      <TableBody>
        {items.map((item) => {
          const asked = formatDateTime(item.requestedAt, clock);
          return (
            <TableRow key={item.id}>
              <TableCell>{asked}</TableCell>
              <TableCell>
                <span className="flex flex-col items-start gap-1">
                  <Badge tone={STATE_TONES[item.state]}>{t(`exports.states.${item.state}`)}</Badge>
                  {item.state === 'ready' && item.expiresAt !== undefined ? (
                    <span className="text-sm text-muted-foreground">
                      {t('exports.until', { time: formatDateTime(item.expiresAt, clock) })}
                    </span>
                  ) : null}
                </span>
              </TableCell>
              <TableCell>
                {item.sizeBytes === undefined || item.files === undefined ? null : (
                  <span className="flex flex-col">
                    <span>
                      {t('exports.size', {
                        size: formatNumber(Math.max(0.1, Math.round((item.sizeBytes / BYTES_IN_MB) * 10) / 10)),
                        count: item.files,
                        files: formatNumber(item.files),
                      })}
                    </span>
                    {item.sha256 === undefined ? null : (
                      <span className="font-mono text-xs break-all text-muted-foreground">
                        {t('exports.checksum', { sha256: item.sha256 })}
                      </span>
                    )}
                  </span>
                )}
              </TableCell>
              <TableCell>
                {item.state === 'ready' ? (
                  <a
                    className="font-medium text-primary underline underline-offset-2"
                    href={getDownloadTenantExportUrl(item.id)}
                    download
                    aria-label={t('exports.downloadOf', { time: asked })}
                  >
                    {t('exports.download')}
                  </a>
                ) : null}
              </TableCell>
            </TableRow>
          );
        })}
      </TableBody>
    </Table>
  );
}
