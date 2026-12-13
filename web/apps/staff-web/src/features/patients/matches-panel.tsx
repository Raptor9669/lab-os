import type { PatientMatch } from '@labos/api-client/identity';
import { Alert, Badge } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { usePatientFormat } from './format';

export interface MatchesPanelProps {
  matches: readonly PatientMatch[];
  checking: boolean;
}

/**
 * Patients already registered who may be the one at the desk (guide §22.7). Registering never
 * merges records, so the desk decides: open an existing record, or register anyway.
 */
export function MatchesPanel({ matches, checking }: MatchesPanelProps) {
  const { t } = useTranslation('identity');
  const format = usePatientFormat();
  const titleId = useId();

  if (matches.length === 0) {
    return checking ? (
      <p role="status" className="text-sm text-muted-foreground">
        {t('matches.checking')}
      </p>
    ) : null;
  }
  return (
    <Alert tone="warning" className="flex flex-col gap-3" aria-labelledby={titleId}>
      <h2 id={titleId} className="font-semibold">
        {t('matches.title')}
      </h2>
      <p>{t('matches.body')}</p>
      <ul className="flex flex-col gap-2">
        {matches.map(({ patient, strength, reasons }) => (
          <li
            key={patient.id}
            className="flex flex-col gap-1.5 rounded-md border border-border bg-surface p-3 text-foreground"
          >
            <Badge tone={strength === 'likely' ? 'danger' : 'warning'} className="w-fit">
              {t(`matches.strength.${strength}`)}
            </Badge>
            <p className="font-medium">{patient.fullName}</p>
            <p className="text-sm text-muted-foreground">
              {format.sexAndAge(patient.sex, patient.age)} · {format.birth(patient.birthDate)}
            </p>
            <ul className="flex flex-wrap gap-1" aria-label={t('matches.title')}>
              {reasons.map((reason) => (
                <li key={reason}>
                  <Badge>{t(`matches.reasons.${reason}`)}</Badge>
                </li>
              ))}
            </ul>
            <Link
              to="/patients/$patientId"
              params={{ patientId: patient.id }}
              className="w-fit text-sm font-medium text-primary hover:underline"
            >
              {t('matches.open', { number: patient.patientNumber })}
            </Link>
          </li>
        ))}
      </ul>
    </Alert>
  );
}
