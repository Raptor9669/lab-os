import type { QcReading } from '@labos/api-client/quality';
import { formatUnit } from '@labos/i18n';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { useTranslation } from 'react-i18next';
import { formatRules, formatSds, useQcNames } from './qc-format';

/** A run's values against their targets, and the rules each failed. */
export function Readings({ readings }: { readings: QcReading[] }) {
  const { t } = useTranslation('quality');
  const names = useQcNames();
  return (
    <Table>
      <TableHead>
        <TableRow>
          <TableHeader>{t('qc.columns.parameter')}</TableHeader>
          <TableHeader>{t('qc.columns.material')}</TableHeader>
          <TableHeader>{t('qc.columns.value')}</TableHeader>
          <TableHeader>{t('qc.columns.target')}</TableHeader>
          <TableHeader>{t('qc.columns.sds')}</TableHeader>
          <TableHeader>{t('qc.columns.rules')}</TableHeader>
        </TableRow>
      </TableHead>
      <TableBody>
        {readings.map((reading) => (
          <TableRow key={`${reading.material.id}-${reading.parameterCode}`}>
            <TableCell>{names.parameter(reading)}</TableCell>
            <TableCell>{names.material(reading.material)}</TableCell>
            <TableCell className="tabular-nums">
              {reading.value} {formatUnit(reading.unit)}
            </TableCell>
            <TableCell className="tabular-nums">
              {t('target', { mean: reading.mean, sd: reading.sd, unit: formatUnit(reading.unit) })}
            </TableCell>
            <TableCell className="tabular-nums">{formatSds(reading.z)}</TableCell>
            <TableCell>{formatRules(reading.rules)}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}
