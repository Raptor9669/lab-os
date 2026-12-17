import { type RackContents, useGetRack } from '@labos/api-client/specimen';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** A rack's positions, row by row, each with the sample stored there (ADR-064). */
export function RackGrid({ rackId }: { rackId: string }) {
  const { t } = useTranslation(['specimen', 'common']);
  const rack = useGetRack(rackId);
  if (rack.isError) return <ProblemAlert problem={rack.error} onRetry={() => void rack.refetch()} />;
  if (rack.isPending) return <p className="text-muted-foreground">{t('common:status.loading')}</p>;
  return <Grid contents={rack.data} />;
}

function Grid({ contents }: { contents: RackContents }) {
  const { t } = useTranslation('specimen');
  const { rack, placements } = contents;
  const at = new Map(placements.map((placement) => [placement.position, placement]));
  const rows = Array.from({ length: rack.rows }, (_, index) => String.fromCharCode(65 + index));
  const columns = Array.from({ length: rack.columns }, (_, index) => index + 1);
  return (
    <div className="overflow-x-auto">
      <Table>
        <caption className="mb-2 text-left font-medium">{t('grid.title', { rack: rack.name })}</caption>
        <TableHead>
          <tr>
            <TableHeader>
              <span className="sr-only">{t('storage.position')}</span>
            </TableHeader>
            {columns.map((column) => (
              <TableHeader key={column} className="text-center">
                {column}
              </TableHeader>
            ))}
          </tr>
        </TableHead>
        <TableBody>
          {rows.map((row) => (
            <TableRow key={row}>
              <TableHeader scope="row">{row}</TableHeader>
              {columns.map((column) => {
                const position = `${row}${String(column)}`;
                const placement = at.get(position);
                return (
                  <TableCell
                    key={position}
                    className="text-center font-mono text-xs tabular-nums"
                    aria-label={
                      placement === undefined
                        ? t('grid.empty', { position })
                        : t('grid.cell', { position, sampleId: placement.sampleId })
                    }
                  >
                    {placement?.sampleId ?? ''}
                  </TableCell>
                );
              })}
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </div>
  );
}
