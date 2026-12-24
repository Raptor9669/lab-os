import { type Patient, useGetPatient } from '@labos/api-client/identity';
import { formatDateTime } from '@labos/i18n';
import { Alert, Button, Card, CardContent, CardHeader } from '@labos/ui';
import { Link, useParams, useRouterState } from '@tanstack/react-router';
import { type ReactNode, useEffect, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { useCan, useIncludes, useReadable } from '../../app/session';
import { ScreenAccess } from '../../app/screen-access';
import { ProblemAlert } from '../../app/problem-alert';
import { PatientAdvances } from '../advances/patient-advances';
import { PatientHolds } from '../legal-holds/patient-holds';
import { RetentionPermissions } from '../legal-holds/permissions';
import { MergedNotice } from '../merges/merged-notice';
import { PatientMerges } from '../merges/patient-merges';
import { MergePermissions } from '../merges/permissions';
import { BILLS_FEATURE, BillPermissions } from '../bills/permissions';
import { PatientConsents } from '../consent/patient-consents';
import { PatientRightsRequests } from '../rights-requests/patient-rights-requests';
import { ConsentPermissions } from '../privacy-notice/permissions';
import { PatientVisits } from '../visits/patient-visits';
import { VISITS_FEATURE, VisitPermissions } from '../visits/permissions';
import { ChangeContacts } from './change-contacts';
import { CorrectPatient } from './correct-patient';
import { formatAbha, formatMobile, languageOfScript, usePatientFormat } from './format';
import { PatientAbha } from './patient-abha';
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
  const mergedNumber = useRouterState({ select: (state) => state.location.state.mergedNumber });
  const canMerge = useCan(MergePermissions.merge);
  const canViewConsents = useCan(ConsentPermissions.viewConsents);
  const canOpenRights = useCan(ConsentPermissions.openRights);
  const canHold = useCan(RetentionPermissions.manage);
  const indexIncluded = useIncludes(PATIENTS_FEATURE);
  const visitsIncluded = useReadable(VISITS_FEATURE);
  const canViewVisits = useCan(VisitPermissions.view) && visitsIncluded;
  const billsIncluded = useReadable(BILLS_FEATURE);
  const canViewMoney = useCan(BillPermissions.view) && billsIncluded;
  useDocumentTitle(patient.data?.patientNumber ?? t('common:status.loading'));

  return (
    <div className="flex flex-col gap-4">
      {registeredNumber === undefined ? null : (
        <Alert tone="success">{t('register.registered', { number: registeredNumber })}</Alert>
      )}
      {mergedNumber === undefined ? null : <Alert tone="success">{t('merges.merged', { number: mergedNumber })}</Alert>}
      {patient.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : patient.isError ? (
        <ProblemAlert problem={patient.error} />
      ) : (
        <>
          {patient.data.mergedInto === undefined ? null : <MergedNotice mergedInto={patient.data.mergedInto} />}
          <PatientDetails patient={patient.data} />
          <CorrectPatient patient={patient.data} />
          <ChangeContacts patient={patient.data} />
          {indexIncluded ? <PatientAbha patient={patient.data} /> : null}
          {canViewVisits ? (
            <PatientVisits patientId={patient.data.id} merged={patient.data.mergedInto !== undefined} />
          ) : null}
          {canViewMoney ? (
            <PatientAdvances patientId={patient.data.id} merged={patient.data.mergedInto !== undefined} />
          ) : null}
          {indexIncluded ? <PatientMerges patientId={patient.data.id} /> : null}
          {canViewConsents ? <PatientConsents patientId={patient.data.id} /> : null}
          {canOpenRights ? <PatientRightsRequests patientId={patient.data.id} /> : null}
          {canHold ? <PatientHolds patientId={patient.data.id} /> : null}
        </>
      )}
      <div className="flex flex-wrap gap-2">
        <Button asChild variant="secondary" className="w-fit">
          <Link to="/patients">{t(indexIncluded ? 'search.title' : 'lookup.title')}</Link>
        </Button>
        {canMerge && indexIncluded && patient.data?.mergedInto === undefined ? (
          <Button asChild variant="secondary" className="w-fit">
            <Link to="/patients/$patientId/merge" params={{ patientId }}>
              {t('merges.action')}
            </Link>
          </Button>
        ) : null}
      </div>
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
          {patient.abhaNumber === undefined ? null : (
            <Detail term={t('register.abhaNumber')}>
              <span className="font-mono">{formatAbha(patient.abhaNumber)}</span>
            </Detail>
          )}
          {patient.abhaAddress === undefined ? null : (
            <Detail term={t('register.abhaAddress')}>
              <span className="font-mono">{patient.abhaAddress}</span>
            </Detail>
          )}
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
