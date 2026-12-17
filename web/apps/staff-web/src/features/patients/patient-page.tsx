import { type Patient, useGetPatient } from '@labos/api-client/identity';
import { formatDateTime } from '@labos/i18n';
import { Alert, Button, Card, CardContent, CardHeader } from '@labos/ui';
import { Link, useParams, useRouterState } from '@tanstack/react-router';
import { type ReactNode, useEffect, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { useCan, useIncludes } from '../../app/session';
import { ScreenAccess } from '../../app/screen-access';
import { ProblemAlert } from '../../app/problem-alert';
import { PatientAdvances } from '../advances/patient-advances';
import { BILLS_FEATURE, BillPermissions } from '../bills/permissions';
import { PatientConsents } from '../consent/patient-consents';
import { PatientRightsRequests } from '../rights-requests/patient-rights-requests';
import { ConsentPermissions } from '../privacy-notice/permissions';
import { PatientVisits } from '../visits/patient-visits';
import { VISITS_FEATURE, VisitPermissions } from '../visits/permissions';
import { formatMobile, languageOfScript, usePatientFormat } from './format';
import { PATIENTS_FEATURE, PatientPermissions } from './permissions';

export function PatientPage() {
  const { patientId } = useParams({ from: '/patients/$patientId' });
  return (
    // The privacy kit's screens are about a patient, so every plan opens them (ADR-036).
    <ScreenAccess permission={PatientPermissions.view}>
      <PatientRecord patientId={patientId} />
    </ScreenAccess>
  );
}

function PatientRecord({ patientId }: { patientId: string }) {
  const { t } = useTranslation(['identity', 'common']);
  const patient = useGetPatient(patientId);
  const registeredNumber = useRouterState({ select: (state) => state.location.state.registeredNumber });
  const canViewConsents = useCan(ConsentPermissions.viewConsents);
  const canOpenRights = useCan(ConsentPermissions.openRights);
  const indexIncluded = useIncludes(PATIENTS_FEATURE);
  const visitsIncluded = useIncludes(VISITS_FEATURE);
  const canViewVisits = useCan(VisitPermissions.view) && visitsIncluded;
  const billsIncluded = useIncludes(BILLS_FEATURE);
  const canViewMoney = useCan(BillPermissions.view) && billsIncluded;
  useDocumentTitle(patient.data?.patientNumber ?? t('common:status.loading'));

  return (
    <div className="flex flex-col gap-4">
      {registeredNumber === undefined ? null : (
        <Alert tone="success">{t('register.registered', { number: registeredNumber })}</Alert>
      )}
      {patient.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : patient.isError ? (
        <ProblemAlert problem={patient.error} />
      ) : (
        <>
          <PatientDetails patient={patient.data} />
          {canViewVisits ? <PatientVisits patientId={patient.data.id} /> : null}
          {canViewMoney ? <PatientAdvances patientId={patient.data.id} /> : null}
          {canViewConsents ? <PatientConsents patientId={patient.data.id} /> : null}
          {canOpenRights ? <PatientRightsRequests patientId={patient.data.id} /> : null}
        </>
      )}
      <Button asChild variant="secondary" className="w-fit">
        <Link to="/patients">{t(indexIncluded ? 'search.title' : 'lookup.title')}</Link>
      </Button>
    </div>
  );
}

function PatientDetails({ patient }: { patient: Patient }) {
  const { t } = useTranslation('identity');
  const format = usePatientFormat();
  const clock = useLabClock();
  const heading = useRef<HTMLHeadingElement>(null);

  // Lands keyboard and screen reader users on the record, not on the screen they came from.
  useEffect(() => {
    heading.current?.focus();
  }, [patient.id]);

  return (
    <Card>
      <CardHeader>
        <h1
          ref={heading}
          tabIndex={-1}
          className="text-xl font-semibold outline-none"
          lang={languageOfScript(patient.nameScript)}
        >
          {patient.fullName}
        </h1>
        <p className="font-mono text-sm text-muted-foreground">{patient.patientNumber}</p>
      </CardHeader>
      <CardContent>
        <dl className="grid gap-x-6 gap-y-4 sm:grid-cols-2">
          <Detail term={t('patient.number')}>
            <span className="font-mono">{patient.patientNumber}</span>
          </Detail>
          {patient.labReference === undefined ? null : (
            <Detail term={t('patient.labReference')}>
              <span className="font-mono">{patient.labReference}</span>
            </Detail>
          )}
          <Detail term={t('patient.sexAge')}>
            {format.sex(patient.sex)}, {format.age(patient.age, 'long')}
          </Detail>
          <Detail term={t('patient.birth')}>{format.birth(patient.birthDate)}</Detail>
          <Detail term={t('patient.registeredAt')}>{formatDateTime(patient.registeredAt, clock)}</Detail>
          <Detail term={t('patient.contacts')}>
            {patient.contacts.length === 0 ? (
              <span className="text-muted-foreground">{t('patient.noContacts')}</span>
            ) : (
              <ul>
                {patient.contacts.map((contact) => (
                  <li key={contact.mobile}>
                    <span className="font-mono">{formatMobile(contact.mobile)}</span>{' '}
                    <span className="text-muted-foreground">({t(`relationship.${contact.relationship}`)})</span>
                  </li>
                ))}
              </ul>
            )}
          </Detail>
          <Detail term={t('patient.address')}>
            {patient.address === undefined ? (
              <span className="text-muted-foreground">{t('patient.noAddress')}</span>
            ) : (
              <span className="whitespace-pre-line">
                {[patient.address.line, patient.address.pincode].filter(Boolean).join('\n')}
              </span>
            )}
          </Detail>
        </dl>
      </CardContent>
    </Card>
  );
}

function Detail({ term, children }: { term: string; children: ReactNode }) {
  return (
    <div className="flex flex-col gap-0.5">
      <dt className="text-sm text-muted-foreground">{term}</dt>
      <dd>{children}</dd>
    </div>
  );
}
