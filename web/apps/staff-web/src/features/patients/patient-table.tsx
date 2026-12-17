import type { PatientSummary } from '@labos/api-client/identity';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { formatMobile, usePatientFormat } from './format';

export interface PatientTableProps {
  patients: readonly PatientSummary[];
  /** Shows each patient's ID in the lab's own LIS, for a lab that finds patients by it (ADR-036). */
  showLabReference?: boolean;
}

/** Patients found, with enough of each for the desk to confirm who it is before opening them. */
export function PatientTable({ patients, showLabReference = false }: PatientTableProps) {
  const { t } = useTranslation('identity');
  const format = usePatientFormat();
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('search.columns.number')}</TableHeader>
          {showLabReference ? <TableHeader>{t('search.columns.labReference')}</TableHeader> : null}
          <TableHeader>{t('search.columns.name')}</TableHeader>
          <TableHeader>{t('search.columns.sexAge')}</TableHeader>
          <TableHeader>{t('search.columns.mobile')}</TableHeader>
          <TableHeader>{t('search.columns.pincode')}</TableHeader>
        </tr>
      </TableHead>
      <TableBody>
        {patients.map((patient) => (
          <TableRow key={patient.id}>
            <TableCell>
              <Link
                to="/patients/$patientId"
                params={{ patientId: patient.id }}
                className="font-mono font-medium text-primary hover:underline"
              >
                {patient.patientNumber}
              </Link>
            </TableCell>
            {showLabReference ? <TableCell className="font-mono">{patient.labReference ?? ''}</TableCell> : null}
            <TableCell>
              {patient.fullName}
              {patient.mergedIntoNumber === undefined ? null : (
                <span className="block text-xs text-muted-foreground">
                  {t('merges.mergedIntoShort', { number: patient.mergedIntoNumber })}
                </span>
              )}
            </TableCell>
            <TableCell>{format.sexAndAge(patient.sex, patient.age)}</TableCell>
            <TableCell>
              {patient.mobileEndings
                .map((digits) => t('search.mobileEnding', { digits: formatMobile(digits) }))
                .join(', ')}
            </TableCell>
            <TableCell>{patient.pincode ?? ''}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}
