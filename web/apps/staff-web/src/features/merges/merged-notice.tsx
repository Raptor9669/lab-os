import type { MergedInto } from '@labos/api-client/identity';
import { formatDateTime } from '@labos/i18n';
import { Alert } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';

/** On a record merged into another (ADR-059): where the patient's record is now. */
export function MergedNotice({ mergedInto }: { mergedInto: MergedInto }) {
  const { t } = useTranslation('identity');
  const clock = useLabClock();
  return (
    <Alert tone="warning" className="flex flex-col gap-1">
      <p className="font-medium">{t('merges.mergedNotice', { time: formatDateTime(mergedInto.mergedAt, clock) })}</p>
      <p>
        <Link
          to="/patients/$patientId"
          params={{ patientId: mergedInto.patientId }}
          className="font-medium underline underline-offset-4"
        >
          {t('merges.openKept', { number: mergedInto.patientNumber, name: mergedInto.fullName })}
        </Link>
      </p>
    </Alert>
  );
}
